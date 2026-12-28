package com.craxiom.networksurvey.logging.db.dao

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import com.craxiom.networksurvey.logging.db.SqlLimits
import com.craxiom.networksurvey.logging.db.SurveyDatabase
import com.craxiom.networksurvey.logging.db.model.NsAnalyticsQueueEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Unit tests for the retry-cap queries in [NsAnalyticsDao] (poison-pill guard) and for marking
 * full upload batches.
 *
 * The invariant under test: upload eligibility (retryCount <= max) and purge
 * (retryCount > max) are exact mirror images, so every row is always either
 * uploadable or purgeable and no row can sit invisible in the queue forever.
 *
 * SQLite on Android 11 and older allows 999 variables per statement, which the SQLite used here may
 * not enforce. So the batch tests also check how many variables each statement was given.
 */
@RunWith(RobolectricTestRunner::class)
class NsAnalyticsDaoTest {

    private lateinit var database: SurveyDatabase
    private lateinit var dao: NsAnalyticsDao

    /** How many variables each UPDATE of the queue was given, in order. */
    private val updateVariableCounts = CopyOnWriteArrayList<Int>()

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, SurveyDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryCallback({ sql, args ->
                if (sql.startsWith("UPDATE ns_analytics_queue")) updateVariableCounts.add(args.size)
            }, Runnable::run)
            .build()
        dao = database.nsAnalyticsDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun queueRecord(timestamp: Long, retryCount: Int, uploaded: Boolean = false): NsAnalyticsQueueEntity {
        val entity = NsAnalyticsQueueEntity()
        entity.recordType = "lte"
        entity.protobufJson = "{}"
        entity.timestamp = timestamp
        entity.batchId = "batch-1"
        entity.uploaded = uploaded
        entity.retryCount = retryCount
        entity.lastUploadAttempt = 0
        entity.payloadSize = 2
        return entity
    }

    @Test
    fun uploadableRecords_excludeOverCapRows_oldestFirst() {
        // Rows with retryCount 0..5; cap of 3 means 0-3 are eligible, 4-5 are not.
        for (retry in 0..5) {
            dao.insertRecord(queueRecord(timestamp = 1000L + retry, retryCount = retry))
        }

        val uploadable = dao.getUploadableRecords(10, 3)

        assertEquals(4, uploadable.size)
        assertEquals(listOf(0, 1, 2, 3), uploadable.map { it.retryCount })
        assertEquals(listOf(1000L, 1001L, 1002L, 1003L), uploadable.map { it.timestamp })
    }

    @Test
    fun uploadableCount_matchesUploadableRecords() {
        for (retry in 0..5) {
            dao.insertRecord(queueRecord(timestamp = 1000L + retry, retryCount = retry))
        }
        // Uploaded rows are never counted regardless of retryCount.
        dao.insertRecord(queueRecord(timestamp = 2000L, retryCount = 0, uploaded = true))

        assertEquals(4, dao.getUploadableRecordCount(3))
        assertEquals(dao.getUploadableRecords(10, 3).size, dao.getUploadableRecordCount(3))
    }

    @Test
    fun deleteFailedRecords_deletesOnlyOverCap_andReturnsCount() {
        for (retry in 0..5) {
            dao.insertRecord(queueRecord(timestamp = 1000L + retry, retryCount = retry))
        }

        val purged = dao.deleteFailedRecords(3)

        assertEquals(2, purged)
        // Every remaining pending row is uploadable: no invisible zombies.
        assertEquals(4, dao.getPendingRecordCount())
        assertEquals(4, dao.getUploadableRecordCount(3))
    }

    @Test
    fun incrementRetryCount_onlyAffectsGivenIds() {
        dao.insertRecord(queueRecord(timestamp = 1000L, retryCount = 0))
        dao.insertRecord(queueRecord(timestamp = 1001L, retryCount = 0))
        val rows = dao.getUploadableRecords(10, 3)
        val firstId = rows[0].id

        dao.incrementRetryCount(listOf(firstId), 5000L)

        val after = dao.getUploadableRecords(10, 3).associateBy { it.id }
        assertEquals(1, after[firstId]?.retryCount)
        assertEquals(5000L, after[firstId]?.lastUploadAttempt)
        val other = after.values.first { it.id != firstId }
        assertEquals(0, other.retryCount)
        assertEquals(0L, other.lastUploadAttempt)
    }

    @Test
    fun markAsUploaded_marksAFullBatchInSmallStatements() {
        for (batchSize in BATCH_SIZES) {
            dao.clearQueue()
            updateVariableCounts.clear()
            val ids = queueRecords(batchSize + UNTOUCHED_COUNT)

            dao.markAsUploaded(ids.take(batchSize), ATTEMPT_TIME)

            // Only the rows outside of the batch are still pending, and nothing about them changed
            val pending = dao.getUploadableRecords(ids.size, MAX_RETRIES)
            assertEquals(ids.drop(batchSize), pending.map { it.id })
            assertTrue(pending.all { it.lastUploadAttempt == 0L })
            assertStatementsWithinLimit(batchSize)
        }
    }

    @Test
    fun incrementRetryCount_countsAFullBatchInSmallStatements() {
        for (batchSize in BATCH_SIZES) {
            dao.clearQueue()
            updateVariableCounts.clear()
            val ids = queueRecords(batchSize + UNTOUCHED_COUNT)

            dao.incrementRetryCount(ids.take(batchSize), ATTEMPT_TIME)

            val rows = dao.getUploadableRecords(ids.size, MAX_RETRIES)
            val (counted, untouched) = rows.partition { it.retryCount == 1 && it.lastUploadAttempt == ATTEMPT_TIME }
            assertEquals(ids.take(batchSize), counted.map { it.id })
            assertEquals(ids.drop(batchSize), untouched.map { it.id })
            assertTrue(untouched.all { it.retryCount == 0 && it.lastUploadAttempt == 0L })
            assertStatementsWithinLimit(batchSize)
        }
    }

    @Test
    fun aFailurePartWayThroughABatch_changesNoRow() {
        val ids = queueRecords(BATCH_SIZES.first())
        // Fails on the last row, after the earlier statements went through
        database.openHelper.writableDatabase.execSQL(
            "CREATE TEMP TRIGGER fail_last_row BEFORE UPDATE ON ns_analytics_queue WHEN OLD.id = ${ids.last()} " +
                "BEGIN SELECT RAISE(ABORT, 'test failure'); END"
        )

        assertThrows(SQLiteException::class.java) { dao.markAsUploaded(ids, ATTEMPT_TIME) }
        assertThrows(SQLiteException::class.java) { dao.incrementRetryCount(ids, ATTEMPT_TIME) }

        val rows = dao.getUploadableRecords(ids.size, MAX_RETRIES)
        assertEquals(ids, rows.map { it.id })
        assertTrue(rows.all { it.retryCount == 0 && it.lastUploadAttempt == 0L })
    }

    /** Queues [count] records and returns their IDs, oldest first. */
    private fun queueRecords(count: Int): List<Long> {
        database.runInTransaction {
            repeat(count) { dao.insertRecord(queueRecord(timestamp = 1000L + it, retryCount = 0)) }
        }
        return dao.getUploadableRecords(count, MAX_RETRIES).map { it.id }
    }

    /** Every ID was sent once, along with one timestamp per statement, and no statement had too many. */
    private fun assertStatementsWithinLimit(idCount: Int) {
        val idCounts = updateVariableCounts.map { it - 1 }
        assertEquals(idCount, idCounts.sum())
        assertTrue("IDs per statement: $idCounts", idCounts.all { it <= SqlLimits.MAX_IDS_PER_STATEMENT })
    }

    private companion object {
        /** The upload worker's full batch, and one more. */
        val BATCH_SIZES = listOf(1_000, 1_001)
        const val UNTOUCHED_COUNT = 3
        const val MAX_RETRIES = 3
        const val ATTEMPT_TIME = 5_000L
    }
}

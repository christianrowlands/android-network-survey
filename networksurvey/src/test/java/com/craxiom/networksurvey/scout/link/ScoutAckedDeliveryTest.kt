package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ClientObservation
import com.craxiom.networksurvey.board.v1.ControlRequest
import com.craxiom.networksurvey.board.v1.ControlResponse
import com.craxiom.networksurvey.board.v1.Record
import com.craxiom.networksurvey.board.v1.RecordBatch
import com.craxiom.networksurvey.scout.model.ScoutId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One link's acked delivery: duplicate records dropped, the ack cadence, the saved position, no
 * acks without a survey, Skip, and a new stream mid-connection.
 */
class ScoutAckedDeliveryTest {
    private val id = ScoutId("NS-02005E00ABCD")
    private val store = MemoryPositionStore()
    private val streams = ScoutRecordStreams(store)
    private val helloResult = ControlResponse.parseFrom(ScoutFixtureFiles.bytes("proto/control_response_hello_acked.bin")).hello

    private fun fixture(name: String) = RecordBatch.parseFrom(ScoutFixtureFiles.bytes("proto/$name.bin"))

    private fun received(batch: RecordBatch, missed: Int = 0) = ReceivedRecordBatch(7, missed, batch, receivedAtMs = 1_000)

    private fun batch(first: Int, count: Int, backlog: Boolean = false) = RecordBatch.newBuilder()
        .setTimeSynced(true).setFirstRseq(first).setBacklog(backlog)
        .addAllRecords(List(count) { Record.getDefaultInstance() }).build()

    private fun delivery(consuming: Boolean = true): ScoutAckedDelivery {
        store.saved[id] = ScoutStreamPosition(0x5EED1234, 1000)
        return ScoutAckedDelivery(id, streams).also {
            it.consuming = consuming
            it.onHello(helloResult)
        }
    }

    private fun status(stream: Int, first: Int, next: Int, idle: Boolean = false, backlogBytes: Int = 0) = BoardStatus.newBuilder()
        .setState(if (idle) BoardState.BOARD_STATE_IDLE else BoardState.BOARD_STATE_SURVEYING)
        .setStreamId(stream).setFirstAvailableRseq(first).setNextRseq(next).setBacklogBytes(backlogBytes).build()

    @Test
    fun fixtureBatches_passThroughWithTheirBacklogFlag() {
        val acked = delivery()

        val backlog = acked.onBatch(received(fixture("record_batch_backlog"), missed = 3))!!
        val live = acked.onBatch(received(fixture("record_batch_live")))!!

        assertTrue(backlog.backlog)
        assertEquals(2, backlog.batch.recordsCount)
        // With acked delivery a frame gap loses nothing
        assertEquals(0, backlog.missedNotifications)
        assertEquals(false, live.backlog)
        assertEquals(Record.KindCase.GPS, live.batch.getRecords(0).kindCase)
    }

    @Test
    fun duplicates_areDroppedRecordByRecord() {
        val acked = delivery()
        acked.onBatch(received(batch(1001, 2)))

        assertNull(acked.onBatch(received(batch(1001, 2))))
        val partly = acked.onBatch(received(batch(1002, 3)))!!
        assertEquals(2, partly.batch.recordsCount)
        val whole = received(batch(1005, 1))
        assertSame(whole.batch, acked.onBatch(whole)!!.batch)
    }

    @Test
    fun batchWithoutFirstRseq_isPassedOnNotLost() {
        val acked = delivery()
        val unnumbered = acked.onBatch(received(RecordBatch.newBuilder().addRecords(Record.getDefaultInstance()).build()))
        assertEquals(1, unnumbered!!.batch.recordsCount)
    }

    @Test
    fun ack_isSentAboutOnceASecondAndOnlyWhenThroughMoved() {
        val acked = delivery()
        // The saved through goes out first, so the board frees what the last link already had
        assertEquals(ScoutAckRecords(0x5EED1234, 1000), acked.ackDue(nowMs = 0))
        assertNull(acked.ackDue(nowMs = 5_000))

        acked.onBatch(received(batch(1001, 12)))
        assertEquals(ScoutAckRecords(0x5EED1234, 1012), acked.ackDue(nowMs = 5_500))

        acked.onBatch(received(batch(1013, 1)))
        assertNull(acked.ackDue(nowMs = 6_000))
        assertEquals(1013L, acked.ackDue(nowMs = 6_500)!!.through)
        assertEquals(ScoutStreamPosition(0x5EED1234, 1013), store.saved[id])
    }

    @Test
    fun ack_whoseWriteFailedIsSentAgainAfterTheInterval() {
        val acked = delivery()
        acked.ackDue(nowMs = 0)
        acked.onBatch(received(batch(1001, 5)))
        val failed = acked.ackDue(nowMs = 1_000)!!

        acked.ackFailed(failed)

        // Nothing new arrived, but the board never got 1005
        assertNull(acked.ackDue(nowMs = 1_500))
        assertEquals(failed, acked.ackDue(nowMs = 2_000))
    }

    @Test
    fun ack_isSentAtOnceWhenAnIdleBoardHasSentEverything() {
        val acked = delivery()
        acked.ackDue(nowMs = 0)
        acked.onBatch(received(batch(1001, 399)))
        acked.onStatus(BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).setStreamId(0x5EED1234)
            .setFirstAvailableRseq(1001).setNextRseq(1400).build())

        assertEquals(1399L, acked.ackDue(nowMs = 100)!!.through)
    }

    @Test
    fun drained_needsTheBoardToReportNoBacklogBytes() {
        val acked = delivery()
        acked.onBatch(received(batch(1001, 399)))

        assertEquals(false, acked.onStatus(status(0x5EED1234, 1001, 1400, idle = true, backlogBytes = 120)).drained)
        assertEquals(false, acked.onStatus(status(0x5EED1234, 1001, 1400, idle = false)).drained)
        assertEquals(true, acked.onStatus(status(0x5EED1234, 1001, 1400, idle = true)).drained)
        // One record still missing on the phone: not drained, whatever the board says
        assertEquals(false, acked.onStatus(status(0x5EED1234, 1001, 1401, idle = true)).drained)
    }

    @Test
    fun noSurvey_recordsArePassedOnButNeitherNotedNorAcknowledged() {
        val acked = delivery(consuming = false)

        val first = acked.onBatch(received(batch(1001, 5)))
        assertEquals(5, first!!.batch.recordsCount)
        assertTrue(acked.unconsumed)
        // Only the saved through goes out again: nothing new was consumed
        assertEquals(1000L, acked.ackDue(nowMs = 0, force = true)!!.through)
        assertEquals(1000L, streams.streamFor(id).through)

        // Once a survey runs the same records are new to it, and the Hello sent again clears the flag
        acked.consuming = true
        assertEquals(5, acked.onBatch(received(batch(1001, 5)))!!.batch.recordsCount)
        assertEquals(1005L, acked.ackDue(nowMs = 2_000)!!.through)
        acked.onHello(helloResult)
        assertEquals(false, acked.unconsumed)
    }

    @Test
    fun liveScreenWithNoSurvey_acknowledgesLiveRecordsButKeepsTheBacklogForTheNextSurvey() {
        val acked = delivery(consuming = false)
        acked.liveViewing = true
        acked.ackDue(nowMs = 0)

        // Live records above an unconsumed backlog are noted, but acks stay contiguous
        acked.onBatch(received(batch(1400, 5)))
        assertNull(acked.ackDue(nowMs = 2_000))
        assertEquals(3, acked.onBatch(received(batch(1001, 3, backlog = true)))!!.batch.recordsCount)
        assertTrue(acked.unconsumed)
        assertEquals(1000L, streams.streamFor(id).through)

        // A survey starts and the backlog arrives again: through runs on over the live records
        acked.consuming = true
        acked.onBatch(received(batch(1001, 399, backlog = true)))
        assertEquals(1404L, acked.ackDue(nowMs = 4_000)!!.through)
        // The live records the screen showed are not handed to the survey a second time
        assertNull(acked.onBatch(received(batch(1400, 5, backlog = true))))
    }

    @Test
    fun aBacklogNoSurveyConsumed_isReportedAsWithheldUntilASkip() {
        val acked = delivery(consuming = false)
        acked.onBatch(received(batch(1001, 50, backlog = true)))
        assertTrue(acked.onStatus(status(0x5EED1234, first = 1001, next = 1400, idle = true)).withheld)

        assertNotNull(acked.skip(nowMs = 0))
        assertEquals(false, acked.onStatus(status(0x5EED1234, first = 1400, next = 1400, idle = true)).withheld)
    }

    @Test
    fun liveRecordsConsumedAboveTheBacklog_surviveAnAppRestart() {
        val acked = delivery(consuming = false)
        acked.liveViewing = true
        acked.ackDue(nowMs = 0)
        acked.onBatch(received(batch(1400, 5)))

        // No ack is due (the backlog below is unconsumed), but the position is saved with its ranges
        assertNull(acked.ackDue(nowMs = 2_000))
        assertEquals(ScoutStreamPosition(0x5EED1234, 1000, listOf(1400L..1404L)), store.saved[id])

        // After a kill the board resends 1001 up as backlog: the live records stay out of the survey
        val restarted = ScoutAckedDelivery(id, ScoutRecordStreams(store)).also { it.consuming = true }
        restarted.onHello(helloResult)
        restarted.onBatch(received(batch(1001, 399, backlog = true)))
        assertNull(restarted.onBatch(received(batch(1400, 5, backlog = true))))
    }

    @Test
    fun liveScreenWithNoSurvey_acknowledgesLiveRecords() {
        val acked = delivery(consuming = false)
        acked.liveViewing = true
        acked.ackDue(nowMs = 0)
        acked.onBatch(received(batch(1001, 5)))

        assertEquals(1005L, acked.ackDue(nowMs = 2_000)!!.through)
        assertEquals(false, acked.unconsumed)
    }

    @Test
    fun noSurvey_recordsTheSurveyAlreadyHasStillCountAsDuplicates() {
        val acked = delivery()
        acked.onBatch(received(batch(1001, 3)))
        acked.consuming = false

        assertNull(acked.onBatch(received(batch(1001, 3))))
        assertEquals(false, acked.unconsumed)
    }

    @Test
    fun skip_acknowledgesEverythingTheBoardStoresWithoutCountingALoss() {
        val acked = delivery()
        acked.ackDue(nowMs = 0)
        acked.onBatch(received(batch(1001, 10)))
        val update = acked.onStatus(status(0x5EED1234, 1001, 1400, idle = true, backlogBytes = 9_000))

        assertEquals(ScoutAckRecords(0x5EED1234, 1399), acked.skip(nowMs = 100))
        assertEquals(0L, update.lostRecords)
        assertEquals(1399L, streams.streamFor(id).through)
        assertEquals(ScoutStreamPosition(0x5EED1234, 1399), store.saved[id])
        // Nothing more to skip
        assertNull(acked.skip(nowMs = 200))
    }

    @Test
    fun skip_beforeAnyStatus_hasNothingToSkipTo() {
        assertNull(delivery().skip(nowMs = 0))
    }

    @Test
    fun newStreamMidConnection_restartsTheAcksAndKeepsItsRecords() {
        val acked = delivery()
        acked.onBatch(received(batch(1001, 3_000)))
        assertEquals(4000L, acked.ackDue(nowMs = 0)!!.through)

        // The board's rseq passed its limit: a Status announces the new stream before its records
        val update = acked.onStatus(status(0x0BADCAFE, 1, 20))
        assertTrue(update.restarted)
        val fresh = acked.onBatch(received(batch(1, 12)))

        assertEquals(12, fresh!!.batch.recordsCount)
        assertEquals(ScoutAckRecords(0x0BADCAFE, 12), acked.ackDue(nowMs = 100))
        assertEquals(ScoutStreamPosition(0x0BADCAFE, 12), store.saved[id])
    }

    @Test
    fun ack_encodesLikeTheFirmwareFixture() {
        val bytes = ScoutProtocol.ackRecords(ScoutAckRecords(0x5EED1234, 1012)).build().toByteArray()
        assertArrayEquals(ScoutFixtureFiles.bytes("proto/control_request_ack_records.bin"), bytes)
        assertEquals(ControlRequest.CommandCase.ACK_RECORDS, ControlRequest.parseFrom(bytes).commandCase)
    }

    @Test
    fun position_survivesANewProcess() {
        val acked = delivery()
        acked.onBatch(received(batch(1001, 50)))
        assertNotNull(acked.ackDue(nowMs = 0))

        // An app restart: a new registry reads the saved position back
        val restarted = ScoutRecordStreams(store).streamFor(id)
        assertEquals(1051L, restarted.resumeFrom())
        assertEquals(0x5EED1234, restarted.streamId)
    }

    @Test
    fun forget_removesTheSavedPosition() {
        delivery()
        streams.forget(id)
        assertNull(store.saved[id])
        assertEquals(0L, streams.streamFor(id).resumeFrom())
    }

    @Test
    fun lostRecords_reachTheUpdate() {
        store.saved[id] = ScoutStreamPosition(0x5EED1234, 1000)
        val acked = ScoutAckedDelivery(id, streams)
        val update = acked.onHello(helloResult.toBuilder().setFirstAvailableRseq(1100).build())

        assertEquals(99L, update.lostRecords)
        assertNull(update.backlogBytes)
        val status = acked.onStatus(BoardStatus.parseFrom(ScoutFixtureFiles.bytes("proto/board_status_acked.bin")))
        assertEquals(30_720L, status.backlogBytes)
    }

    /** A [ScoutStreamPositionStore] in memory. */
    class MemoryPositionStore : ScoutStreamPositionStore {
        val saved = HashMap<ScoutId, ScoutStreamPosition>()
        override fun streamPosition(id: ScoutId) = saved[id]
        override fun saveStreamPosition(id: ScoutId, position: ScoutStreamPosition) {
            saved[id] = position
        }

        override fun removeStreamPosition(id: ScoutId) {
            saved.remove(id)
        }
    }

    @Test
    fun withheldRecords_sayWhetherSomeAreClients() {
        val acked = delivery(consuming = false)
        val idle = status(0x5EED1234, first = 1001, next = 1400, idle = true)
        acked.onBatch(received(batch(1001, 2, backlog = true)))
        assertEquals(false, acked.onStatus(idle).withheldClients)

        val clients = RecordBatch.newBuilder().setTimeSynced(true).setFirstRseq(1003).setBacklog(true)
            .addRecords(Record.newBuilder().setClient(ClientObservation.getDefaultInstance())).build()
        acked.onBatch(received(clients))
        assertTrue(acked.onStatus(idle).withheldClients)

        acked.skip(nowMs = 0)
        assertEquals(false, acked.onStatus(idle).withheldClients)
    }
}

package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ControlRequest
import com.craxiom.networksurvey.board.v1.OtaAck
import com.craxiom.networksurvey.scout.fake.FakeScoutTransport
import com.craxiom.networksurvey.scout.fake.ScoutFixtures
import com.craxiom.networksurvey.scout.link.ReceivedRawFrames
import com.craxiom.networksurvey.scout.link.ReceivedRecordBatch
import com.craxiom.networksurvey.scout.link.ScoutAckSettings
import com.craxiom.networksurvey.scout.link.ScoutAckedDeliveryTest.MemoryPositionStore
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutLinkFailure
import com.craxiom.networksurvey.scout.link.ScoutRecordStreams
import com.craxiom.networksurvey.scout.link.ScoutSession
import com.craxiom.networksurvey.scout.link.ScoutSessionListener
import com.craxiom.networksurvey.scout.link.ScoutStreamPosition
import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate
import com.craxiom.networksurvey.scout.model.ScoutId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acked delivery (protocol 1.1) through the real session, framing and decoder against the debug
 * fake board: the Hello resume point, acks about once a second, the saved position, and the 1.0
 * fallback when the board does not confirm it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScoutAckedSessionFakeTest {
    private val fixtures = ScoutFixtures.fromClasspath()
    private val store = MemoryPositionStore()
    private val streams = ScoutRecordStreams(store)
    private val id = ScoutId("NS-02005E00ABCD")
    private val batches = ArrayList<ReceivedRecordBatch>()
    private val updates = ArrayList<ScoutStreamUpdate>()

    private val listener = object : ScoutSessionListener {
        override fun onRecords(batch: ReceivedRecordBatch) {
            batches.add(batch)
        }

        override fun onRawFrames(frames: ReceivedRawFrames) = Unit
        override fun onStatus(status: BoardStatus) = Unit
        override fun onOtaAck(ack: OtaAck) = Unit
        override fun onRecordStream(update: ScoutStreamUpdate) {
            updates.add(update)
        }

        override fun onLinkLost(failure: ScoutLinkFailure) = Unit
    }

    private fun TestScope.fake(streamId: Int = STREAM, skipEveryNth: Int = 0) = FakeScoutTransport(
        backgroundScope, fixtures,
        FakeScoutTransport.Behavior(phoneBonded = true, streamId = streamId, skipEveryNthRecordsFrame = skipEveryNth),
        TestScoutClock(testScheduler),
    )

    private fun TestScope.settings(consuming: Boolean = true) =
        ScoutAckSettings(streams, backgroundScope, locationWindowS = 7200).also { it.consuming = consuming }

    private fun TestScope.session(fake: FakeScoutTransport, acked: Boolean = true, settings: ScoutAckSettings = settings()) =
        ScoutSession(fake, "2.0", listener, TestScoutClock(testScheduler), settings.takeIf { acked })

    /** Sets the link up and captures for [captureMs]. */
    private suspend fun TestScope.run(session: ScoutSession, captureMs: Long) {
        val setup = async { session.establish(ADDRESS, allowPairing = false) }
        runCurrent()
        advanceTimeBy(500)
        setup.await()
        val apply = async { session.applyCapture(ScoutCapture()) }
        runCurrent()
        advanceTimeBy(captureMs)
        apply.await()
        runCurrent()
    }

    private fun FakeScoutTransport.acks() = requests.filter { it.commandCase == ControlRequest.CommandCase.ACK_RECORDS }.map { it.ackRecords }

    @Test
    fun ackedBoard_acksAboutOnceASecondAndSavesThePosition() = runTest {
        val fake = fake(skipEveryNth = 3)
        val session = session(fake)

        run(session, captureMs = 3_200)

        val hello = fake.requests.first().hello
        assertTrue(hello.recordsAck)
        assertEquals(0, hello.streamId)
        assertEquals(0, hello.resumeFromRseq)
        assertEquals(7200, hello.locationWindowS)
        assertTrue(session.linkInfo!!.ackedDelivery)

        val acks = fake.acks()
        assertTrue("acks: $acks", acks.size in 2..4)
        assertTrue(acks.all { it.streamId == STREAM })
        assertEquals(acks.map { it.throughRseq }.sorted(), acks.map { it.throughRseq })
        assertEquals(ScoutStreamPosition(STREAM, acks.last().throughRseq.toLong()), store.saved[id])
        // Frame gaps lose nothing with acked delivery
        assertEquals(0, batches.sumOf { it.missedNotifications })
        assertTrue(batches.all { it.batch.firstRseq > 0 })
        assertTrue(updates.isNotEmpty())
        assertTrue(updates.all { it.lostRecords == 0L && !it.restarted })
    }

    @Test
    fun aNewLink_resumesFromTheSavedPosition() = runTest {
        store.saved[id] = ScoutStreamPosition(STREAM, 0)
        run(session(fake()), captureMs = 2_200)
        // The saved position trails the last ack; in this process the stream knows records received since
        assertTrue(store.saved.getValue(id).through > 0)
        val through = streams.streamFor(id).through

        val second = fake()
        run(session(second), captureMs = 0)

        val hello = second.requests.first().hello
        assertEquals(STREAM, hello.streamId)
        assertEquals(through + 1, hello.resumeFromRseq.toLong())
    }

    @Test
    fun flushAcks_acknowledgesEverythingAtOnce() = runTest {
        val fake = fake()
        val session = session(fake)
        run(session, captureMs = 1_100)
        val stop = async { session.applyCapture(null) }
        runCurrent()
        advanceTimeBy(200)
        stop.await()
        val received = batches.sumOf { it.batch.recordsCount }.toLong()
        assertTrue(fake.acks().last().throughRseq < received)

        session.flushAcks()

        assertEquals(received, fake.acks().last().throughRseq.toLong())
    }

    @Test
    fun noSurvey_noAcksThenHelloAgainOnceOneRuns() = runTest {
        val fake = fake()
        val settings = settings(consuming = false)
        val session = session(fake, settings = settings)
        run(session, captureMs = 2_200)

        // Records reach the listener (for live screens) but stay unacknowledged on the board
        assertTrue(batches.isNotEmpty())
        assertTrue(fake.acks().isEmpty())
        session.flushAcks()
        assertTrue(fake.acks().isEmpty())

        settings.consuming = true
        advanceTimeBy(1_500)
        runCurrent()

        val hellos = fake.requests.filter { it.commandCase == ControlRequest.CommandCase.HELLO }.map { it.hello }
        assertEquals(2, hellos.size)
        // The board resends everything from the first record nobody consumed
        assertEquals(STREAM, hellos[1].streamId)
        assertEquals(1, hellos[1].resumeFromRseq)
    }

    @Test
    fun skipBacklog_acknowledgesThroughTheBoardsNextRseq() = runTest {
        // No survey consumed anything, so nothing was acknowledged and the phone's through is 0
        val fake = fake()
        val session = session(fake, settings = settings(consuming = false))
        run(session, captureMs = 1_100)
        val stop = async { session.applyCapture(null) }
        runCurrent()
        advanceTimeBy(1_200)
        stop.await()
        val sent = batches.sumOf { it.batch.recordsCount }.toLong()
        assertTrue(fake.acks().isEmpty())

        session.skipBacklog()

        // Everything the board stores is freed on purpose, and it is not counted as lost
        assertEquals(sent, fake.acks().single().throughRseq.toLong())
        assertEquals(sent, streams.streamFor(id).through)
        assertTrue(updates.all { it.lostRecords == 0L })
    }

    @Test
    fun a10Board_keepsThe10BehaviorThoughTheAppAsked() = runTest {
        val fake = fake(streamId = 0, skipEveryNth = 3)
        val session = session(fake)

        run(session, captureMs = 3_000)

        assertTrue(fake.requests.first().hello.recordsAck)
        assertFalse(session.linkInfo!!.ackedDelivery)
        assertTrue(fake.acks().isEmpty())
        assertTrue(updates.isEmpty())
        assertTrue(batches.sumOf { it.missedNotifications } > 0)
        assertTrue(store.saved.isEmpty())
    }

    @Test
    fun aSessionWithoutAckSettings_neverAsks() = runTest {
        val fake = fake()
        run(session(fake, acked = false), captureMs = 2_000)

        assertFalse(fake.requests.first().hello.recordsAck)
        assertTrue(fake.acks().isEmpty())
        assertTrue(batches.all { it.batch.firstRseq == 0 })
    }

    private companion object {
        const val ADDRESS = "02:00:5E:00:AB:CD"
        const val STREAM = 0x5EED1234
    }
}

package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.ApObservation
import com.craxiom.networksurvey.board.v1.BoardInfo
import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.HelloResult
import com.craxiom.networksurvey.board.v1.Record
import com.craxiom.networksurvey.board.v1.RecordBatch
import com.craxiom.networksurvey.scout.link.ReceivedRecordBatch
import com.craxiom.networksurvey.scout.link.ScoutAckedDelivery
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutClock
import com.craxiom.networksurvey.scout.link.ScoutCompatibility
import com.craxiom.networksurvey.scout.link.ScoutLinkFailure
import com.craxiom.networksurvey.scout.link.ScoutLinkInfo
import com.craxiom.networksurvey.scout.link.ScoutRecordStreams
import com.craxiom.networksurvey.scout.link.ScoutStreamPosition
import com.craxiom.networksurvey.scout.link.ScoutStreamPositionStore
import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate
import com.craxiom.networksurvey.scout.model.ScoutId
import com.craxiom.networksurvey.scout.model.WifiSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The link state's details, its run of failed attempts, catch-up, refused captures and restarts. */
class ScoutLinkStateTest {
    private val clock = object : ScoutClock {
        override fun wallMs(): Long = 0
        override fun elapsedMs(): Long = 0
    }
    private val state = ScoutLinkState(clock)
    private val events = state.events(onEvent = {}, listeners = emptyList(), scoutId = { null })

    @Test
    fun aLinkWithout1_1AckedDelivery_marksTheScoutAsKeepingOnlyItsNewestRecords_acrossLinks() {
        fun inputs() = state.inputs(null, WifiSource.SCOUT, hasPermission = true, bluetoothOn = true, capturing = false)
        // Not known before the first link
        assertFalse(inputs().keepsOnlyRecent)

        // A 1.1 board that declined acked delivery (its ring is not in PSRAM) answers like 1.0
        val declined = HelloResult.newBuilder().setCompatible(true).setProtocolMinor(1).setRecordsAck(false).build()
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, declined, ScoutCompatibility.COMPATIBLE))
        events.onLinkLost(ScoutLinkFailure.LINK_LOST)
        assertTrue(inputs().keepsOnlyRecent)
        assertNull(inputs().orphanMaxMs)

        val acked = HelloResult.newBuilder().setCompatible(true).setProtocolMinor(1).setRecordsAck(true).setOrphanMaxS(14_400).build()
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, acked, ScoutCompatibility.COMPATIBLE))
        events.onLinkLost(ScoutLinkFailure.LINK_LOST)
        assertFalse(inputs().keepsOnlyRecent)
        assertEquals(14_400_000L, inputs().orphanMaxMs)

        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        state.forgetScout()
        assertFalse(inputs().keepsOnlyRecent)
    }

    @Test
    fun anOffStatus_marksTheScoutTurnedOffOnce_untilTheNextLinkOrConnect() {
        val heard = mutableListOf<ScoutLinkState.Event>()
        val offState = ScoutLinkState(clock)
        val offEvents = offState.events(onEvent = { heard += it }, listeners = emptyList(), scoutId = { null })
        offEvents.onPhase(ScoutLinkPhase.CONNECTING)
        offEvents.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        offEvents.onPhase(ScoutLinkPhase.READY)
        offEvents.onStatus(BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).build())
        assertFalse(offState.turnedOff)

        val off = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_OFF).build()
        offEvents.onStatus(off)
        offEvents.onStatus(off)
        assertTrue(offState.turnedOff)
        assertTrue(offState.inputs(null, WifiSource.SCOUT, true, true, false).turnedOff)
        assertEquals(1, heard.count { it == ScoutLinkState.Event.TurnedOff })

        // The link drops and the app lets go: it stays off
        offEvents.onLinkLost(ScoutLinkFailure.LINK_LOST)
        offEvents.onPhase(ScoutLinkPhase.IDLE)
        assertTrue(offState.turnedOff)

        // Connect, or the next link that comes up, ends it
        offState.clearTurnedOff()
        assertFalse(offState.turnedOff)
        offEvents.onStatus(off)
        offEvents.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        assertFalse(offState.turnedOff)
    }

    @Test
    fun aLinkTheAppClosed_dropsItsMtuAndStatus_butKeepsTheBoardInfo() {
        val info = BoardInfo.newBuilder().setFirmwareVersion("0.1.0").build()
        events.onPhase(ScoutLinkPhase.CONNECTING)
        events.onReady(ScoutLinkInfo(info, mtu = 517, hello = null, compatibility = ScoutCompatibility.COMPATIBLE))
        events.onPhase(ScoutLinkPhase.READY)
        events.onStatus(BoardStatus.newBuilder().setCurrentChannel(36).build())
        assertEquals(517, state.details.value.mtu)

        events.onPhase(ScoutLinkPhase.IDLE)
        assertEquals(0, state.details.value.mtu)
        assertNull(state.details.value.status)
        assertEquals(info, state.details.value.info)
    }

    @Test
    fun theRunOfFailedAttempts_countsOnlyThoseThatReachedTheScout_andEndsWhenTheLinkIsReadyOrIdle() {
        events.onPhase(ScoutLinkPhase.CONNECTING)
        repeat(2) { events.onAttemptFailed(reachedScout = true) }
        assertEquals(2, failed())
        events.onAttemptFailed(reachedScout = false)
        assertEquals(0, failed())
        repeat(3) { events.onAttemptFailed(reachedScout = true) }
        events.onPhase(ScoutLinkPhase.IDLE)
        assertEquals(0, failed())
        events.onPhase(ScoutLinkPhase.CONNECTING)
        events.onAttemptFailed(reachedScout = true)
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        assertEquals(0, failed())
    }

    @Test
    fun catchUp_endsWhenTheCaptureStopsAndStaysOffWithoutOne() {
        events.onCaptureChanged(ScoutCapture(), null)
        events.onRecords(lateBatch())
        assertNotNull(catchUp())

        events.onCaptureChanged(null, null)
        assertNull(catchUp())

        // Stop's last batch can still arrive late; with no capture nothing would ever end it
        events.onRecords(lateBatch())
        assertNull(catchUp())
    }

    @Test
    fun catchUp_endsOnANewLink() {
        events.onCaptureChanged(ScoutCapture(), null)
        events.onRecords(lateBatch())
        assertNotNull(catchUp())

        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        assertNull(catchUp())
    }

    @Test
    fun aRefusedCapture_lastsUntilTheBoardTakesOneOrTheLinkEnds() {
        fun rejected() = state.inputs(null, WifiSource.SCOUT, hasPermission = true, bluetoothOn = true, capturing = false).captureRejected

        events.onCaptureRejected()
        assertTrue(rejected())
        events.onCaptureChanged(ScoutCapture(), null)
        assertFalse(rejected())

        events.onCaptureRejected()
        events.onLinkLost(ScoutLinkFailure.LINK_LOST)
        assertFalse(rejected())

        events.onCaptureRejected()
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        assertFalse(rejected())
    }

    @Test
    fun heldRecords_fromABacklogNothingConsumedOrAnIdleBoardStillHoldingOne() {
        ackedLink()
        events.onStatus(status(BoardState.BOARD_STATE_SURVEYING, backlogBytes = 4_000))
        assertNull(held())

        // Backlog batches arrived that no survey consumed: the board still holds them
        events.onRecordStream(ScoutStreamUpdate(STREAM, 0, false, 0, 4_000, withheld = true))
        assertEquals(4_000L, held())
        events.onRecordStream(ScoutStreamUpdate(STREAM, 0, false, 0, 0, withheld = false))
        assertNull(held())

        // An idle board with a backlog left to send holds it too
        events.onStatus(status(BoardState.BOARD_STATE_IDLE, backlogBytes = 30_720))
        assertEquals(30_720L, held())
        events.onPhase(ScoutLinkPhase.IDLE)
        assertNull(held())
    }

    @Test
    fun heldRecords_aDiscardHidesThemUntilTheNextStatusSaysWhatIsLeft() {
        ackedLink()
        events.onStatus(status(BoardState.BOARD_STATE_IDLE, backlogBytes = 30_720))
        events.onRecordStream(ScoutStreamUpdate(STREAM, 0, false, 0, 30_720, withheld = true))

        state.onDiscarded()
        assertNull(held())
        events.onStatus(status(BoardState.BOARD_STATE_IDLE, backlogBytes = 0))
        assertNull(held())
        events.onStatus(status(BoardState.BOARD_STATE_IDLE, backlogBytes = 800))
        assertEquals(800L, held())
    }

    @Test
    fun heldRecords_needAckedDelivery() {
        events.onPhase(ScoutLinkPhase.CONNECTING)
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, null, ScoutCompatibility.COMPATIBLE))
        events.onPhase(ScoutLinkPhase.READY)
        events.onStatus(status(BoardState.BOARD_STATE_IDLE, backlogBytes = 30_720))
        assertNull(held())
    }

    @Test
    fun aRestartOfAnIdleBoardTheFinishedSurveyDrained_isNoDataMissed_andTheSurveysOwnDropsStay() {
        val streams = ScoutRecordStreams(NoSavedPositions)
        drainedSurvey(streams, nextRseq = 11)

        // Power cycled after the survey: the next link sees a new stream
        ackedLink()
        events.onRecordStream(ScoutAckedDelivery(ID, streams).onHello(acked(0x0BADF00D, first = 1, next = 1)))

        val drops = state.details.value.drops
        assertFalse(drops.boardRestarted)
        // The board's real drops during that survey stay with it until the next capture
        assertEquals(5L, drops.rawFrames)
    }

    @Test
    fun aRestartWhileTheBoardHeldAStoppedSurveysRecords_isDataMissed() {
        val streams = ScoutRecordStreams(NoSavedPositions)
        // The drain stalled: records 11 to 49 stay unacknowledged on the board
        drainedSurvey(streams, nextRseq = 50)

        ackedLink()
        events.onRecordStream(ScoutAckedDelivery(ID, streams).onHello(acked(0x0BADF00D, first = 1, next = 1)))

        assertTrue(state.details.value.drops.boardRestarted)
    }

    @Test
    fun aRestartDuringTheCapture_isDataMissed() {
        val streams = ScoutRecordStreams(NoSavedPositions)
        val delivery = ScoutAckedDelivery(ID, streams).also { it.consuming = true }
        ackedLink()
        state.startCapture()
        events.onCaptureChanged(ScoutCapture(), null)
        events.onRecordStream(delivery.onHello(acked(STREAM, first = 1, next = 1)))
        events.onRecordStream(delivery.onStatus(rseqStatus(BoardState.BOARD_STATE_SURVEYING, STREAM, next = 1)))

        events.onRecordStream(delivery.onStatus(rseqStatus(BoardState.BOARD_STATE_SURVEYING, 0x0BADF00D, next = 1)))

        assertTrue(state.details.value.drops.boardRestarted)
    }

    /**
     * A survey on stream [STREAM] that consumed records 1 to 10, saw 5 raw frames dropped, and
     * stopped with the idle board's `next_rseq` at [nextRseq] (11: drained).
     */
    private fun drainedSurvey(streams: ScoutRecordStreams, nextRseq: Int) {
        val delivery = ScoutAckedDelivery(ID, streams).also { it.consuming = true }
        ackedLink()
        state.startCapture()
        events.onCaptureChanged(ScoutCapture(), null)
        events.onRecordStream(delivery.onHello(acked(STREAM, first = 1, next = 1)))
        events.onStatus(rawStatus(dropped = 0, uptimeMs = 1_000))
        events.onStatus(rawStatus(dropped = 5, uptimeMs = 2_000))
        delivery.onBatch(ReceivedRecordBatch(0, 0, numbered(first = 1, count = 10), receivedAtMs = 0))
        delivery.consuming = false
        events.onCaptureChanged(null, null)
        val last = rseqStatus(BoardState.BOARD_STATE_IDLE, STREAM, next = nextRseq)
        events.onStatus(last)
        events.onRecordStream(delivery.onStatus(last))
        events.onPhase(ScoutLinkPhase.IDLE)
        assertFalse(state.details.value.drops.boardRestarted)
    }

    private fun acked(stream: Int, first: Int, next: Int) = HelloResult.newBuilder().setCompatible(true).setRecordsAck(true)
        .setStreamId(stream).setResumeRseq(first).setFirstAvailableRseq(first).setNextRseq(next).build()

    private fun rseqStatus(boardState: BoardState, stream: Int, next: Int) = BoardStatus.newBuilder().setState(boardState)
        .setStreamId(stream).setFirstAvailableRseq(1).setNextRseq(next).build()

    private fun rawStatus(dropped: Int, uptimeMs: Long) =
        BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_SURVEYING).setDroppedRawFrames(dropped).setUptimeMs(uptimeMs).build()

    private fun numbered(first: Int, count: Int) = RecordBatch.newBuilder().setTimeSynced(true).setFirstRseq(first)
        .addAllRecords(List(count) { Record.getDefaultInstance() }).build()

    private object NoSavedPositions : ScoutStreamPositionStore {
        override fun streamPosition(id: ScoutId): ScoutStreamPosition? = null
        override fun saveStreamPosition(id: ScoutId, position: ScoutStreamPosition) = Unit
        override fun removeStreamPosition(id: ScoutId) = Unit
    }

    private fun ackedLink() {
        val hello = HelloResult.newBuilder().setCompatible(true).setRecordsAck(true).setStreamId(STREAM).build()
        events.onPhase(ScoutLinkPhase.CONNECTING)
        events.onReady(ScoutLinkInfo(BoardInfo.getDefaultInstance(), 517, hello, ScoutCompatibility.COMPATIBLE))
        events.onPhase(ScoutLinkPhase.READY)
    }

    private fun status(boardState: BoardState, backlogBytes: Int) =
        BoardStatus.newBuilder().setState(boardState).setStreamId(STREAM).setBacklogBytes(backlogBytes).build()

    private fun held() = state.inputs(null, WifiSource.SCOUT, hasPermission = true, bluetoothOn = true, capturing = false).heldBytes

    /** One record far older than its arrival, as a board's buffered backlog is. */
    private fun lateBatch(): ReceivedRecordBatch {
        val record = Record.newBuilder().setAp(ApObservation.newBuilder().setBoardTimeMs(1_000))
        val batch = RecordBatch.newBuilder().setTimeSynced(true).addRecords(record).build()
        return ReceivedRecordBatch(0, 0, batch, receivedAtMs = 120_000)
    }

    private fun catchUp() = state.inputs(null, WifiSource.SCOUT, hasPermission = true, bluetoothOn = true, capturing = true).catchUp

    private companion object {
        const val STREAM = 0x5EED1234
        val ID = ScoutId("NS-02005E00ABCD")
    }

    private fun failed(): Int = state.inputs(null, WifiSource.SCOUT, hasPermission = true, bluetoothOn = true, capturing = false).failedAfterConnect
}

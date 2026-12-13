package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ControlResponse
import com.craxiom.networksurvey.board.v1.HelloResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's acked delivery rules (protocol.md section 8): dedupe by `rseq`, the contiguous
 * `through`, exact losses from `first_available_rseq`, and restarts. The worked example uses the
 * firmware fixtures' numbers: stream 0x5EED1234, saved `through` 1000.
 */
class ScoutRecordStreamTest {
    private val stream = 0x5EED1234
    private val saved = ScoutStreamPosition(stream, through = 1000)

    private fun hello(streamId: Int = stream, first: Int, next: Int) = HelloResult.newBuilder()
        .setRecordsAck(true).setStreamId(streamId).setResumeRseq(first).setFirstAvailableRseq(first).setNextRseq(next).build()

    private fun status(first: Int, next: Int, streamId: Int = stream, state: BoardState = BoardState.BOARD_STATE_IDLE) =
        BoardStatus.newBuilder().setStreamId(streamId).setFirstAvailableRseq(first).setNextRseq(next).setState(state).build()

    @Test
    fun workedExample_fromTheFixtures() {
        val records = ScoutRecordStream(saved)
        assertEquals(1001L, records.resumeFrom())

        val helloResult = ControlResponse.parseFrom(ScoutFixtureFiles.bytes("proto/control_response_hello_acked.bin")).hello
        assertEquals(ScoutStreamChange(lostRecords = 0, restarted = false), records.onHello(helloResult))
        assertEquals(399L, records.backlogRemaining)

        // Live 1400 and backlog 1001 to 1002 arrive in either order
        assertArrayEquals(booleanArrayOf(true), records.accept(1400, 1))
        assertEquals(1000L, records.through)
        assertArrayEquals(booleanArrayOf(true, true), records.accept(1001, 2))
        assertEquals(1002L, records.through)
        records.accept(1003, 10)
        assertEquals(1012L, records.through)

        // The board freed up to 1012 after the ack: nothing lost
        val status = BoardStatus.parseFrom(ScoutFixtureFiles.bytes("proto/board_status_acked.bin"))
        assertEquals(0L, records.onStatus(status).lostRecords)
        assertEquals(1012L, records.through)
        assertEquals(387L, records.backlogRemaining)
    }

    @Test
    fun firstAvailableAboveThrough_countsTheMissingRecordsAsLost() {
        val records = ScoutRecordStream(saved)
        val change = records.onHello(hello(first = 1100, next = 1400))

        assertEquals(99L, change.lostRecords)
        assertEquals(1099L, records.through)
    }

    @Test
    fun loss_skipsRecordsAlreadyReceivedAboveThrough() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))
        records.accept(1400, 5)
        records.accept(1010, 2)

        // The ring overwrote 1001 to 1404: 1010, 1011 and 1400 to 1404 had arrived
        val lost = records.onStatus(status(first = 1405, next = 1500)).lostRecords

        assertEquals(404L - 7, lost)
        assertEquals(1404L, records.through)
    }

    @Test
    fun loss_movesThroughOnOverRecordsHeldAboveTheGap() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))
        records.accept(1400, 10)

        assertEquals(399L, records.onStatus(status(first = 1400, next = 1450)).lostRecords)
        assertEquals(1409L, records.through)
        assertEquals(0L, records.backlogRemaining)
    }

    @Test
    fun accept_dropsDuplicatesAndRecordsAtOrBelowThrough() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))
        records.accept(1400, 3)

        assertArrayEquals(booleanArrayOf(false, false, true), records.accept(999, 3))
        assertArrayEquals(booleanArrayOf(true, false, false, false, true), records.accept(1399, 5))
        assertArrayEquals(booleanArrayOf(false), records.accept(1001, 1))
        assertEquals(1001L, records.through)
    }

    @Test
    fun accept_mergesOutOfOrderRunsIntoOneThrough() {
        val records = ScoutRecordStream(ScoutStreamPosition(stream, 0))
        records.onHello(hello(first = 1, next = 100))
        records.accept(50, 50)
        records.accept(20, 10)
        records.accept(1, 10)
        assertEquals(10L, records.through)

        records.accept(11, 9)
        assertEquals(29L, records.through)
        records.accept(30, 20)
        assertEquals(99L, records.through)
    }

    @Test
    fun restart_startsOverForTheNewStreamAndCountsItsLosses() {
        val records = ScoutRecordStream(saved)

        val change = records.onHello(hello(streamId = 0x0BADF00D, first = 5, next = 60))

        assertTrue(change.restarted)
        assertEquals(4L, change.lostRecords)
        assertEquals(0x0BADF00D, records.streamId)
        assertEquals(4L, records.through)
        assertEquals(ScoutStreamPosition(0x0BADF00D, 4), records.position())
    }

    @Test
    fun nothingSaved_doesNotCountRecordsThatWereNeverThisPhones() {
        val records = ScoutRecordStream()
        assertNull(records.position())
        assertEquals(0L, records.resumeFrom())

        val change = records.onHello(hello(first = 5000, next = 5200))

        assertEquals(ScoutStreamChange(lostRecords = 0, restarted = false), change)
        assertEquals(4999L, records.through)
        assertEquals(200L, records.backlogRemaining)
    }

    @Test
    fun statusOfAnotherStream_isARestart() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))

        val change = records.onStatus(status(first = 1, next = 3, streamId = 0x12345678))

        assertTrue(change.restarted)
        assertEquals(0L, records.through)
        assertEquals(0x12345678, records.streamId)
    }

    @Test
    fun statusWithoutAStream_changesNothing() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))

        val change = records.onStatus(BoardStatus.getDefaultInstance())

        assertFalse(change.restarted)
        assertEquals(0L, change.lostRecords)
        assertEquals(1000L, records.through)
    }

    @Test
    fun rseqAbove2Pow31_staysUnsigned() {
        val high = 0xF000_0000L
        val records = ScoutRecordStream(ScoutStreamPosition(stream, high))
        records.onHello(hello(first = (high + 1).toInt(), next = (high + 11).toInt()))

        records.accept(high + 1, 10)

        assertEquals(high + 10, records.through)
        assertEquals(0L, records.backlogRemaining)
    }

    @Test
    fun peekNew_notesNothing() {
        val records = ScoutRecordStream(saved)
        records.accept(1001, 2)

        assertArrayEquals(booleanArrayOf(false, true, true), records.peekNew(1002, 3))
        assertEquals(1002L, records.through)
        assertArrayEquals(booleanArrayOf(true), records.accept(1003, 1))
    }

    @Test
    fun discardThrough_movesThroughWithoutALoss() {
        val records = ScoutRecordStream(saved)
        records.accept(1001, 2)
        records.accept(1100, 5)

        // 1003 to 1099 and 1105 to 1199 were never received: 192 discarded
        assertEquals(192L, records.discardThrough(1199))
        assertEquals(1199L, records.through)
        assertFalse(records.accept(1150, 1)[0])
        // A Status afterward finds nothing lost
        assertEquals(0L, records.onStatus(status(first = 1200, next = 1300)).lostRecords)
    }
    @Test
    fun restartOfAnIdleBoardThePhoneEmptied_losesNothing() {
        val records = ScoutRecordStream(saved)
        records.onHello(hello(first = 1001, next = 1400))
        records.accept(1001, 399)
        // A drained survey: the idle board stores nothing the phone has not consumed
        records.onStatus(status(first = 1400, next = 1400))
        assertFalse(records.boardHoldsRecords)

        // Power cycled (or it turned itself off and back on): a new stream at the next Hello
        val change = records.onHello(hello(streamId = 0x0BADF00D, first = 1, next = 1))

        assertTrue(change.restarted)
        assertFalse(change.restartLostRecords)
    }

    @Test
    fun restartWhileTheBoardHeldRecords_losesThem() {
        // A stopped survey's records still unacknowledged on the board (a held backlog)
        val held = ScoutRecordStream(saved)
        held.onHello(hello(first = 1001, next = 1400))
        held.onStatus(status(first = 1001, next = 1400))
        assertTrue(held.boardHoldsRecords)
        assertTrue(held.onHello(hello(streamId = 0x0BADF00D, first = 1, next = 1)).restartLostRecords)

        // A capture running: the board stores more after the last Status, so even a phone that had
        // everything that Status counted loses what came after it
        val capturing = ScoutRecordStream(saved)
        capturing.onHello(hello(first = 1001, next = 1001))
        capturing.onStatus(status(first = 1001, next = 1001, state = BoardState.BOARD_STATE_SURVEYING))
        assertTrue(capturing.onStatus(status(first = 1, next = 1, streamId = 0x0BADF00D)).restartLostRecords)
    }

    @Test
    fun restartAfterAnAppRestart_isALossOnlyWhenTheSavedRangesShowHeldRecords() {
        // Nothing saved above through: the app can't tell the board held anything, so no loss
        val drained = ScoutRecordStream(saved)
        assertFalse(drained.onHello(hello(streamId = 0x0BADF00D, first = 1, next = 1)).restartLostRecords)

        // Records consumed above an unconsumed gap: the board held that gap
        val gap = ScoutRecordStream(ScoutStreamPosition(stream, through = 1000, consumed = listOf(1400L..1410L)))
        assertTrue(gap.boardHoldsRecords)
        assertTrue(gap.onHello(hello(streamId = 0x0BADF00D, first = 1, next = 1)).restartLostRecords)
    }
}

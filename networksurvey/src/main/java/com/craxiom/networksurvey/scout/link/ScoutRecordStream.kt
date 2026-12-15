package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.HelloResult

/**
 * Where the phone stands in one board's record stream (protocol.md section 8, "Resuming"): the
 * stream it last received and `through`, the highest `rseq` such that every record from 1 to it
 * was consumed (received for a survey, or skipped) or counted as lost, and the records consumed
 * above it. Saved per board, so a reconnect or an app restart resumes there and does not hand a
 * survey records it already consumed (for example records a live screen showed).
 */
data class ScoutStreamPosition(
    /** The board's `stream_id` (a fixed32, so any Int value), never 0 for a saved position. */
    val streamId: Int,
    /** Unsigned 32-bit `rseq`, kept in a Long. */
    val through: Long,
    /** Consumed `rseq` ranges above `through + 1`, sorted and disjoint. */
    val consumed: List<LongRange> = emptyList(),
)

/** What a HelloResult or a Status changed in a [ScoutRecordStream]. */
data class ScoutStreamChange(
    /** Records the ring overwrote before the phone received them, newly counted. */
    val lostRecords: Long,
    /** The board started a new stream (it restarted): whatever the old one still held is gone, uncounted. */
    val restarted: Boolean,
    /**
     * The restart lost records the phone still needed: the board, when last heard, stored records
     * of the old stream the phone had not consumed, skipped or counted as lost, or was capturing
     * more. False for a restart of a board the phone had emptied, which loses nothing.
     */
    val restartLostRecords: Boolean = false,
)

/**
 * The phone's side of acked delivery for one board (protocol.md section 8): which `rseq` values
 * arrived, the contiguous `through` it acknowledges, and the exact loss count from
 * `first_available_rseq`. Pure logic with no link, so the rules are unit tested.
 *
 * Received records above `through` are kept as sorted, disjoint ranges. Backlog and live records
 * are two increasing runs, so the list stays at two or three ranges. `rseq` values are unsigned
 * 32-bit and held in Longs.
 *
 * Not thread safe; the Scout thread owns it. It outlives one connection, so records a dropped link
 * already delivered are recognized when the board sends them again as backlog.
 */
class ScoutRecordStream(saved: ScoutStreamPosition? = null) {
    /** The board's stream, 0 before the phone has seen one. */
    var streamId: Int = saved?.streamId ?: 0
        private set

    /** Every `rseq` up to this one was consumed (received for a survey, or skipped) or counted as lost. */
    var through: Long = saved?.through ?: 0L
        private set

    /** The last backlog `rseq` of the current connection (`HelloResult.next_rseq - 1`). */
    private var backlogEnd = 0L

    /** Received ranges above `through + 1`, each `[start, end]`, sorted and disjoint. */
    private val ranges = ArrayList<LongArray>()

    /**
     * The board's `next_rseq` as last heard for this stream, 0 when not heard in this process. A
     * saved position does not keep it, so after an app restart it is known only from the ranges
     * consumed above `through` (the board stored the records below them).
     */
    private var boardNext = 0L

    /** The board was capturing when last heard (Status `SURVEYING`), so it kept storing records. */
    private var boardSurveying = false

    init {
        saved?.consumed?.forEach { if (it.first <= it.last && it.first > through) addRange(it.first, it.last) }
        absorb()
        ranges.lastOrNull()?.let { boardNext = it[1] + 1 }
    }

    /** @return The position to save, null before the phone has seen a stream. */
    fun position(): ScoutStreamPosition? =
        if (streamId == 0) null else ScoutStreamPosition(streamId, through, ranges.map { it[0]..it[1] })

    /** @return The `resume_from_rseq` for Hello: `through + 1`, or 0 with no stream saved. */
    fun resumeFrom(): Long = if (streamId == 0) 0L else through + 1

    /** Backlog records of this connection not yet received or counted as lost. */
    val backlogRemaining: Long
        get() = (backlogEnd - through).coerceAtLeast(0L) - receivedIn(through + 1, backlogEnd)

    /**
     * True when the board, as last heard, held records of this stream the phone still needs:
     * stored above `through` (not consumed, skipped or counted as lost yet), or a capture storing
     * more. A restart loses those, and only those (protocol.md section 8, "Resuming").
     */
    val boardHoldsRecords: Boolean
        get() = boardSurveying || boardNext - 1 > through

    /**
     * Applies a HelloResult that turned acked delivery on: notes a new stream, the backlog of this
     * connection and the records lost before it.
     *
     * With no stream seen yet, the records below `first_available_rseq` were never this phone's to
     * receive (another app, or a 1.0 connection, freed them), so they are not counted as lost.
     */
    fun onHello(hello: HelloResult): ScoutStreamChange {
        val firstAvailable = unsigned(hello.firstAvailableRseq)
        val held = boardHoldsRecords
        val restarted = adoptStream(hello.streamId, firstAvailable)
        backlogEnd = (unsigned(hello.nextRseq) - 1).coerceAtLeast(0L)
        // HelloResult does not say whether the board captures; the next Status does
        boardNext = unsigned(hello.nextRseq)
        return ScoutStreamChange(advanceTo(firstAvailable), restarted, restartLostRecords = restarted && held)
    }

    /** Applies a Status on an acked connection: a new stream, and records lost since the last one. */
    fun onStatus(status: BoardStatus): ScoutStreamChange {
        if (status.streamId == 0) return NO_CHANGE
        val firstAvailable = unsigned(status.firstAvailableRseq)
        val held = boardHoldsRecords
        val restarted = adoptStream(status.streamId, firstAvailable)
        if (restarted) backlogEnd = 0L
        boardNext = unsigned(status.nextRseq)
        boardSurveying = status.state == BoardState.BOARD_STATE_SURVEYING
        val lost = if (firstAvailable == 0L) 0L else advanceTo(firstAvailable)
        return ScoutStreamChange(lost, restarted, restartLostRecords = restarted && held)
    }

    /**
     * Notes a batch of [count] records numbered from [firstRseq].
     *
     * @return For each record, true when it is new and false when the phone already has it.
     */
    fun accept(firstRseq: Long, count: Int): BooleanArray {
        val fresh = BooleanArray(count) { index -> isNew(firstRseq + index) }
        if (count > 0) {
            val start = maxOf(firstRseq, through + 1)
            val end = firstRseq + count - 1
            if (start <= end) addRange(start, end)
            absorb()
        }
        return fresh
    }

    /**
     * @return For each of [count] records numbered from [firstRseq], true when the phone does not
     * have it yet. Unlike [accept] it notes nothing, for records that arrive with no survey to
     * consume them: they stay unacknowledged on the board.
     */
    fun peekNew(firstRseq: Long, count: Int): BooleanArray = BooleanArray(count) { index -> isNew(firstRseq + index) }

    /**
     * Discards every record up to [last] on purpose (the user skipped them): `through` moves to
     * [last] and nothing is counted as lost.
     *
     * @return How many records were discarded without being received.
     */
    fun discardThrough(last: Long): Long = advanceTo(last + 1)

    private fun isNew(rseq: Long): Boolean = rseq > through && ranges.none { rseq >= it[0] && rseq <= it[1] }

    /** @return True when [boardStream] replaces a stream the phone already had (a restart). */
    private fun adoptStream(boardStream: Int, firstAvailable: Long): Boolean {
        if (boardStream == 0 || boardStream == streamId) return false
        val restarted = streamId != 0
        streamId = boardStream
        ranges.clear()
        through = if (restarted) 0L else (firstAvailable - 1).coerceAtLeast(0L)
        boardNext = 0L
        boardSurveying = false
        return restarted
    }

    /**
     * Every `rseq` below [firstAvailable] is gone from the board: those not received are lost.
     *
     * @return How many were lost.
     */
    private fun advanceTo(firstAvailable: Long): Long {
        if (firstAvailable <= through + 1) return 0L
        val last = firstAvailable - 1
        val lost = (last - through) - receivedIn(through + 1, last)
        ranges.removeAll { it[1] <= last }
        ranges.firstOrNull()?.let { if (it[0] <= last) it[0] = firstAvailable }
        through = last
        absorb()
        return lost
    }

    /** @return How many received `rseq` values lie in `[start, end]`. */
    private fun receivedIn(start: Long, end: Long): Long {
        if (end < start) return 0L
        return ranges.sumOf { (minOf(it[1], end) - maxOf(it[0], start) + 1).coerceAtLeast(0L) }
    }

    private fun addRange(start: Long, end: Long) {
        var newStart = start
        var newEnd = end
        val iterator = ranges.iterator()
        while (iterator.hasNext()) {
            val range = iterator.next()
            // Touching ranges merge too, so the list stays minimal
            if (range[1] + 1 >= newStart && range[0] <= newEnd + 1) {
                newStart = minOf(newStart, range[0])
                newEnd = maxOf(newEnd, range[1])
                iterator.remove()
            }
        }
        val index = ranges.indexOfFirst { it[0] > newStart }.takeIf { it >= 0 } ?: ranges.size
        ranges.add(index, longArrayOf(newStart, newEnd))
    }

    /** Moves `through` over received ranges that now continue it. */
    private fun absorb() {
        while (ranges.isNotEmpty() && ranges[0][0] <= through + 1) {
            through = maxOf(through, ranges.removeAt(0)[1])
        }
    }

    companion object {
        private val NO_CHANGE = ScoutStreamChange(lostRecords = 0L, restarted = false)

        /** @return The uint32 [value] (protobuf-java holds it in an Int) as a Long. */
        @JvmStatic
        fun unsigned(value: Int): Long = Integer.toUnsignedLong(value)
    }
}

package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.HelloResult
import com.craxiom.networksurvey.scout.link.ScoutRecordStream.Companion.unsigned
import com.craxiom.networksurvey.scout.model.ScoutId
import timber.log.Timber

/** What acked delivery learned from a HelloResult or a Status, for the drop and catch-up trackers. */
data class ScoutStreamUpdate(
    val streamId: Int,
    /** Records the ring overwrote before the phone received them, newly counted. */
    val lostRecords: Long,
    /** The board started a new stream: the phone's position in the old one no longer applies. */
    val restarted: Boolean,
    /** Backlog records of this connection not yet received or counted as lost. */
    val backlogRemaining: Long,
    /** `BoardStatus.backlog_bytes`, null for the HelloResult update. */
    val backlogBytes: Long?,
    /** The phone's `through` after the update. */
    val through: Long = 0L,
    /**
     * An idle board has sent everything it stores and the phone consumed it all (Status `IDLE`,
     * `backlog_bytes` 0 and `through` at `next_rseq - 1`): a drain after Stop is done.
     */
    val drained: Boolean = false,
    /**
     * Records arrived on this connection that nothing consumed (a backlog with no survey running),
     * so the board still holds them for the next survey ([ScoutAckedDelivery.unconsumed]).
     */
    val withheld: Boolean = false,
    /** Some of the [withheld] records are Wi-Fi clients or probe requests. */
    val withheldClients: Boolean = false,
    /**
     * The board [restarted] while it held records the phone still needed (unconsumed records, or a
     * capture storing more), so those are lost, number unknown. A restart of a board the phone had
     * emptied, such as one that turned itself off after a drained survey, loses nothing.
     */
    val restartLostRecords: Boolean = false,
)

/**
 * One connection's acked delivery (protocol.md section 8), on top of the board's
 * [ScoutRecordStream]: drops records the phone already has, counts lost ones, and says when an
 * `AckRecords` is due (about once a second while `through` moved, and at once when an idle board
 * has sent everything). The position is saved with every ack.
 *
 * An ack means the records were consumed: stored by a survey ([consuming]), shown by a live screen
 * while no survey runs ([liveViewing], live batches only), or skipped. Anything else is passed on
 * but not noted, and stays unacknowledged on the board for the next survey ([unconsumed] says some
 * did), notably a backlog that arrives with no survey (protocol.md section 8, "No survey, no
 * acks"). Status and Records must be fed in the order they arrived (the loss rule depends on it).
 * Used on the Scout thread only.
 */
class ScoutAckedDelivery(
    private val id: ScoutId,
    private val streams: ScoutRecordStreams,
    private val ackIntervalMs: Long = ACK_INTERVAL_MS,
) {
    private val stream = streams.streamFor(id)

    /** The `through` last acknowledged on this connection; 0 sends any saved `through` again first. */
    private var ackedThrough = 0L
    private var lastAckAtMs: Long? = null

    /** When the position was last saved, so ranges consumed above `through` are saved about once a second. */
    private var lastSaveAtMs: Long? = null

    /** The `through` acknowledged before the last ack, restored when that ack's write fails. */
    private var previousAckedThrough = 0L

    /** True once an idle board reported that every stored record was sent: acknowledge at once. */
    private var drained = false

    /** The latest Status's `next_rseq`, unsigned, 0 before the first one: what Skip discards up to. */
    private var nextRseq = 0L

    /** True while a survey consumes the records: every batch is noted and acknowledged. */
    var consuming = false

    /** True while a live screen wants the capture: with no survey, live batches are noted and acknowledged. */
    var liveViewing = false

    /**
     * True when records arrived since the last Hello with no survey to consume them. The board
     * still holds them; a Hello sent once a survey runs has it send them again.
     */
    var unconsumed = false
        private set

    /** True when some of the [unconsumed] records are Wi-Fi clients or probe requests. */
    private var unconsumedClients = false

    /** Applies the HelloResult that turned acked delivery on, or one for a Hello sent again on the link. */
    fun onHello(hello: HelloResult): ScoutStreamUpdate {
        val change = stream.onHello(hello)
        if (change.restarted) resetAcks()
        clearUnconsumed()
        streams.save(id)
        Timber.i(
            "Scout acked delivery: stream %08x resume %d first %d next %d through %d, lost %d%s",
            stream.streamId, unsigned(hello.resumeRseq), unsigned(hello.firstAvailableRseq), unsigned(hello.nextRseq),
            stream.through, change.lostRecords, restartNote(change),
        )
        return update(change, backlogBytes = null)
    }

    /**
     * @return [received] without the records the phone already has, with no missed notifications
     * (with acked delivery a frame gap loses nothing), or null when every record was a duplicate.
     */
    fun onBatch(received: ReceivedRecordBatch): ReceivedRecordBatch? {
        val batch = received.batch
        val first = unsigned(batch.firstRseq)
        if (first == 0L) {
            // A board on an acked connection always numbers its batches; pass it on rather than lose it
            Timber.w("A Scout batch on an acked connection has no first_rseq")
            return ReceivedRecordBatch(received.sequence, 0, batch, received.receivedAtMs)
        }
        val noted = consuming || (liveViewing && !batch.backlog)
        val fresh = if (noted) stream.accept(first, batch.recordsCount) else stream.peekNew(first, batch.recordsCount)
        if (!noted && fresh.any { it }) {
            unconsumed = true
            if (batch.recordsList.any { it.hasClient() || it.hasProbe() }) unconsumedClients = true
        }
        val kept = when {
            fresh.all { it } -> batch
            fresh.none { it } -> return null
            else -> batch.toBuilder().clearRecords()
                .addAllRecords(batch.recordsList.filterIndexed { index, _ -> fresh[index] }).build()
        }
        return ReceivedRecordBatch(received.sequence, 0, kept, received.receivedAtMs)
    }

    /**
     * Applies a Status: a new stream (the ack state starts over, since the last ack belongs to the
     * old one), records lost, and whether an idle board has sent everything.
     */
    fun onStatus(status: BoardStatus): ScoutStreamUpdate {
        val change = stream.onStatus(status)
        if (change.restarted) {
            resetAcks()
            streams.save(id)
        }
        nextRseq = unsigned(status.nextRseq)
        drained = status.state == BoardState.BOARD_STATE_IDLE && status.backlogBytes == 0 && nextRseq != 0L &&
            stream.through >= nextRseq - 1
        if (change.lostRecords > 0 || change.restarted) {
            Timber.i("Scout lost %d records%s", change.lostRecords, restartNote(change))
        }
        return update(change, unsigned(status.backlogBytes))
    }

    /**
     * @return The `AckRecords` to send now, or null when none is due: `through` (which only moves
     * over consumed or lost records) has not moved since the last ack, or the last one went out
     * less than the interval ago (unless [force] or an idle board has sent everything). The
     * position is saved when one is returned.
     */
    fun ackDue(nowMs: Long, force: Boolean = false): ScoutAckRecords? {
        if (stream.streamId == 0) return null
        val last = lastAckAtMs
        val due = stream.through > ackedThrough && (force || drained || last == null || nowMs - last >= ackIntervalMs)
        if (due) return takeAck(nowMs)
        // Records consumed above an unconsumed backlog move no ack, but must survive an app restart
        val saved = lastSaveAtMs
        if (saved == null || nowMs - saved >= ackIntervalMs) {
            streams.save(id)
            lastSaveAtMs = nowMs
        }
        return null
    }

    /**
     * Skip: discards on purpose everything the board stores, up to the latest Status's
     * `next_rseq - 1`. Those records count as discarded, not lost.
     *
     * @return The `AckRecords` that frees them, or null before the first Status or with nothing to skip.
     */
    fun skip(nowMs: Long): ScoutAckRecords? {
        if (nextRseq == 0L || stream.streamId == 0) return null
        val discarded = stream.discardThrough(nextRseq - 1)
        clearUnconsumed()
        Timber.i("Skipped %d Scout records the survey had not received yet", discarded)
        if (stream.through <= ackedThrough) return null
        return takeAck(nowMs)
    }

    /**
     * The write of [ack] failed (the board can refuse a Control write when its write slots are
     * busy): it is sent again at the next check an interval later, even if `through` stays put.
     */
    fun ackFailed(ack: ScoutAckRecords) {
        if (ackedThrough == ack.through) ackedThrough = previousAckedThrough
    }

    private fun takeAck(nowMs: Long): ScoutAckRecords {
        previousAckedThrough = ackedThrough
        ackedThrough = stream.through
        lastAckAtMs = nowMs
        lastSaveAtMs = nowMs
        streams.save(id)
        return ScoutAckRecords(stream.streamId, stream.through)
    }

    private fun clearUnconsumed() {
        unconsumed = false
        unconsumedClients = false
    }

    /** A new stream: the acks sent so far belong to the old one. */
    private fun resetAcks() {
        ackedThrough = 0L
        previousAckedThrough = 0L
        lastAckAtMs = null
        drained = false
    }

    private fun restartNote(change: ScoutStreamChange): String = when {
        change.restartLostRecords -> ", the board restarted and lost the records it held"
        change.restarted -> ", the board restarted holding nothing the phone needed"
        else -> ""
    }

    private fun update(change: ScoutStreamChange, backlogBytes: Long?) = ScoutStreamUpdate(
        streamId = stream.streamId,
        lostRecords = change.lostRecords,
        restarted = change.restarted,
        backlogRemaining = stream.backlogRemaining,
        backlogBytes = backlogBytes,
        through = stream.through,
        drained = drained,
        withheld = unconsumed,
        withheldClients = unconsumedClients,
        restartLostRecords = change.restartLostRecords,
    )

    companion object {
        /** About once a second, as protocol.md section 8 asks. */
        const val ACK_INTERVAL_MS = 1_000L
    }
}

/** One `AckRecords`: every record of [streamId] up to [through] was consumed or counted as lost. */
data class ScoutAckRecords(val streamId: Int, val through: Long)

package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.HelloResult
import com.craxiom.networksurvey.scout.model.ScoutId
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * A [ScoutSession]'s side of acked delivery (protocol.md section 8): turns it on from the
 * HelloResult, runs every Records and Status notification through [ScoutAckedDelivery], writes the
 * `AckRecords` that are due, and sends Hello again once a survey runs if records arrived before it
 * that no survey consumed (the board then sends them again as backlog).
 *
 * Used on the Scout thread only.
 *
 * @param writeControl Writes a Control request without waiting for an answer.
 * @param helloAgain Sends Hello again on the link, with the current resume point.
 */
internal class ScoutLinkAcks(
    private val settings: ScoutAckSettings,
    private val clock: ScoutClock,
    private val listener: ScoutSessionListener,
    private val writeControl: suspend (ByteArray) -> Unit,
    private val helloAgain: suspend () -> Unit,
) {
    /** The board's ID from Info, the key of its saved stream position. */
    var scoutId: ScoutId? = null

    /** True while a Hello asking for acked delivery waits for its answer. */
    var askedForAcks = false

    /** This link's acked delivery, null unless the board's HelloResult turned it on. */
    var delivery: ScoutAckedDelivery? = null
        private set

    private var ackInFlight = false
    private var helloAgainInFlight = false

    /** @return What Hello asks to resume from, null before Info gave the board's ID. */
    fun resume(): ScoutHelloResume? =
        scoutId?.let { ScoutHelloResume(settings.streams.streamFor(it).position(), settings.locationWindowS) }

    /**
     * Turns acked delivery on from the board's HelloResult, or applies the answer to a Hello sent
     * again. Runs as the Control indication is decoded, before any later notification, because
     * the board may send Records right after answering and every one of them must be counted.
     */
    fun onHelloAnswer(hello: HelloResult) {
        val id = scoutId ?: return
        if (!askedForAcks || !hello.compatible || !hello.recordsAck) return
        val current = delivery ?: ScoutAckedDelivery(id, settings.streams).also { delivery = it }
        sync(current)
        listener.onRecordStream(current.onHello(hello))
    }

    /** @return [received] as the listener should get it, or null when it holds only duplicates. */
    fun onBatch(received: ReceivedRecordBatch): ReceivedRecordBatch? {
        val current = delivery ?: return received
        sync(current)
        return current.onBatch(received)
    }

    fun onStatus(status: BoardStatus) {
        val current = delivery ?: return
        sync(current)
        listener.onRecordStream(current.onStatus(status))
    }

    /** After a Records or Status notification: writes the ack that is due, or asks for a resend. */
    fun afterNotification(closed: Boolean) {
        val current = delivery ?: return
        if (closed) return
        sync(current)
        if (current.consuming && current.unconsumed && !helloAgainInFlight) {
            helloAgainInFlight = true
            settings.scope.launch {
                try {
                    helloAgain()
                } catch (e: ScoutLinkException) {
                    Timber.w(e, "The Scout did not answer Hello sent again")
                } finally {
                    helloAgainInFlight = false
                }
            }
        }
        if (ackInFlight) return
        val ack = current.ackDue(clock.elapsedMs()) ?: return
        ackInFlight = true
        settings.scope.launch {
            try {
                write(ack)
            } finally {
                ackInFlight = false
            }
        }
    }

    /** Acknowledges at once every record consumed so far. */
    suspend fun flush() {
        val current = delivery ?: return
        sync(current)
        current.ackDue(clock.elapsedMs(), force = true)?.let { write(it) }
    }

    /** Skip: frees everything the board stores on purpose (protocol.md section 8, "Stopping and draining"). */
    suspend fun skip() {
        delivery?.skip(clock.elapsedMs())?.let { write(it) }
    }

    private fun sync(current: ScoutAckedDelivery) {
        current.consuming = settings.consuming
        current.liveViewing = settings.liveViewing
    }

    /** Writes [ack]; the board never answers it, so it bypasses the control channel's one-at-a-time rule. */
    private suspend fun write(ack: ScoutAckRecords) {
        try {
            writeControl(ScoutProtocol.ackRecords(ack).build().toByteArray())
        } catch (e: ScoutLinkException) {
            // A broken link reports itself; otherwise (the board's write slots were busy) it goes again
            Timber.d(e, "The Scout ack through %d did not go out", ack.through)
            delivery?.ackFailed(ack)
        }
    }
}

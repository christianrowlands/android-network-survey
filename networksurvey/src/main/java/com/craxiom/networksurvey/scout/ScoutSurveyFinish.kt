package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture

/** How a drain after Stop ended. */
enum class ScoutFinishOutcome {
    /** The board sent everything it stored and the phone acknowledged it all. */
    DRAINED,

    /** The user chose Skip: what was left was acknowledged and discarded on purpose. */
    SKIPPED,

    /** No progress for [ScoutSurveyFinish.STALL_MS]: what is left stays on the board for the next survey. */
    STALLED,

    /** The Scout went away (removed, or its link was closed on purpose): what is left stays on the board. */
    CANCELED,
}

/**
 * Which capture owners have a survey that stores the Scout's records (only those records are
 * acknowledged, protocol.md section 8 "No survey, no acks"), and the drain after a survey's Stop
 * with acked delivery ("Stopping and draining"): the board was told to Stop, and the survey stays
 * open to store what the board still holds. A drain ends when an idle board has sent everything
 * and the last ack went out, when the user skips (the rest is acknowledged and discarded on
 * purpose), or after [STALL_MS] without progress (the rest stays on the board). There is no fixed
 * time limit. Afterward the board stays stopped until the stopping survey lets go of the Scout.
 *
 * Used on the Scout thread only.
 *
 * @param onConsuming Told whether any survey consumes the records, whenever that may have changed.
 * @param flushAcks Sends the last ack at once.
 * @param skipBacklog Acknowledges everything the board stores.
 * @param onEnded Called once the drain ended, before the survey's wait is released.
 */
internal class ScoutSurveyFinish(
    private val scope: CoroutineScope,
    private val onConsuming: (Boolean) -> Unit,
    private val flushAcks: suspend () -> Unit,
    private val skipBacklog: suspend () -> Unit,
    private val onEnded: (ScoutFinishOutcome) -> Unit,
    private val stallMs: Long = STALL_MS,
) {
    private val consumers = IdentityHashMap<Any, Unit>()
    private var holdStopped = false
    private var done: CompletableFuture<Unit>? = null
    private var ending = false
    private var stallJob: Job? = null
    private var lastThrough = -1L
    private var lastBytes: Long? = null

    /** True from [begin] until the survey's wait is released. */
    val active: Boolean get() = done != null

    /** True while some capture owner's survey stores the records. */
    val consuming: Boolean get() = consumers.isNotEmpty()

    /** True while the board must stay stopped: a drain runs, or one ended and its survey still holds the Scout. */
    val holdsBoardStopped: Boolean get() = active || holdStopped

    /** Notes whether [owner] has a survey that stores the records it gets. */
    fun setConsumer(owner: Any, consuming: Boolean) {
        if (consuming) consumers[owner] = Unit else consumers.remove(owner)
        // The stopping survey let go: the board may capture again for anyone else
        if (consumers.isEmpty()) holdStopped = false
        onConsuming(consumers.isNotEmpty())
    }

    /** A capture starts with no other owner: nothing from an earlier drain holds the board. */
    fun onCaptureStart() {
        holdStopped = false
    }

    /** What the board last said it still has to send, null before its first Status. */
    var remainingBytes: Long? = null
        private set

    /** Starts a drain; [survey] completes when it ends. */
    fun begin(survey: CompletableFuture<Unit>) {
        done = survey
        ending = false
        lastThrough = -1L
        lastBytes = null
        remainingBytes = null
        Timber.i("Finishing the survey: the Scout sends what it still stores")
        watchForStall()
    }

    /** Notes the board's progress from a HelloResult or a Status, and ends the drain once it is done. */
    fun onUpdate(update: ScoutStreamUpdate) {
        if (!active || ending) return
        val bytes = update.backlogBytes
        val before = lastBytes
        val progressed = update.through > lastThrough || (bytes != null && before != null && bytes < before)
        lastThrough = maxOf(lastThrough, update.through)
        if (bytes != null) {
            lastBytes = bytes
            remainingBytes = bytes
        }
        if (progressed) watchForStall()
        if (update.drained) end(ScoutFinishOutcome.DRAINED, flushAcks)
    }

    /** The user chose Skip. */
    fun skip() {
        if (active && !ending) end(ScoutFinishOutcome.SKIPPED, skipBacklog)
    }

    /** Ends the drain without acknowledging the rest, which stays on the board. */
    fun cancel() {
        if (active && !ending) end(ScoutFinishOutcome.CANCELED, last = null)
    }

    private fun watchForStall() {
        stallJob?.cancel()
        stallJob = scope.launch {
            delay(stallMs)
            stallJob = null
            if (active && !ending) end(ScoutFinishOutcome.STALLED, last = null)
        }
    }

    private fun end(outcome: ScoutFinishOutcome, last: (suspend () -> Unit)?) {
        ending = true
        stallJob?.cancel()
        stallJob = null
        scope.launch {
            try {
                last?.invoke()
            } finally {
                Timber.i("The Scout's part of the survey finished: %s, %s bytes left on the board", outcome, remainingBytes)
                val survey = done
                done = null
                holdStopped = consumers.isNotEmpty()
                onEnded(outcome)
                survey?.complete(Unit)
            }
        }
    }

    companion object {
        /** A drain that makes no progress for this long ends (protocol.md section 8: about 15 s). */
        const val STALL_MS = 15_000L
    }
}

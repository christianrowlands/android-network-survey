package com.craxiom.networksurvey.services

import timber.log.Timber
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Parks the record processing thread while a survey's destinations start, so the first records
 * reach every destination that starts with the survey.
 *
 * Each destination registers its listeners in turn, and the first registration for a record type
 * starts its source. Phone state fires as soon as its listener is registered, and a Bluetooth scan
 * answers within a few milliseconds, so without the hold those first records went only to the
 * destinations registered by then (Log files, which starts first) and never to NS Analytics.
 *
 * Records are built (numbered, stamped with the Mission ID) and delivered on the record
 * processing thread, so while it is parked they wait in its queue unbuilt and then go out once,
 * in order, to every listener registered by then: no record is numbered differently, dropped or
 * delivered twice. [hold] first lets the work queued before it finish, so none of it runs between
 * two destinations' registrations.
 *
 * Both waits are bounded, so a start that takes too long, or a thread that is shut down, only
 * delays records and never blocks either thread for good.
 *
 * @param executor The single thread that builds and delivers records, in order.
 */
class RecordProcessingHold @JvmOverloads constructor(
    private val executor: Executor,
    private val maxHoldMs: Long = MAX_HOLD_MS,
    private val maxQueueWaitMs: Long = MAX_QUEUE_WAIT_MS,
) {
    /**
     * Parks the record processing thread once the work queued before this call is done. Call it
     * before starting the destinations, and close what it returns once they all started.
     *
     * @return Releases the thread; closing it again does nothing.
     */
    fun hold(): AutoCloseable {
        val parked = CountDownLatch(1)
        val released = CountDownLatch(1)
        try {
            executor.execute {
                parked.countDown()
                if (!released.await(maxHoldMs, TimeUnit.MILLISECONDS)) {
                    Timber.w("A survey start held record processing for %d ms; letting records through", maxHoldMs)
                }
            }
        } catch (e: RejectedExecutionException) {
            Timber.w(e, "Record processing has shut down, so a survey start can't hold it")
            return AutoCloseable {}
        }
        if (!parked.await(maxQueueWaitMs, TimeUnit.MILLISECONDS)) {
            Timber.w("Record processing was still busy after %d ms; starting the survey anyway", maxQueueWaitMs)
        }
        return AutoCloseable { released.countDown() }
    }

    private companion object {
        /** Far longer than a start takes (well under a second); only a stuck start reaches it. */
        const val MAX_HOLD_MS = 5_000L

        /** How long the work queued before the start may take to finish. */
        const val MAX_QUEUE_WAIT_MS = 1_000L
    }
}

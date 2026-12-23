package com.craxiom.networksurvey.car

/**
 * How long to wait after a failed tower request. No signal is over quickly and costs the shared
 * quota nothing, so it is tried again soon. A refusal from the server waits longer each time.
 */
class CarTowerRetry {
    enum class Failure { NO_CONNECTION, SERVER }

    private var last: Failure? = null
    private var waitMs = 0L

    /** @return the milliseconds to wait before the next request. */
    fun delayAfter(failure: Failure): Long {
        val (first, longest) = when (failure) {
            Failure.NO_CONNECTION -> NO_CONNECTION_FIRST_MS to NO_CONNECTION_LONGEST_MS
            Failure.SERVER -> SERVER_FIRST_MS to SERVER_LONGEST_MS
        }
        waitMs = if (failure == last) (waitMs * 2).coerceAtMost(longest) else first
        last = failure
        return waitMs
    }

    /** Starts over after a request that worked. */
    fun reset() {
        last = null
        waitMs = 0L
    }

    private companion object {
        const val NO_CONNECTION_FIRST_MS = 10_000L
        const val NO_CONNECTION_LONGEST_MS = 60_000L
        const val SERVER_FIRST_MS = 60_000L
        const val SERVER_LONGEST_MS = 15 * 60_000L
    }
}

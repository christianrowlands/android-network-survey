package com.craxiom.networksurvey.car

/**
 * Logs each kind of touch callback once per gesture, in the order the host sends them. Google does
 * not document whether a pinch also scrolls, and only a head unit can tell.
 */
class CarGestureLog(private val clock: () -> Long, private val log: (String) -> Unit) {
    private val seen = HashSet<String>()
    private var lastMs = 0L

    fun on(callback: String) {
        val now = clock()
        if (now - lastMs > SAME_GESTURE_MS) seen.clear()
        lastMs = now
        if (seen.add(callback)) log("gesture: $callback")
    }

    private companion object {
        const val SAME_GESTURE_MS = 500L
    }
}

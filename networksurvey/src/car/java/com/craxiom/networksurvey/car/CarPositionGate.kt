package com.craxiom.networksurvey.car

import android.location.Location
import com.craxiom.networksurvey.logging.db.DbUploadStore

/**
 * Tells a position the car can be drawn at from a rough guess. Before GPS has a fix, Android guesses
 * from the networks around the phone. On a real drive the first guess was rated 93 m and was 400 m
 * off, and later ones were off by more than a kilometer. So the first position has to be a good one.
 * After that a less exact one is fine, since the rating can stay above 60 m on the road for a minute.
 *
 * @param nowNanos the clock of [Location.getElapsedRealtimeNanos]
 */
class CarPositionGate(private val nowNanos: () -> Long) {
    private var lastGoodNanos: Long? = null

    /** False until the first good position, and again once there has not been one for a while. */
    val known: Boolean get() = lastGoodNanos?.let(::isRecent) == true

    /** @return true when the car really is at [fix], as far as the phone can tell. */
    fun accepts(fix: Location): Boolean {
        val limit = if (known) DbUploadStore.ACCURACY_THRESHOLD_METERS else FIRST_ACCURACY_METERS
        val good = fix.hasAccuracy() && fix.accuracy > 0f && fix.accuracy <= limit && isRecent(fix.elapsedRealtimeNanos)
        if (good) lastGoodNanos = fix.elapsedRealtimeNanos
        return good
    }

    private fun isRecent(fixNanos: Long) = nowNanos() - fixNanos <= LOST_AFTER_NANOS

    companion object {
        const val FIRST_ACCURACY_METERS = 50
        const val LOST_AFTER_NANOS = 15_000_000_000L
    }
}

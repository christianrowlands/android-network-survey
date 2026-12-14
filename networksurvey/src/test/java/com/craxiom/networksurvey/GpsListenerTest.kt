package com.craxiom.networksurvey

import android.location.Location
import android.os.SystemClock
import com.craxiom.networksurvey.privacy.PrivacyZoneTestGate
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * [GpsListener.getLatestLocation] stops returning a fix once it is older than
 * [GpsListener.LOCATION_AGE_THRESHOLD_MS]. Android 8 to 12 are checked on their own, since the
 * platform's age method needs API 33 and the rule once applied only there, so a record made after
 * a pause on those versions carried the position from before it.
 */
@RunWith(RobolectricTestRunner::class)
class GpsListenerTest {
    private val listener = GpsListener(PrivacyZoneTestGate().gate)

    @Test
    fun freshFixIsReturned() {
        val fix = fixNow()
        listener.onLocationChanged(fix)

        assertSame(fix, listener.getLatestLocation())
    }

    @Test
    fun staleFixIsDropped() {
        listener.onLocationChanged(fixNow())
        ShadowSystemClock.advanceBy(Duration.ofMillis(GpsListener.LOCATION_AGE_THRESHOLD_MS + 1_000))

        assertNull(listener.getLatestLocation())
    }

    /** API 30 has no [Location.getElapsedRealtimeAgeMillis]; the rule must hold there too. */
    @Test
    @Config(sdk = [30])
    fun staleFixIsDroppedBeforeApi33() {
        listener.onLocationChanged(fixNow())
        ShadowSystemClock.advanceBy(Duration.ofMillis(GpsListener.LOCATION_AGE_THRESHOLD_MS + 1_000))

        assertNull(listener.getLatestLocation())
    }

    @Test
    @Config(sdk = [30])
    fun fixUnderTheLimitIsKeptBeforeApi33() {
        val fix = fixNow()
        listener.onLocationChanged(fix)
        ShadowSystemClock.advanceBy(Duration.ofMillis(GpsListener.LOCATION_AGE_THRESHOLD_MS - 1_000))

        assertSame(fix, listener.getLatestLocation())
    }

    /** An accurate fix stamped with the current elapsed realtime, as the platform stamps it. */
    private fun fixNow() = Location("gps").apply {
        latitude = 39.0
        longitude = -104.0
        accuracy = 5f
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        time = System.currentTimeMillis()
    }
}

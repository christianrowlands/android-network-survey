package com.craxiom.networksurvey.car

import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLocationManager
import java.time.Duration

/** What the car map hears from Android's location service. */
@RunWith(RobolectricTestRunner::class)
class CarPositionSourceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val locationManager = shadowOf(context.getSystemService(LocationManager::class.java))
    private val source = CarPositionSource(context)
    private val heard = ArrayList<Boolean>()

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        source.onFix = { _, good -> heard += good }
        locationManager.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        locationManager.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
        source.start()
    }

    @Test
    fun `the map waits for a good position, and keeps it over a rough guess`() {
        send(latitude = 35.1, accuracy = 93f)
        assertNull(source.latest)
        assertFalse(source.known)

        send(latitude = 35.0, accuracy = 10f)
        send(latitude = 35.2, accuracy = 700f)
        assertEquals(35.0, source.latest!!.latitude, 0.0)
        assertTrue(source.known)
        assertEquals("the survey line hears of every fix", listOf(false, true, false), heard)
    }

    private fun send(latitude: Double, accuracy: Float) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        locationManager.simulateLocation(Location(locationManager.providerInUse()).apply {
            this.latitude = latitude
            longitude = -80.0
            this.accuracy = accuracy
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun ShadowLocationManager.providerInUse(): String =
        listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER).first { getLocationUpdateListeners(it).isNotEmpty() }
}

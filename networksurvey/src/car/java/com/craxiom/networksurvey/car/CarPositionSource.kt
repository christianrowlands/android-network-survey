package com.craxiom.networksurvey.car

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.craxiom.networksurvey.survey.engine.SurveyTrail

/**
 * The phone's position for the car map, independent of any survey. [CarPositionGate] keeps rough
 * guesses off the map.
 */
class CarPositionSource(private val context: Context) {
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private var listening = false
    private val gate = CarPositionGate(SystemClock::elapsedRealtimeNanos)

    // Android 10 and older call every method here, and crash on a lambda that only has the first
    private val listener = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            val place = if (CarTestDrive.enabled) (drive ?: CarTestDrive.from(context, fix).also { drive = it }).next() else fix
            val wasKnown = known
            val good = gate.accepts(place)
            if (good) latest = place
            if (good && !wasKnown) CarLog.event("position: found, accuracy=${place.accuracy.toInt()}m")
            onFix(place, good)
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit

        @Deprecated("Only Android 9 and older call this")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    /** The last good fix, or null before the first one. */
    var latest: Location? = null
        private set

    /** False while the phone is still finding out where it is, also when it lost its position on the way. */
    val known: Boolean get() = gate.known

    /** Called on the main thread with every fix as it comes in, and whether it is a good one. */
    var onFix: (Location, Boolean) -> Unit = { _, _ -> }

    private var drive: CarTestDrive? = null

    /** The made-up trail of a [CarTestDrive], or null when the positions are real. */
    val testTrail: List<SurveyTrail.Point>? get() = drive?.takeIf { CarTestDrive.enabled }?.trail

    /** False until the person allows precise location on the phone. */
    val allowed: Boolean
        get() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    /** False while location is turned off for the whole phone. */
    val turnedOn: Boolean get() = LocationManagerCompat.isLocationEnabled(locationManager)

    /** Starts updates once, or does nothing while location is not allowed. */
    @SuppressLint("MissingPermission") // checked by [allowed]
    fun start() {
        if (listening) return
        if (!allowed) {
            CarLog.event("position: location is not allowed")
            return
        }
        val provider = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            locationManager.hasProvider(LocationManager.FUSED_PROVIDER)
        ) LocationManager.FUSED_PROVIDER else LocationManager.GPS_PROVIDER
        try {
            locationManager.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
            listening = true
            CarLog.event("position: listening to $provider")
        } catch (e: Exception) {
            CarLog.failure("position: could not start $provider", e)
        }
    }

    fun stop() = locationManager.removeUpdates(listener)

    /** Seconds since the last good fix, or null before the first one. */
    fun ageSeconds(): Long? = latest?.let {
        (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / NANOS_PER_SECOND
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 1_000L
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}

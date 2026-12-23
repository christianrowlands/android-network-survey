package com.craxiom.networksurvey.car

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.craxiom.networksurvey.services.NetworkSurveyService
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger

/**
 * One logcat tag for everything the car screens do, so a test drive is read with
 * `adb logcat -s NsCar`. Release builds log nothing. Never pass it coordinates or identifiers.
 */
object CarLog {
    private const val TAG = "NsCar"

    private val sessions = AtomicInteger()
    private val surfaces = AtomicInteger()

    fun event(message: String) {
        Timber.tag(TAG).i(message)
    }

    fun failure(message: String, error: Throwable) {
        Timber.tag(TAG).e(error, message)
    }

    /** Counts car connections within this process. */
    fun nextSession(): Int = sessions.incrementAndGet()

    /** Counts car surfaces within this process. */
    fun nextSurface(): Int = surfaces.incrementAndGet()

    /** The phone conditions that decide whether Android lets a survey start from the car. */
    fun phoneState(context: Context): String {
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return "screenOn=${power.isInteractive} locked=${keyguard.isKeyguardLocked} " +
                "batteryUnrestricted=${power.isIgnoringBatteryOptimizations(context.packageName)} " +
                "fineLocation=${granted(context, Manifest.permission.ACCESS_FINE_LOCATION)} " +
                "backgroundLocation=${granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)}"
    }

    private const val FOREGROUND = "foreground"

    /** True when Android lets the survey service keep running after the car disconnects. */
    fun isSurveyForeground(context: Context): Boolean = surveyServiceState(context) == FOREGROUND

    /** "foreground", "background" or "not started", as Android itself reports the survey service. */
    @Suppress("DEPRECATION") // Still returns the caller's own services, which is all this needs
    fun surveyServiceState(context: Context): String {
        val service = context.getSystemService(ActivityManager::class.java)
            .getRunningServices(Int.MAX_VALUE)
            .firstOrNull { it.service.className == NetworkSurveyService::class.java.name }
        return when {
            service == null || !service.started -> "not started"
            service.foreground -> FOREGROUND
            else -> "background"
        }
    }

    private fun granted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

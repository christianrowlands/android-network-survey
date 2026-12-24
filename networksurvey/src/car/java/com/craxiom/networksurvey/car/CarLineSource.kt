package com.craxiom.networksurvey.car

import android.content.Context
import android.location.Location
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.privacy.PrivacyZoneGate
import com.craxiom.networksurvey.privacy.PrivacyZoneRules
import com.craxiom.networksurvey.services.PrivacyZoneHold
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import com.craxiom.networksurvey.ui.survey.SurveyServiceGateway
import com.craxiom.networksurvey.util.PreferenceUtils
import com.craxiom.networksurvey.util.SignalBuckets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the survey line on the map up to date for one car connection. The line itself is in
 * [CarDriveLine.shared], which outlives the connection. Use it on the main thread.
 *
 * @param gateway The survey service, or null while it is not connected.
 * @param show    Draws the stretches on the map.
 */
class CarLineSource(
    context: Context,
    private val position: CarPositionSource,
    private val gateway: () -> SurveyServiceGateway?,
    private val drive: CarDriveLine = CarDriveLine.shared,
    private val zones: PrivacyZoneGate = PrivacyZoneGate.getInstance(context.applicationContext),
    private val show: suspend (List<CarStretch>) -> Unit,
) {
    private val appContext = context.applicationContext
    private val preferences = PreferenceManager.getDefaultSharedPreferences(appContext)
    private val hold = PrivacyZoneHold(zones)
    private val refreshing = Mutex()
    private var shown: List<CarStretch> = emptyList()

    var state = CarLineState()
        private set(value) {
            if (field == value) return
            field = value
            onChanged()
        }

    /** Called when [state] changed. */
    var onChanged: () -> Unit = {}

    /** How many places the drawn line goes through. */
    val size: Int get() = shown.sumOf { it.vertices.size }

    init {
        drive.onConnected(System.currentTimeMillis())
        position.onFix = ::onFix
    }

    private fun onFix(location: Location, accurate: Boolean) {
        val fix = CarFix.of(location, accurate)
        if (position.testTrail != null) {
            drive.onFix(fix, CarTestDrive.SURVEY, CarTestDrive.SEGMENT, held = false)
            return
        }
        val survey = gateway()
        val accuracyMeters = location.accuracy.takeIf { location.hasAccuracy() }
        val held = hold.holdsPlace(location.latitude, location.longitude, accuracyMeters, late = false)
        drive.onFix(fix, survey?.state?.value, survey?.finds()?.trail?.segment ?: 0, held)
    }

    /** Colors the line by [kind] from now on, also on later drives. */
    fun choose(kind: SurveyedPointKind) {
        preferences.edit { putString(PREFERENCE_COLOR_BY, kind.name) }
        if (kind in state.kinds) state = state.copy(colorBy = kind)
        MainScope().launch {
            try {
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The next regular refresh tries again, and a crash here would end a running survey
                CarLog.failure("line: could not change the color", e)
            }
        }
    }

    /** Works out the line again and sends it to the map when it changed. */
    suspend fun refresh() = refreshing.withLock {
        val test = position.testTrail
        val survey = gateway()
        val trail = survey?.finds()?.trail
        // Without the survey service the line cannot change, and its colors are not known
        if (test == null && trail == null) return@withLock
        val running = if (test != null) CarTestDrive.SURVEY else survey?.state?.value
        val trails = trail?.let(drive::trailsWith).orEmpty()
        val seen = drive.snapshot()
        val saved = savedChoice()

        val result = withContext(Dispatchers.Default) {
            val points = test ?: trails.flatMap { it.points() }
            val zonesNow = zones.activeZones()
            val driven = CarDrive.of(seen, points) { latitude, longitude ->
                PrivacyZoneRules.zoneContaining(zonesNow, latitude, longitude, null) != null
            }
            val readings = driven?.let { points.filter { point -> point.lastHeardMs >= it.startMs } }.orEmpty()
            val kinds = CarLineState.kindsOf(
                running?.takeIf { it.isRecording }?.recordTypes.orEmpty(),
                readings.mapNotNull { SurveyedPointKind.fromMask(it.kind) }.toSet()
            )
            val colorBy = CarLineState.colorBy(saved, kinds)
            val stretches = CarTrail.stretches(driven?.lines.orEmpty(), colorBy?.let { kind ->
                CarReadings(readings.filter { it.kind == kind.mask }, scanIntervalMs(kind))
            })
            Result(driven, stretches, stretches != shown, CarLineState(kinds, colorBy, stretches.any { it.bucket == SignalBuckets.UNKNOWN }))
        }
        if (savedChoice() != saved) return@withLock // [choose] already asked for another refresh
        drive.forgetBefore(result.drive?.startMs ?: seen.connectedMs)
        if (result.changed) {
            shown = result.stretches
            show(shown)
        }
        state = result.state
    }

    private fun savedChoice(): SurveyedPointKind? =
        SurveyedPointKind.entries.firstOrNull { it.name == preferences.getString(PREFERENCE_COLOR_BY, null) }

    private class Result(val drive: CarDrive?, val stretches: List<CarStretch>, val changed: Boolean, val state: CarLineState)

    private fun scanIntervalMs(kind: SurveyedPointKind): Int = when (kind) {
        SurveyedPointKind.CELLULAR -> scanIntervalMs(
            NetworkSurveyConstants.PROPERTY_CELLULAR_SCAN_INTERVAL_SECONDS, NetworkSurveyConstants.DEFAULT_CELLULAR_SCAN_INTERVAL_SECONDS
        )

        SurveyedPointKind.WIFI -> scanIntervalMs(
            NetworkSurveyConstants.PROPERTY_WIFI_SCAN_INTERVAL_SECONDS, NetworkSurveyConstants.DEFAULT_WIFI_SCAN_INTERVAL_SECONDS
        ).coerceAtLeast(WIFI_THROTTLED_MS)

        SurveyedPointKind.BLUETOOTH -> scanIntervalMs(
            NetworkSurveyConstants.PROPERTY_BLUETOOTH_SCAN_INTERVAL_SECONDS, NetworkSurveyConstants.DEFAULT_BLUETOOTH_SCAN_INTERVAL_SECONDS
        )
    }

    private fun scanIntervalMs(preference: String, defaultSeconds: Int): Int =
        PreferenceUtils.getScanRatePreferenceMs(preference, defaultSeconds, appContext)

    companion object {
        /** The name of the [SurveyedPointKind] the driver chose. */
        const val PREFERENCE_COLOR_BY = "car_line_color_by"

        /** Android allows an app four Wi-Fi scans every two minutes, however short the interval it asks for. */
        private const val WIFI_THROTTLED_MS = 30_000
    }
}

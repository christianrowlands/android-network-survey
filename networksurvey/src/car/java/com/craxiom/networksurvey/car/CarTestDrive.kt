package com.craxiom.networksurvey.car

import android.content.Context
import android.location.Location
import android.os.SystemClock
import android.util.Log
import com.craxiom.networksurvey.BuildConfig
import com.craxiom.networksurvey.survey.engine.DestinationRuntime
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import com.craxiom.networksurvey.util.SignalBuckets
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Moves the car map along the places in [route], one a second, or along a made-up curve from [start]
 * without a route, to check how the map turns and follows without driving. Only the car map sees
 * it: a survey always records the real position. Debug builds only, turned on with
 * `adb shell setprop log.tag.NsCarDrive DEBUG`.
 */
class CarTestDrive(private val start: Location, private val route: List<Pair<Double, Double>> = emptyList()) {
    private var latitude = start.latitude
    private var longitude = start.longitude
    private var heading = 40.0

    /** The trail of the made-up drive, through every signal color and a part without a signal. */
    @Volatile
    var trail: List<SurveyTrail.Point> = emptyList()
        private set

    private var step = 0
    private var seconds = 0

    fun next(): Location {
        if (route.isEmpty()) curve() else followRoute()
        val now = System.currentTimeMillis()
        trail = trail + SurveyedPointKind.entries.mapIndexed { index, kind ->
            // Each kind starts at another color, so choosing one shows
            val bucket = SignalBuckets.STRONG - (seconds / SECONDS_PER_COLOR + index) % (SignalBuckets.STRONG + 1)
            SurveyTrail.Point(latitude, longitude, bucket, now, kind.mask, SEGMENT)
        }
        seconds++
        return Location(start).apply {
            latitude = this@CarTestDrive.latitude
            longitude = this@CarTestDrive.longitude
            bearing = heading.toFloat()
            speed = SPEED.toFloat()
            accuracy = ACCURACY_METERS
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
    }

    private fun curve() {
        heading = (heading + TURN_DEGREES) % 360
        val radians = Math.toRadians(heading)
        latitude += SPEED * cos(radians) / METERS_PER_DEGREE
        longitude += SPEED * sin(radians) / (METERS_PER_DEGREE * cos(Math.toRadians(latitude)))
    }

    /** Takes the next place on the route, facing the one after it, and stays at the last one. */
    private fun followRoute() {
        val (fromLatitude, fromLongitude) = route[step.coerceAtMost(route.lastIndex)]
        latitude = fromLatitude
        longitude = fromLongitude
        val (toLatitude, toLongitude) = route[(step + LOOK_AHEAD).coerceAtMost(route.lastIndex)]
        if (toLatitude != latitude || toLongitude != longitude) {
            val east = (toLongitude - longitude) * cos(Math.toRadians(latitude))
            heading = (Math.toDegrees(atan2(east, toLatitude - latitude)) + 360) % 360
        }
        step++
    }

    companion object {
        /** A route to follow: one "latitude,longitude" a line, in the app's external files folder. */
        private const val ROUTE_FILE = "car-test-drive.csv"
        private const val LOOK_AHEAD = 2
        private const val SWITCH_TAG = "NsCarDrive"
        private const val SPEED = 15.0
        private const val SECONDS_PER_COLOR = 15
        private const val ACCURACY_METERS = 5f
        private const val TURN_DEGREES = 2.0
        private const val METERS_PER_DEGREE = 111_320.0

        /** The trail segment of the made-up drive. Real ones start at 1. */
        const val SEGMENT = 0

        /** The survey the made-up drive pretends to run. */
        val SURVEY = SurveyRuntimeState(
            destinations = mapOf(
                Destination.LOG_FILES to DestinationRuntime(setOf(RecordType.CELLULAR, RecordType.WIFI, RecordType.BLUETOOTH))
            )
        )

        fun from(context: Context, start: Location) = CarTestDrive(start, readRoute(context))

        private fun readRoute(context: Context): List<Pair<Double, Double>> {
            val file = File(context.getExternalFilesDir(null), ROUTE_FILE).takeIf(File::canRead) ?: return emptyList()
            return file.readLines().mapNotNull { line ->
                val values = line.split(',').mapNotNull(String::toDoubleOrNull)
                if (values.size == 2) values[0] to values[1] else null
            }
        }

        val enabled: Boolean get() = BuildConfig.DEBUG && Log.isLoggable(SWITCH_TAG, Log.DEBUG)
    }
}

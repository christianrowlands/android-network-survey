package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.survey.engine.DestinationRuntime
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.util.SignalBuckets
import kotlin.math.cos
import kotlin.math.hypot

/** A flat test map in meters, a car driving on it one fix a second, and the survey it runs. */
class CarTestRoad(val line: CarDriveLine = CarDriveLine()) {
    var seconds = 0L
    val nowMs: Long get() = START_MS + seconds * 1_000
    var survey: SurveyRuntimeState? = surveying()
    var trailSegment = 1
    val readings = ArrayList<SurveyTrail.Point>()

    /** What a reading taken every [readingEverySeconds] says, or null for none. */
    var bucket: Int? = SignalBuckets.GOOD
    var readingEverySeconds = 5
    private var x = 0.0
    private var y = 0.0

    fun placeAt(x: Double, y: Double) {
        this.x = x
        this.y = y
    }

    /** Drives straight to a place, with [error] added to each reported position. */
    fun driveTo(toX: Double, toY: Double, speed: Double = 13.0, error: () -> Double = { 0.0 }) {
        val steps = maxOf(1, (hypot(toX - x, toY - y) / speed).toInt())
        val fromX = x
        val fromY = y
        for (step in 1..steps) {
            x = fromX + (toX - fromX) * step / steps
            y = fromY + (toY - fromY) * step / steps
            fix(speed.toFloat(), x + error(), y + error())
        }
    }

    fun stand(forSeconds: Int, error: () -> Double = { 0.0 }) = repeat(forSeconds) { fix(0.2f, x + error(), y + error()) }

    fun fix(speed: Float, atX: Double = x, atY: Double = y, accurate: Boolean = true, held: Boolean = false) {
        seconds++
        line.onFix(CarFix(vertex(atX, atY, nowMs), accurate, speed), survey, trailSegment, held)
        val recording = survey?.isRecording == true && survey?.paused == false && !held
        if (recording && seconds % readingEverySeconds == 0L) bucket?.let { readings += reading(atX, atY, nowMs, it, segment = trailSegment) }
    }

    fun start() {
        trailSegment++
        survey = surveying(nowMs)
    }

    fun stop() {
        survey = SurveyRuntimeState()
    }

    fun drive(inZone: (Double, Double) -> Boolean = { _, _ -> false }): CarDrive? = CarDrive.of(line.snapshot(), readings, inZone)

    fun lines(): List<List<CarVertex>> = drive()?.lines.orEmpty()

    fun stretches(intervalMs: Int = readingEverySeconds * 1_000): List<CarStretch> =
        CarTrail.stretches(lines(), CarReadings(readings, intervalMs))

    companion object {
        const val START_MS = 1_700_000_000_000L
        private const val LATITUDE = 35.0
        private const val LONGITUDE = -80.0

        /** The degrees that [com.craxiom.networksurvey.privacy.PrivacyZoneRules.distanceMeters] counts as a meter. */
        private const val METERS_PER_DEGREE = 111_195.08
        private val metersPerLongitude = METERS_PER_DEGREE * cos(Math.toRadians(LATITUDE))

        fun vertex(x: Double, y: Double, timeMs: Long = START_MS) =
            CarVertex(LATITUDE + y / METERS_PER_DEGREE, LONGITUDE + x / metersPerLongitude, timeMs)

        fun reading(
            x: Double, y: Double, timeMs: Long, bucket: Int = SignalBuckets.GOOD,
            kind: Int = SurveyedPointEntity.OBSERVED_CELLULAR, segment: Int = 1,
        ) = vertex(x, y, timeMs).let { SurveyTrail.Point(it.latitude, it.longitude, bucket, timeMs, kind, segment) }

        fun surveying(sessionStartMs: Long = START_MS, types: Set<RecordType> = setOf(RecordType.CELLULAR)) = SurveyRuntimeState(
            destinations = mapOf(Destination.LOG_FILES to DestinationRuntime(types)), sessionStartTimeMs = sessionStartMs
        )

        val CarVertex.x: Double get() = (longitude - LONGITUDE) * metersPerLongitude
        val CarVertex.y: Double get() = (latitude - LATITUDE) * METERS_PER_DEGREE

        fun metersOf(vertices: List<CarVertex>): Double = vertices.zipWithNext { a, b -> a.metersTo(b) }.sum()

        fun List<CarStretch>.meters(): Double = sumOf { metersOf(it.vertices) }
    }
}

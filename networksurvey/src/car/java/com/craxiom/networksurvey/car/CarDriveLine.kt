package com.craxiom.networksurvey.car

import android.location.Location
import android.os.SystemClock
import com.craxiom.networksurvey.logging.db.DbUploadStore
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.privacy.PrivacyZoneRules
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import kotlin.math.abs

/** A place on the survey line and when the car was there, in epoch milliseconds. */
data class CarVertex(val latitude: Double, val longitude: Double, val timeMs: Long) {
    fun metersTo(other: CarVertex): Double =
        PrivacyZoneRules.distanceMeters(latitude, longitude, other.latitude, other.longitude)
}

/** One position of the car. An accuracy or a speed the phone does not know is null. */
data class CarFix(val place: CarVertex, val accuracyMeters: Float?, val speedMps: Float?) {
    val accurate: Boolean
        get() = accuracyMeters != null && accuracyMeters > 0f && accuracyMeters <= DbUploadStore.ACCURACY_THRESHOLD_METERS

    companion object {
        fun of(location: Location): CarFix {
            val ageMs = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / NANOS_PER_MS
            return CarFix(
                CarVertex(location.latitude, location.longitude, System.currentTimeMillis() - ageMs),
                location.accuracy.takeIf { location.hasAccuracy() }, location.speed.takeIf { location.hasSpeed() }
            )
        }

        private const val NANOS_PER_MS = 1_000_000L
    }
}

/**
 * Remembers where the car was while the survey recorded, from the car's own position, which comes
 * every second and so follows the road. [shared] lives as long as the process: a wireless connection
 * that drops for a moment does not lose the line. Use it on the main thread only.
 */
class CarDriveLine {
    /**
     * A stretch surveyed without a break. It has no [vertices] while the car stands still.
     *
     * @property trailSegment The [SurveyTrail.segment] it belongs to.
     */
    data class Span(val trailSegment: Int, val startMs: Long, val endMs: Long, val vertices: List<CarVertex>)

    /**
     * @property watched     When the car had both a position and the state of the survey. Outside
     *                       these times only the survey's own trail knows where it has been.
     * @property connectedMs When the car last connected.
     */
    data class Snapshot(val spans: List<Span>, val watched: List<LongRange>, val connectedMs: Long)

    private class OpenSpan(val sessionStartMs: Long?, val trailSegment: Int, val startMs: Long) {
        var endMs = startMs
        var lastFix: CarVertex? = null
        val vertices = ArrayList<CarVertex>()
    }

    private val spans = ArrayList<OpenSpan>()
    private var open: OpenSpan? = null
    private val watched = ArrayList<LongRange>()
    private var connectedMs = 0L
    private var seenClearGeneration = SurveyedPointStore.clearGeneration

    /** The trails that have this drive's readings: more than one when the survey service restarted. */
    private val trails = ArrayList<SurveyTrail>()

    fun onConnected(nowMs: Long) {
        connectedMs = nowMs
    }

    /**
     * @param survey       The state of the survey, or null while it is not known.
     * @param trailSegment The survey's [SurveyTrail.segment] now.
     * @param held         True when a privacy zone holds this place back. The survey itself can
     *                     notice a zone several seconds late.
     */
    fun onFix(fix: CarFix, survey: SurveyRuntimeState?, trailSegment: Int, held: Boolean) {
        dropIfCleared()
        if (held) open = null
        // The next known state tells whether the survey went on: its session and segment are then the same
        if (survey == null) return
        val lost = fix.accurate && open?.let { isLost(it, fix.place) } == true
        watch(fix.place.timeMs, lost)
        if (!survey.isRecording || survey.paused || held) {
            open = null
            return
        }
        val span = open?.takeIf {
            !lost && it.sessionStartMs == survey.sessionStartTimeMs && it.trailSegment == trailSegment
        } ?: OpenSpan(survey.sessionStartTimeMs, trailSegment, fix.place.timeMs).also {
            open = it
            spans += it
        }
        span.endMs = fix.place.timeMs
        if (!fix.accurate) return
        span.lastFix = fix.place
        val moving = fix.speedMps == null || fix.speedMps >= MOVING_METERS_PER_SECOND
        if (moving && span.vertices.lastOrNull().let { it == null || it.metersTo(fix.place) >= VERTEX_METERS }) {
            span.vertices += fix.place
        }
    }

    fun snapshot(): Snapshot {
        dropIfCleared()
        return Snapshot(
            spans.map { Span(it.trailSegment, it.startMs, it.endMs, it.vertices.toList()) }, watched.toList(), connectedMs
        )
    }

    /** @return Every trail with readings of this drive, with [current] added. */
    fun trailsWith(current: SurveyTrail): List<SurveyTrail> {
        if (trails.lastOrNull() !== current) trails += current
        return trails.toList()
    }

    /** Drops what is older than the drive that started at [timeMs]. */
    fun forgetBefore(timeMs: Long) {
        spans.removeAll { it.endMs < timeMs && it !== open }
        val current = trails.lastOrNull()
        trails.removeAll { trail -> trail !== current && trail.points().none { it.lastHeardMs >= timeMs } }
    }

    /** True when [place] is too far from the last good fix, in time or in place, to know the way between. */
    private fun isLost(span: OpenSpan, place: CarVertex): Boolean {
        val last = span.lastFix ?: return false
        return abs(place.timeMs - last.timeMs) > LOST_MS || last.metersTo(place) > LOST_METERS
    }

    /** @param lost True when the way to this fix is not known, so the survey's trail may fill it in. */
    private fun watch(timeMs: Long, lost: Boolean) {
        val last = watched.lastOrNull()
        if (last == null || lost || timeMs - last.last > LOST_MS) watched += timeMs..timeMs
        else watched[watched.lastIndex] = last.first..maxOf(last.last, timeMs)
    }

    /** Clearing the survey points in Settings clears the line too. */
    private fun dropIfCleared() {
        val generation = SurveyedPointStore.clearGeneration
        if (seenClearGeneration == generation) return
        seenClearGeneration = generation
        spans.clear()
        open = null
    }

    companion object {
        val shared = CarDriveLine()

        const val VERTEX_METERS = 12.0

        /** Longer or farther than this between two fixes, and the way between them is a guess. */
        const val LOST_MS = 60_000L
        const val LOST_METERS = 500.0

        /** Below this a position only wanders around the place where the car stands. */
        private const val MOVING_METERS_PER_SECOND = 1f
    }
}

package com.craxiom.networksurvey.car

import androidx.core.graphics.ColorUtils
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.util.SignalBuckets
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.utils.PolylineUtils

/** A part of the survey line with one color. [bucket] is one that [CarLineStyle] knows. */
data class CarStretch(val bucket: Int, val vertices: List<CarVertex>)

/**
 * Turns the roads of a drive into a line a driver can read at a glance: each road is drawn once, in
 * the color of the nearest reading, and a part without a reading says so.
 */
object CarTrail {
    /** The color of a stretch, and a lighter one for the bright center of the line at night. */
    const val PROP_COLOR = "color"
    const val PROP_CORE = "core"

    /** The width in dp at street level. */
    const val PROP_WIDTH = "width"

    /** True for a stretch without a reading, which is drawn dashed. */
    const val PROP_UNREAD = "unread"

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val CORE_WHITENESS = 0.6f

    /** In degrees, about a meter: a straight road needs two places, so a day of driving stays quick to draw. */
    private const val STRAIGHT_DEGREES = 1e-5

    /**
     * @param readings The readings to color by, of one kind, or null to color by nothing.
     * @return The stretches to draw, oldest first so that newer ones are on top.
     */
    fun stretches(lines: List<List<CarVertex>>, readings: CarReadings?): List<CarStretch> {
        val buckets = lines.map { line ->
            IntArray(line.size) { if (readings == null) CarLineStyle.SURVEYED else readings.bucketAt(line[it]) }
        }
        val drawn = CarRoadOverlap(lines, buckets).drawn()
        return lines.indices.flatMap { cut(lines[it], buckets[it], drawn[it]) }
    }

    /** Cuts [line] where it is not drawn and where the color changes, without a gap between colors. */
    private fun cut(line: List<CarVertex>, buckets: IntArray, drawn: BooleanArray): List<CarStretch> {
        val stretches = ArrayList<CarStretch>()
        var vertices = ArrayList<CarVertex>()
        var bucket = 0
        fun finish() {
            if (vertices.size > 1) stretches += CarStretch(bucket, vertices)
            vertices = ArrayList()
        }
        for (i in 1 until line.size) {
            // One vertex past each end, so the line meets the newer pass that covers the rest
            if (!drawn[i - 1] && !drawn[i]) {
                finish()
                continue
            }
            val next = buckets[if (drawn[i]) i else i - 1]
            if (next != bucket) finish()
            if (vertices.isEmpty()) vertices += line[i - 1]
            vertices += line[i]
            bucket = next
        }
        finish()
        return stretches
    }

    fun features(stretches: List<CarStretch>): List<Feature> = stretches.map { stretch ->
        val color = CarLineStyle.color(stretch.bucket)
        val places = PolylineUtils.simplify(stretch.vertices.map { Point.fromLngLat(it.longitude, it.latitude) }, STRAIGHT_DEGREES, true)
        Feature.fromGeometry(LineString.fromLngLats(places)).apply {
            addStringProperty(PROP_COLOR, hex(color))
            addStringProperty(PROP_CORE, hex(ColorUtils.blendARGB(color, WHITE, CORE_WHITENESS)))
            addNumberProperty(PROP_WIDTH, CarLineStyle.widthDp(stretch.bucket))
            addBooleanProperty(PROP_UNREAD, stretch.bucket == SignalBuckets.UNKNOWN)
        }
    }

    /** "#RRGGBB", the form the map reads a color in. */
    fun hex(color: Int): String = "#%06X".format(color and 0xFFFFFF)
}

/**
 * Finds the reading that tells the signal at a place on the line.
 *
 * @param points     The trail's points of one kind.
 * @param intervalMs How often the survey scans for this kind.
 */
class CarReadings(points: List<SurveyTrail.Point>, intervalMs: Int) {
    private val points = points.sortedBy { it.timeMs }
    private val windowMs = (intervalMs * SCANS).toLong()

    /** @return The bucket of the reading nearest to [vertex], or UNKNOWN when none is near enough. */
    fun bucketAt(vertex: CarVertex): Int {
        val after = points.binarySearchBy(vertex.timeMs) { it.timeMs }.let { if (it < 0) -it - 1 else it }
        var best = SignalBuckets.UNKNOWN
        var bestDistance = Double.MAX_VALUE
        fun compare(point: SurveyTrail.Point) {
            val meters = vertex.metersTo(CarVertex(point.latitude, point.longitude, point.timeMs))
            val distance = msBetween(point, vertex).toDouble() / windowMs + meters / READING_METERS
            if (meters > READING_METERS || distance >= bestDistance) return
            best = point.signalBucket
            bestDistance = distance
        }
        for (i in after - 1 downTo 0) if (msBetween(points[i], vertex) <= windowMs) compare(points[i]) else break
        for (i in after until points.size) if (msBetween(points[i], vertex) <= windowMs) compare(points[i]) else break
        return best
    }

    /** Zero while the phone was still near the point and kept hearing signals there. */
    private fun msBetween(point: SurveyTrail.Point, vertex: CarVertex): Long =
        maxOf(point.timeMs - vertex.timeMs, vertex.timeMs - point.lastHeardMs, 0)

    private companion object {
        /** One missed scan is normal. After that, the place has no reading. */
        const val SCANS = 1.5

        /** Half of what a car covers on a highway between two Bluetooth scans. */
        const val READING_METERS = 500.0
    }
}

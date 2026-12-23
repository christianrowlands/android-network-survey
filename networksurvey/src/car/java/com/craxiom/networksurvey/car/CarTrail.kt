package com.craxiom.networksurvey.car

import androidx.core.graphics.ColorUtils
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.ui.cellular.towermap.SurveyedPointPalette
import com.craxiom.networksurvey.util.SignalBuckets
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Geometry
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Turns survey points into a clean line a driver can read at a glance: points at one spot become
 * one, a road driven twice is drawn once, and each stretch has the color of the typical cellular
 * signal around it instead of every single reading. A spot with no neighbor stays a dot.
 */
object CarTrail {
    /** The color of a stretch, and a lighter one for the bright center of the line. */
    const val PROP_COLOR = "color"
    const val PROP_CORE = "core"

    private const val SPOT_METERS = 18.0
    private const val COLOR_METERS = 110.0

    /** Points farther apart than this, in place or time, are separate drives and not joined. */
    private const val JOIN_METERS = 500.0
    private const val JOIN_MS = 60_000L
    private const val METERS_PER_DEGREE = 111_320.0

    /** Sky, for a survey without cellular: not one of the signal colors. */
    private const val NO_SIGNAL_COLOR = 0xFF38BDF8.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val CORE_WHITENESS = 0.6f

    private data class Cell(val row: Int, val column: Int)

    /** One spot on the trail: the middle of every point that fell in it. */
    private class Spot(val latitude: Double, val longitude: Double, val bucket: Int) {
        var joined = false
        val point: Point get() = Point.fromLngLat(longitude, latitude)
    }

    fun features(points: List<SurveyTrail.Point>): List<Feature> {
        if (points.isEmpty()) return emptyList()
        val longitudeScale = cos(Math.toRadians(points.first().latitude))
        fun cell(point: SurveyTrail.Point, meters: Double) = Cell(
            floor(point.latitude * METERS_PER_DEGREE / meters).toInt(),
            floor(point.longitude * METERS_PER_DEGREE * longitudeScale / meters).toInt()
        )

        val buckets = points.filter { it.signalBucket != SignalBuckets.UNKNOWN }
            .groupBy { cell(it, COLOR_METERS) }
            .mapValues { (_, nearby) -> nearby.map { it.signalBucket }.average().roundToInt() }
        val spots = points.groupBy { cell(it, SPOT_METERS) }.mapValues { (_, here) ->
            Spot(
                here.map { it.latitude }.average(), here.map { it.longitude }.average(),
                buckets[cell(here.first(), COLOR_METERS)] ?: SignalBuckets.UNKNOWN
            )
        }

        val features = ArrayList<Feature>()
        val drawn = HashSet<Set<Spot>>()
        val line = ArrayList<Point>()
        var lineBucket = SignalBuckets.UNKNOWN
        fun finishLine() {
            if (line.size > 1) features += feature(LineString.fromLngLats(line.toList()), lineBucket)
            line.clear()
        }
        points.sortedBy { it.timeMs }.zipWithNext { a, b ->
            val from = spots.getValue(cell(a, SPOT_METERS))
            val to = spots.getValue(cell(b, SPOT_METERS))
            if (from === to) return@zipWithNext
            val meters = hypot(to.latitude - from.latitude, (to.longitude - from.longitude) * longitudeScale) * METERS_PER_DEGREE
            if (meters > JOIN_METERS || b.timeMs - a.timeMs > JOIN_MS || !drawn.add(setOf(from, to))) {
                finishLine()
                return@zipWithNext
            }
            if (line.isEmpty() || line.last() != from.point || lineBucket != to.bucket) {
                finishLine()
                line += from.point
                lineBucket = to.bucket
            }
            line += to.point
            from.joined = true
            to.joined = true
        }
        finishLine()
        spots.values.filterNot { it.joined }.mapTo(features) { feature(it.point, it.bucket) }
        return features
    }

    private fun feature(shape: Geometry, bucket: Int): Feature {
        val color = if (bucket == SignalBuckets.UNKNOWN) NO_SIGNAL_COLOR else SurveyedPointPalette.bucket(bucket)
        return Feature.fromGeometry(shape).apply {
            addStringProperty(PROP_COLOR, hex(color))
            addStringProperty(PROP_CORE, hex(ColorUtils.blendARGB(color, WHITE, CORE_WHITENESS)))
        }
    }

    /** "#RRGGBB", the form the map reads a color in. */
    fun hex(color: Int): String = "#%06X".format(color and 0xFFFFFF)
}

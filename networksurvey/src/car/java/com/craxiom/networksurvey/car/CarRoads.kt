package com.craxiom.networksurvey.car

import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.Point
import kotlin.math.cos
import kotlin.math.hypot

/** A place to navigate to. */
data class RoadPoint(val latitude: Double, val longitude: Double)

/**
 * Finds a road near a tower. A tower's position is an estimate that can land on someone's house,
 * so Navigate goes to the closest through road instead, and to a local street only when there is
 * no through road around. Works from the roads already on the map, so nothing is sent anywhere.
 */
object CarRoads {
    private const val CLASS = "class"

    /** OpenMapTiles road classes a driver can stop along; motorways are left out on purpose. */
    private val THROUGH_ROADS = setOf("trunk", "primary", "secondary", "tertiary")
    private val LOCAL_STREETS = setOf("minor")
    private const val THROUGH_ROAD_METERS = 1_500.0
    private const val LOCAL_STREET_METERS = 1_500.0
    private const val METERS_PER_DEGREE = 111_320.0

    /** @return the point to navigate to, or null when [roads] has nothing close enough. */
    fun nearest(latitude: Double, longitude: Double, roads: List<Feature>): RoadPoint? =
        nearestOf(THROUGH_ROADS, THROUGH_ROAD_METERS, latitude, longitude, roads)
            ?: nearestOf(LOCAL_STREETS, LOCAL_STREET_METERS, latitude, longitude, roads)

    private fun nearestOf(
        classes: Set<String>, withinMeters: Double, latitude: Double, longitude: Double, roads: List<Feature>
    ): RoadPoint? {
        val metersPerLongitude = METERS_PER_DEGREE * cos(Math.toRadians(latitude))
        var best: RoadPoint? = null
        var bestMeters = withinMeters
        roads.filter { it.hasProperty(CLASS) && it.getStringProperty(CLASS) in classes }.flatMap(::lines).forEach { line ->
            line.zipWithNext { a, b ->
                // Meters east and north of the tower, flat over this short a distance
                val ax = (a.longitude() - longitude) * metersPerLongitude
                val ay = (a.latitude() - latitude) * METERS_PER_DEGREE
                val dx = (b.longitude() - a.longitude()) * metersPerLongitude
                val dy = (b.latitude() - a.latitude()) * METERS_PER_DEGREE
                val length = dx * dx + dy * dy
                val along = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
                val x = ax + along * dx
                val y = ay + along * dy
                val meters = hypot(x, y)
                if (meters < bestMeters) {
                    bestMeters = meters
                    best = RoadPoint(latitude + y / METERS_PER_DEGREE, longitude + x / metersPerLongitude)
                }
            }
        }
        return best
    }

    private fun lines(road: Feature): List<List<Point>> = when (val shape = road.geometry()) {
        is LineString -> listOf(shape.coordinates())
        is MultiLineString -> shape.coordinates()
        else -> emptyList()
    }
}

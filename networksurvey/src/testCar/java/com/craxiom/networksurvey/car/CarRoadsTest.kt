package com.craxiom.networksurvey.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.robolectric.RobolectricTestRunner

/** Navigate goes to a road a driver can use, not to the house a tower estimate lands on. */
@RunWith(RobolectricTestRunner::class)
class CarRoadsTest {

    @Test
    fun `a through road wins over a closer local street`() {
        val target = CarRoads.nearest(LAT, LON, listOf(road("minor", LAT + 0.0005), road("secondary", LAT + 0.005)))

        assertEquals(LAT + 0.005, target!!.latitude, 1e-9)
        assertEquals(LON, target.longitude, 1e-9)
    }

    @Test
    fun `a local street is used when no through road is near`() {
        val target = CarRoads.nearest(LAT, LON, listOf(road("minor", LAT + 0.0005), road("primary", LAT + 0.05)))

        assertEquals(LAT + 0.0005, target!!.latitude, 1e-9)
    }

    @Test
    fun `motorways and driveways are never a destination`() {
        assertNull(CarRoads.nearest(LAT, LON, listOf(road("motorway", LAT), road("service", LAT))))
    }

    @Test
    fun `the end of a road is the closest point past it`() {
        val line = LineString.fromLngLats(listOf(Point.fromLngLat(LON + 0.001, LAT), Point.fromLngLat(LON + 0.002, LAT)))
        val target = CarRoads.nearest(LAT, LON, listOf(Feature.fromGeometry(line).apply { addStringProperty("class", "tertiary") }))

        assertEquals(LON + 0.001, target!!.longitude, 1e-9)
    }

    private fun road(type: String, latitude: Double) = Feature.fromGeometry(
        LineString.fromLngLats(listOf(Point.fromLngLat(LON - 0.01, latitude), Point.fromLngLat(LON + 0.01, latitude)))
    ).apply { addStringProperty("class", type) }

    private companion object {
        const val LAT = 35.0
        const val LON = -80.0
    }
}

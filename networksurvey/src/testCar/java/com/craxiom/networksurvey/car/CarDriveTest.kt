package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.car.CarTestRoad.Companion.reading
import com.craxiom.networksurvey.car.CarTestRoad.Companion.x
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only this drive is drawn, with what the survey did before the car connected. */
class CarDriveTest {
    private val road = CarTestRoad()

    @Test
    fun `a survey that runs for days shows only the part after its last 10 minute gap`() {
        val connected = CarTestRoad.START_MS
        recorded(fromX = -90_000.0, endMs = connected - 26 * HOUR_MS)
        recorded(fromX = -9_000.0, endMs = connected - 12 * MINUTE_MS)
        recorded(fromX = -900.0, endMs = connected - 1_000)
        road.driveTo(500.0, 0.0)

        val line = road.lines().single()
        assertEquals(-900.0, line.first().x, 1.0)
        assertEquals(500.0, line.last().x, 14.0)
    }

    @Test
    fun `a phone that wandered around one place all night was parked`() {
        val connected = CarTestRoad.START_MS
        for (minute in 480 downTo 5) road.readings += reading(-950.0 + minute % 3 * 15, minute % 2 * 12.0, connected - minute * MINUTE_MS)
        recorded(fromX = -900.0, endMs = connected - 1_000)
        road.driveTo(500.0, 0.0)

        // The first point of the drive is still around the parking place
        assertEquals(1_350.0, CarTestRoad.metersOf(road.lines().single()), 20.0)
    }

    @Test
    fun `the first position in the car continues the survey that was running`() {
        recorded(fromX = -900.0, endMs = CarTestRoad.START_MS - 1_000)
        road.driveTo(500.0, 0.0)
        assertEquals(1, road.lines().size)

        road.trailSegment++
        road.driveTo(900.0, 0.0)
        assertEquals(2, road.lines().size)
    }

    @Test
    fun `trail points a minute apart are joined only when they are at one place`() {
        val connected = CarTestRoad.START_MS
        listOf(-900.0 to 400, -865.0 to 398, -780.0 to 300, -500.0 to 200, -465.0 to 190).forEach { (x, secondsAgo) ->
            road.readings += reading(x, 0.0, connected - secondsAgo * 1_000L)
        }
        road.fix(speed = 0f)

        assertEquals(listOf(-900.0, -500.0), road.lines().map { it.first().x.toInt().toDouble() }.map { Math.round(it / 10) * 10.0 })
    }

    @Test
    fun `the trail fills in what the car missed while it was disconnected`() {
        road.driveTo(500.0, 0.0)
        for (step in 1..9) road.readings += reading(500.0 + step * 50, 0.0, road.nowMs + step * 10_000)
        road.seconds += 95
        road.line.onConnected(road.nowMs)
        road.placeAt(970.0, 0.0)
        road.driveTo(1_500.0, 0.0)

        assertEquals(1_500.0, CarTestRoad.metersOf(road.lines().single()), 30.0)
    }

    @Test
    fun `a short loss of the connection at high speed is filled in too`() {
        road.driveTo(600.0, 0.0, speed = 30.0)
        for (step in 1..3) road.readings += reading(600.0 + step * 180, 0.0, road.nowMs + step * 6_000)
        road.seconds += 24
        road.placeAt(1_320.0, 0.0)
        road.driveTo(1_800.0, 0.0, speed = 30.0)

        assertEquals(1_800.0, CarTestRoad.metersOf(road.lines().single()), 40.0)
    }

    @Test
    fun `a moment without the survey's state does not break the line`() {
        road.driveTo(300.0, 0.0)
        val running = road.survey
        road.survey = null
        road.driveTo(360.0, 0.0)
        road.survey = running
        road.driveTo(600.0, 0.0)

        assertEquals(1, road.lines().size)
    }

    @Test
    fun `the car's own positions win over the trail while it is connected`() {
        road.driveTo(300.0, 0.0)
        road.readings += reading(150.0, 90.0, CarTestRoad.START_MS + 10_000)

        assertEquals(300.0, CarTestRoad.metersOf(road.lines().single()), 15.0)
    }

    @Test
    fun `a trail point in a privacy zone is not drawn and breaks the line`() {
        recorded(fromX = -900.0, endMs = CarTestRoad.START_MS - 1_000)
        road.driveTo(300.0, 0.0)
        val zone = CarTestRoad.vertex(-450.0, 0.0)

        val lines = road.drive { latitude, longitude -> zone.metersTo(CarVertex(latitude, longitude, 0)) < 60 }!!.lines
        assertEquals(2, lines.size)
        assertTrue(lines.flatten().none { it.x in -500.0..-400.0 })
    }

    @Test
    fun `a privacy zone between two positions is cut out too`() {
        val connected = CarTestRoad.START_MS
        for (step in 0..4) road.readings += reading(step * 375.0 - 1_500, 0.0, connected - (5 - step) * 15_000L)
        road.placeAt(300.0, 0.0)
        road.driveTo(600.0, 0.0)
        val zone = CarTestRoad.vertex(-560.0, 0.0)

        val lines = road.drive { latitude, longitude -> zone.metersTo(CarVertex(latitude, longitude, 0)) < 100 }!!.lines
        assertEquals(2, lines.size)
        assertTrue(lines.flatten().none { it.x in -659.0..-461.0 })
    }

    @Test
    fun `a trail point newer than the car's position does not bend the line back`() {
        road.driveTo(600.0, 0.0)
        road.readings += reading(450.0, 0.0, road.nowMs + 400)

        assertEquals(600.0, road.lines().single().last().x, 14.0)
        assertEquals(600.0, CarTestRoad.metersOf(road.lines().single()), 20.0)
    }

    @Test
    fun `ten minutes without surveying start a new drive, and the old line stays until then`() {
        road.driveTo(500.0, 0.0)
        road.stop()
        road.stand(11 * 60)
        assertEquals(1, road.lines().size)

        road.start()
        road.driveTo(1_000.0, 0.0)
        assertEquals(500.0, road.lines().single().first().x, 15.0)
    }

    @Test
    fun `a long stop with the survey running is still the same drive`() {
        road.driveTo(500.0, 0.0)
        road.stand(15 * 60)
        road.driveTo(1_000.0, 0.0)

        assertEquals(1_000.0, CarTestRoad.metersOf(road.lines().single()), 20.0)
    }

    @Test
    fun `the line of an earlier trip is gone when the car connects again`() {
        road.driveTo(500.0, 0.0)
        road.stop()
        road.line.onConnected(road.nowMs + 5 * MINUTE_MS)
        assertEquals(1, road.lines().size)

        road.line.onConnected(road.nowMs + 3 * HOUR_MS)
        assertNull(road.drive())
    }

    /** What the survey recorded without the car: 900 m in 90 seconds, a point every 50 m. */
    private fun recorded(fromX: Double, endMs: Long) {
        for (step in 0..18) road.readings += reading(fromX + step * 50, 0.0, endMs - (18 - step) * 5_000L)
        road.readings.sortBy { it.timeMs }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60 * MINUTE_MS
    }
}

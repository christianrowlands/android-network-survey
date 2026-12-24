package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.car.CarTestRoad.Companion.x
import com.craxiom.networksurvey.car.CarTestRoad.Companion.y
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.logging.db.dao.SurveyedPointDao
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

/** Where the survey line starts, breaks and ends: only where the survey really recorded. */
class CarDriveLineTest {
    private val road = CarTestRoad()

    @Test
    fun `a stop, 270 m in 20 seconds and a start are two lines with a gap`() {
        road.driveTo(600.0, 0.0)
        road.stop()
        road.driveTo(870.0, 0.0, speed = 13.5)
        road.start()
        road.driveTo(1_500.0, 0.0)

        val (before, after) = road.lines()
        assertEquals(600.0, before.last().x, 13.0)
        assertEquals(870.0, after.first().x, 14.0)
    }

    @Test
    fun `a quick stop and start is seen by the new session alone`() {
        road.driveTo(300.0, 0.0)
        road.survey = CarTestRoad.surveying(road.nowMs)
        road.driveTo(600.0, 0.0)

        assertEquals(2, road.lines().size)
    }

    @Test
    fun `every pause is a break`() {
        val pauses = listOf<(SurveyRuntimeState) -> SurveyRuntimeState>(
            { it.copy(pausedForPrivacyZone = true) }, { it.copy(pausedForBattery = true) }, { it.copy(pausedForBackpressure = true) }
        )
        for (pause in pauses) {
            val road = CarTestRoad()
            val running = road.survey!!
            road.driveTo(300.0, 0.0)
            road.survey = pause(running)
            road.driveTo(400.0, 0.0)
            road.survey = running
            road.driveTo(700.0, 0.0)

            val (before, after) = road.lines()
            assertEquals(300.0, before.last().x, 13.0)
            assertEquals(400.0, after.first().x, 15.0)
        }
    }

    @Test
    fun `nothing is drawn from a held fix before the pause is published`() {
        road.driveTo(300.0, 0.0)
        for (x in 310..500 step 10) road.fix(speed = 10f, atX = x.toDouble(), held = true)
        road.placeAt(510.0, 0.0)
        road.driveTo(800.0, 0.0)

        assertEquals(2, road.lines().size)
        assertTrue(road.lines().flatten().none { it.x in 305.0..505.0 })
    }

    @Test
    fun `more than 60 seconds without a fix is a break`() {
        road.driveTo(300.0, 0.0)
        road.seconds += 61
        road.driveTo(600.0, 0.0)

        assertEquals(2, road.lines().size)
    }

    @Test
    fun `a jump of more than 500 m is a break`() {
        road.driveTo(300.0, 0.0)
        road.placeAt(900.0, 0.0)
        road.driveTo(1_200.0, 0.0)

        assertEquals(2, road.lines().size)
    }

    @Test
    fun `a two minute stop with fixes neither breaks the line nor scribbles`() {
        val wander = generateSequence(0) { it + 1 }.map { listOf(-9.0, 7.0, 9.0, -8.0)[it % 4] }.iterator()
        road.driveTo(300.0, 0.0)
        road.stand(120) { wander.next() }
        road.driveTo(600.0, 0.0)

        val line = road.lines().single()
        assertTrue(line.all { it.y == 0.0 || it.y in -0.01..0.01 })
        assertEquals(600.0, CarTestRoad.metersOf(line), 20.0)
    }

    @Test
    fun `an inaccurate fix is not drawn`() {
        road.driveTo(300.0, 0.0)
        road.fix(speed = 13f, atX = 310.0, atY = 80.0, accurate = false)
        road.driveTo(600.0, 0.0)

        assertTrue(road.lines().single().all { it.y < 1.0 })
    }

    @Test
    fun `clearing the survey points clears the line, which then goes on from here`() {
        road.driveTo(300.0, 0.0)
        SurveyedPointStore.clearAll(mock<SurveyedPointDao>())
        road.readings.clear()
        assertNull(road.drive())

        road.driveTo(600.0, 0.0)
        assertEquals(300.0, road.lines().single().first().x, 15.0)
    }
}

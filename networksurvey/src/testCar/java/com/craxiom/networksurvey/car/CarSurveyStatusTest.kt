package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.engine.DestinationRuntime
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Survey row must never say "Surveying" while nothing is being recorded. */
class CarSurveyStatusTest {
    private val running = SurveyRuntimeState(
        destinations = mapOf(Destination.LOG_FILES to DestinationRuntime(setOf(RecordType.WIFI)))
    )

    @Test
    fun `unknown is not the same as stopped`() {
        assertEquals(CarSurveyStatus.Unknown, CarSurveyStatus.of(null, 0))
        assertEquals(CarSurveyStatus.Stopped, CarSurveyStatus.of(SurveyRuntimeState(), 0))
    }

    @Test
    fun `surveying needs a record`() {
        assertEquals(CarSurveyStatus.Waiting, CarSurveyStatus.of(running, 0))
        assertEquals(CarSurveyStatus.Surveying, CarSurveyStatus.of(running, 1))
    }

    @Test
    fun `pauses and stalls win over surveying`() {
        assertEquals(CarSurveyStatus.PausedInPrivacyZone, CarSurveyStatus.of(running.copy(pausedForPrivacyZone = true), 9))
        assertEquals(
            CarSurveyStatus.PausedForBattery(10), CarSurveyStatus.of(running.copy(pausedForBattery = true, batteryLevel = 10), 9)
        )
        assertEquals(CarSurveyStatus.Stalled(5), CarSurveyStatus.of(running.copy(stalledMinutes = 5), 9))
        assertEquals(CarSurveyStatus.NotUploading, CarSurveyStatus.of(running.copy(mqttDropping = true), 9))
        assertEquals(
            CarSurveyStatus.PausedForConnection,
            CarSurveyStatus.of(running.copy(pausedForBackpressure = true, mqttDropping = true, stalledMinutes = 5), 9)
        )
    }

    @Test
    fun `only a community survey uses the community counts`() {
        val community = Destination.COMMUNITY to DestinationRuntime(setOf(RecordType.WIFI))
        assertTrue(CarSurveyStatus.countsCommunityOnly(SurveyRuntimeState(destinations = mapOf(community))))
        assertFalse(CarSurveyStatus.countsCommunityOnly(running.copy(destinations = running.destinations + community)))
        assertFalse(CarSurveyStatus.countsCommunityOnly(null))
    }
}

package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.model.Destination

/** What the Survey row says about the survey. Says "surveying" only while records really flow. */
sealed interface CarSurveyStatus {
    /** The survey service is not connected, so nothing is known. */
    data object Unknown : CarSurveyStatus
    data object Stopped : CarSurveyStatus

    /** Recording, with no record yet. */
    data object Waiting : CarSurveyStatus
    data object Surveying : CarSurveyStatus

    /** Recording, but MQTT is dropping what it cannot send. */
    data object NotUploading : CarSurveyStatus
    data class Stalled(val minutes: Int) : CarSurveyStatus
    data object PausedInPrivacyZone : CarSurveyStatus

    /** MQTT is the only destination, and its queue filled up while the broker could not be reached. */
    data object PausedForConnection : CarSurveyStatus
    data class PausedForBattery(val level: Int) : CarSurveyStatus

    companion object {
        /** @param records how many records the survey has, or 0. */
        fun of(state: SurveyRuntimeState?, records: Long): CarSurveyStatus = when {
            state == null -> Unknown
            !state.isRecording -> Stopped
            state.pausedForPrivacyZone -> PausedInPrivacyZone
            state.pausedForBattery -> PausedForBattery(state.batteryLevel)
            state.pausedForBackpressure -> PausedForConnection
            state.mqttDropping -> NotUploading
            state.stalledMinutes != null -> Stalled(state.stalledMinutes)
            records == 0L -> Waiting
            else -> Surveying
        }

        /** True when records go only to the community databases, which keep their own counts. */
        fun countsCommunityOnly(state: SurveyRuntimeState?): Boolean = state?.destinations?.keys == setOf(Destination.COMMUNITY)
    }
}

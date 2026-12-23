package com.craxiom.networksurvey.survey.engine

import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup

/**
 * What Start would do right now, for a screen that shows the survey before it starts.
 *
 * @property asked               The setup Start uses, with the organization's locks applied.
 * @property recordTypes         What would be collected for at least one destination.
 * @property destinations        The destinations that would start; empty when Start can't start anything.
 * @property typeProblems        The record types that would be left out, and why.
 * @property destinationProblems The destinations that would be left out, and why.
 */
data class SurveyPlan(
    val asked: SurveySetup,
    val recordTypes: Set<RecordType>,
    val destinations: Set<Destination>,
    val typeProblems: Map<RecordType, SkipReason> = emptyMap(),
    val destinationProblems: Map<Destination, SkipReason> = emptyMap(),
) {
    /**
     * @return This plan while the phone's Wi-Fi is off. A survey starts with Wi-Fi in it even then,
     * but gets no Wi-Fi records, so a survey of Wi-Fi alone has nothing for its destinations.
     */
    fun withWifiOff(): SurveyPlan {
        if (RecordType.WIFI !in recordTypes) return this
        val left = recordTypes - RecordType.WIFI
        return copy(
            recordTypes = left,
            destinations = if (left.isEmpty()) emptySet() else destinations,
            typeProblems = typeProblems + (RecordType.WIFI to SkipReason.RADIO_OFF),
        )
    }
}

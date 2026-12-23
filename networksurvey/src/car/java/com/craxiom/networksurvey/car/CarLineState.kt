package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind

/**
 * What the screens need to know about the survey line, to explain it and to offer its colors.
 *
 * @property kinds     What the line can be colored by: what the running survey records and what this
 *                     drive recorded, so the choices survive Stop.
 * @property colorBy   What it is colored by now, or null for a survey with none of [kinds].
 * @property hasUnread True when a part of the drawn line has no reading.
 */
data class CarLineState(
    val kinds: List<SurveyedPointKind> = emptyList(),
    val colorBy: SurveyedPointKind? = null,
    val hasUnread: Boolean = false,
) {
    companion object {
        private val RECORD_TYPES = mapOf(
            RecordType.CELLULAR to SurveyedPointKind.CELLULAR,
            RecordType.WIFI to SurveyedPointKind.WIFI,
            RecordType.BLUETOOTH to SurveyedPointKind.BLUETOOTH,
        )

        /** @return What a line can be colored by, in the order it is offered. */
        fun kindsOf(running: Set<RecordType>, recorded: Set<SurveyedPointKind>): List<SurveyedPointKind> {
            val kinds = recorded + running.mapNotNull(RECORD_TYPES::get)
            return SurveyedPointKind.entries.filter(kinds::contains)
        }

        /** @return [saved] when this drive has it, or the first one it does have. */
        fun colorBy(saved: SurveyedPointKind?, kinds: List<SurveyedPointKind>): SurveyedPointKind? =
            saved?.takeIf(kinds::contains) ?: kinds.firstOrNull()
    }
}

package com.craxiom.networksurvey.ui.survey

import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.DestinationCapabilities
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup

/**
 * The setup "Save to a survey" starts: this one with what the records an NS Scout holds need, so
 * the survey stores them instead of dropping them. Wi-Fi is on, Wi-Fi clients too when the Scout
 * holds some ([holdsClients]), and Log files when a held type has no other destination that keeps
 * it (NS Analytics takes no Wi-Fi clients, and the Community databases no records that arrive late).
 *
 * @return This setup itself when it already saves them, so a picked saved setup stays picked.
 */
internal fun SurveySetup.savingHeldRecords(holdsClients: Boolean): SurveySetup {
    val held = if (holdsClients) setOf(RecordType.WIFI, RecordType.WIFI_CLIENTS) else setOf(RecordType.WIFI)
    val keepers = destinations - Destination.COMMUNITY
    val allKept = held.all { type -> keepers.any { type in DestinationCapabilities.accepts(it) } }
    val saving = SurveySetup.custom(recordTypes + held, if (allKept) destinations else destinations + Destination.LOG_FILES)
    return if (hasSameContentAs(saving)) this else saving
}

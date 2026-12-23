package com.craxiom.networksurvey.ui.theme

import android.content.SharedPreferences
import com.craxiom.networksurvey.constants.NetworkSurveyConstants

/**
 * The Car map setting: whether the map on the car's screen follows the car's day and night signal
 * or always stays light or dark. Google asks for following the car by default, and allows the user
 * to choose otherwise (car app quality guideline MR-1).
 */
enum class CarMapMode(val preferenceValue: String) {
    AUTOMATIC(NetworkSurveyConstants.CAR_MAP_AUTOMATIC),
    LIGHT(NetworkSurveyConstants.CAR_MAP_LIGHT),
    DARK(NetworkSurveyConstants.CAR_MAP_DARK);

    /** Whether to draw the dark map, given what the car asks for right now. */
    fun isDark(carIsDark: Boolean): Boolean = when (this) {
        AUTOMATIC -> carIsDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** The stored choice; a missing or unknown value follows the car. */
        fun from(preferences: SharedPreferences): CarMapMode {
            val value = preferences.getString(NetworkSurveyConstants.PROPERTY_CAR_MAP_MODE, null)
            return entries.firstOrNull { it.preferenceValue == value } ?: AUTOMATIC
        }
    }
}

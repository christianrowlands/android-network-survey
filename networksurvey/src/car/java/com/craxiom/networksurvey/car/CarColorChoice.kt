package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import com.craxiom.networksurvey.ui.survey.components.labelRes

/** What the line's colors show. */
val SurveyedPointKind.carTitle: Int
    get() = when (this) {
        SurveyedPointKind.CELLULAR -> R.string.car_color_cellular
        SurveyedPointKind.WIFI -> R.string.car_color_wifi
        SurveyedPointKind.BLUETOOTH -> R.string.car_color_bluetooth
    }

/** The short name on the button, which must leave room for the one beside it. The list it opens has the full name. */
val SurveyedPointKind.carButton: Int
    get() = when (this) {
        SurveyedPointKind.CELLULAR -> RecordType.CELLULAR.labelRes
        SurveyedPointKind.WIFI -> RecordType.WIFI.labelRes
        SurveyedPointKind.BLUETOOTH -> RecordType.BLUETOOTH.labelRes
    }

/** Which of many readings at one place gives the line its color. */
val SurveyedPointKind.carExplanation: Int
    get() = when (this) {
        SurveyedPointKind.CELLULAR -> R.string.car_color_cellular_about
        SurveyedPointKind.WIFI -> R.string.car_color_wifi_about
        SurveyedPointKind.BLUETOOTH -> R.string.car_color_bluetooth_about
    }

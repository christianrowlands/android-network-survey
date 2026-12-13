package com.craxiom.networksurvey.mqtt

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.survey.mdm.AndroidRestrictionsSource
import com.craxiom.networksurvey.survey.mdm.RestrictionsSnapshot

/**
 * Reads the MQTT batch interval: how many seconds survey records are held before they are sent
 * together (see [MqttRecordBatcher]). The organization's value wins unless the MDM override is on;
 * otherwise a stored preference is used, which has no settings row yet but lets a test build set it.
 * 0, the default, sends each record as it is made.
 */
object MqttBatchSettings {

    private const val KEY = NetworkSurveyConstants.PROPERTY_MQTT_BATCH_INTERVAL_SECONDS

    /** @return The batch interval in seconds, 0 when batching is off. */
    @JvmStatic
    fun intervalSeconds(context: Context): Int = resolve(
        AndroidRestrictionsSource(context).snapshot(),
        PreferenceManager.getDefaultSharedPreferences(context),
    )

    @VisibleForTesting
    internal fun resolve(restrictions: RestrictionsSnapshot, preferences: SharedPreferences): Int {
        val overridden = preferences.getBoolean(NetworkSurveyConstants.PROPERTY_MDM_OVERRIDE_KEY, false)
        val managed = if (overridden) null else restrictions.getInt(KEY)
        return clamp(managed ?: storedValue(preferences) ?: NetworkSurveyConstants.DEFAULT_MQTT_BATCH_INTERVAL_SECONDS)
    }

    /** A negative value turns batching off; a value past the maximum is capped to it. */
    @VisibleForTesting
    internal fun clamp(seconds: Int): Int = seconds.coerceIn(0, NetworkSurveyConstants.MAX_MQTT_BATCH_INTERVAL_SECONDS)

    /** The stored value, kept as an int or as a string as typed number preferences are. */
    private fun storedValue(preferences: SharedPreferences): Int? = when (val value = preferences.all[KEY]) {
        is Int -> value
        is String -> value.trim().toIntOrNull()
        else -> null
    }
}

package com.craxiom.networksurvey.mqtt

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.survey.mdm.RestrictionsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [MqttBatchSettings]: the organization's value wins unless the MDM override is on, then a stored
 * value as an int or a string, then 0 (off), always kept between 0 and the maximum.
 */
@RunWith(RobolectricTestRunner::class)
class MqttBatchSettingsTest {
    private val key = NetworkSurveyConstants.PROPERTY_MQTT_BATCH_INTERVAL_SECONDS
    private lateinit var preferences: SharedPreferences

    @Before
    fun setUp() {
        preferences = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("batch-test", Context.MODE_PRIVATE)
        preferences.edit { clear() }
    }

    @Test
    fun offByDefault() {
        assertEquals(0, MqttBatchSettings.resolve(RestrictionsSnapshot.EMPTY, preferences))
    }

    @Test
    fun theOrganizationsValueWinsOverAStoredOne() {
        preferences.edit { putString(key, "15") }

        assertEquals(30, MqttBatchSettings.resolve(managed(30), preferences))
    }

    @Test
    fun theOverrideUsesTheStoredValue() {
        preferences.edit {
            putBoolean(NetworkSurveyConstants.PROPERTY_MDM_OVERRIDE_KEY, true)
            putString(key, "15")
        }

        assertEquals(15, MqttBatchSettings.resolve(managed(30), preferences))
    }

    @Test
    fun aStoredIntOrStringIsRead() {
        preferences.edit { putInt(key, 45) }
        assertEquals(45, MqttBatchSettings.resolve(RestrictionsSnapshot.EMPTY, preferences))

        preferences.edit { putString(key, " 60 ") }
        assertEquals(60, MqttBatchSettings.resolve(RestrictionsSnapshot.EMPTY, preferences))
    }

    @Test
    fun anUnreadableStoredValueIsOff() {
        preferences.edit { putString(key, "soon") }

        assertEquals(0, MqttBatchSettings.resolve(RestrictionsSnapshot.EMPTY, preferences))
    }

    @Test
    fun valuesAreKeptInRange() {
        assertEquals(NetworkSurveyConstants.MAX_MQTT_BATCH_INTERVAL_SECONDS, MqttBatchSettings.resolve(managed(10_000), preferences))
        assertEquals(0, MqttBatchSettings.resolve(managed(-5), preferences))
    }

    private fun managed(seconds: Int) = RestrictionsSnapshot(mapOf(key to seconds))
}

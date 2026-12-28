package com.craxiom.networksurvey.services

import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.ServiceTestRule
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.destinations.awaitCondition
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.SmokeTestSupport.shell
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A managed configuration that changes the battery threshold reaches a survey that is already
 * running, and so does turning the override on or off, which changes the threshold in force too.
 * See [DestinationTestSupport.changePreferencesUnseen] for how a push is played on an unmanaged phone.
 */
@RunWith(AndroidJUnit4::class)
class ManagedConfigurationPushTest {

    @get:Rule
    val serviceRule = ServiceTestRule()

    @get:Rule
    val permissionRule = DestinationTestSupport.permissionRule()

    private val preferences: SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(DestinationTestSupport.context())
    private lateinit var service: NetworkSurveyService

    @Before
    fun setUp() {
        // Holds the reported level still, so a charging phone's own updates can't end the pause.
        shell("dumpsys battery set level $BATTERY_LEVEL")
        DestinationTestSupport.resetPreferences()
        service = DestinationTestSupport.bindService(serviceRule)
        assertThat(awaitCondition { service.currentBatteryLevel == BATTERY_LEVEL }).isTrue()
        DestinationTestSupport.startAsUser(service, setOf(RecordType.CELLULAR), setOf(Destination.LOG_FILES))
    }

    @After
    fun tearDown() {
        shell("dumpsys battery reset")
        DestinationTestSupport.stop(service)
        DestinationTestSupport.resetPreferences()
    }

    @Test
    fun push_turnsTheLowBatteryPauseOnAndOff() {
        storeThreshold(THRESHOLD_ABOVE_LEVEL)
        assertThat(service.isPausedForBattery).isFalse()

        push()
        assertPaused()

        // The same configuration again changes nothing.
        push()
        assertPaused()

        storeThreshold(0)
        push()
        assertResumed()
    }

    @Test
    fun push_loweringTheThreshold_resumesScanning() {
        storeThreshold(THRESHOLD_ABOVE_LEVEL)
        push()
        assertPaused()

        storeThreshold(THRESHOLD_BELOW_LEVEL)
        push()
        assertResumed()
    }

    @Test
    fun changingTheOverride_appliesTheThresholdInForce() {
        storeThreshold(THRESHOLD_ABOVE_LEVEL)
        assertThat(service.isPausedForBattery).isFalse()

        DestinationTestSupport.changePreferences { it.putBoolean(NetworkSurveyConstants.PROPERTY_MDM_OVERRIDE_KEY, true) }

        assertPaused()
    }

    private fun storeThreshold(percent: Int) = DestinationTestSupport.changePreferencesUnseen(service) {
        it.putInt(NetworkSurveyConstants.PROPERTY_BATTERY_THRESHOLD_PERCENT, percent)
    }

    private fun push() = DestinationTestSupport.pushManagedConfiguration(service)

    /** The pause waits a few seconds for the level to settle before it stops the scans and saves its state. */
    private fun assertPaused() {
        assertThat(awaitCondition { service.isPausedForBattery && pauseStateSaved() }).isTrue()
        assertThat(service.surveyStateFlow.value.pausedForBattery).isTrue()
        assertThat(service.isMissionSessionActive).isTrue()
    }

    private fun assertResumed() {
        assertThat(awaitCondition { !service.isPausedForBattery && !pauseStateSaved() }).isTrue()
        assertThat(awaitCondition { !service.surveyStateFlow.value.pausedForBattery }).isTrue()
        assertThat(service.isMissionSessionActive).isTrue()
    }

    private fun pauseStateSaved() = preferences.contains(NetworkSurveyService.PROPERTY_BATTERY_PAUSE_STATE)

    private companion object {
        const val BATTERY_LEVEL = 40
        const val THRESHOLD_ABOVE_LEVEL = 60
        const val THRESHOLD_BELOW_LEVEL = 20
    }
}

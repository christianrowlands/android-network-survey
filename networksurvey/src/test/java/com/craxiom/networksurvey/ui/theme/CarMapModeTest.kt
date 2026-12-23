package com.craxiom.networksurvey.ui.theme

import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The Car map setting: it follows the car unless the user picked light or dark. */
@RunWith(RobolectricTestRunner::class)
class CarMapModeTest {

    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)

    private fun stored(value: String?): CarMapMode {
        preferences.edit { putString(NetworkSurveyConstants.PROPERTY_CAR_MAP_MODE, value) }
        return CarMapMode.from(preferences)
    }

    @Test
    fun automaticFollowsTheCar() {
        assertTrue(CarMapMode.AUTOMATIC.isDark(carIsDark = true))
        assertFalse(CarMapMode.AUTOMATIC.isDark(carIsDark = false))
    }

    @Test
    fun lightAndDarkStayWhateverTheCarAsksFor() {
        for (carIsDark in listOf(true, false)) {
            assertTrue(CarMapMode.DARK.isDark(carIsDark))
            assertFalse(CarMapMode.LIGHT.isDark(carIsDark))
        }
    }

    @Test
    fun missingOrUnknownValuesFollowTheCar() {
        assertEquals(CarMapMode.AUTOMATIC, stored(null))
        assertEquals(CarMapMode.AUTOMATIC, stored("purple"))
        assertEquals(CarMapMode.AUTOMATIC, stored(NetworkSurveyConstants.DEFAULT_CAR_MAP_MODE))
        assertEquals(CarMapMode.DARK, stored(NetworkSurveyConstants.CAR_MAP_DARK))
    }

    @Test
    fun theListedValuesMatchTheModes() {
        val values = context.resources.getStringArray(R.array.car_map_mode_values).toList()

        assertEquals(CarMapMode.entries.map { it.preferenceValue }, values)
        assertEquals(values.size, context.resources.getStringArray(R.array.car_map_mode_entries).size)
    }
}

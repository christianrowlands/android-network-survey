package com.craxiom.networksurvey.ui.settings.gnb

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.craxiom.networksurvey.ui.cellular.model.GnbIdSuggestions
import com.craxiom.networksurvey.ui.theme.NsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Saving a gNB ID length closes the sheet, unless the most networks already have one. */
@RunWith(RobolectricTestRunner::class)
// Espresso reflects on InputManager.getInstance(), which API 37 removed; see SurveyScreenContentTest.
@Config(sdk = [35])
class GnbIdLengthSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var dismissed = 0

    private fun saveWith(saved: Boolean) {
        compose.setContent {
            NsTheme(darkTheme = false) {
                GnbIdLengthSheet(GnbIdLengthDraft.forNetwork("310", "260", 24), GnbIdSuggestions.NONE, { _, _, _ -> saved }, { dismissed++ })
            }
        }
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
    }

    @Test
    fun aRefusedLength_keepsTheSheetOpenAndSaysWhy() {
        saveWith(saved = false)

        compose.onNodeWithText("You can set a length for up to 50 networks. Remove one to add another.").performScrollTo().assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun aSavedLength_closesTheSheet() {
        saveWith(saved = true)

        assertEquals(1, dismissed)
    }
}

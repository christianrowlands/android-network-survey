package com.craxiom.networksurvey.ui.survey.sheets

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup
import com.craxiom.networksurvey.ui.community.CommunityIntro
import com.craxiom.networksurvey.ui.survey.model.LocationStatus
import com.craxiom.networksurvey.ui.survey.model.SurveyInputs
import com.craxiom.networksurvey.ui.survey.model.SurveyUiStateMapper
import com.craxiom.networksurvey.ui.survey.model.DestinationInfo
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.ui.theme.NsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Turning on the Community databases in the Change sheet explains first what they share, once. */
@RunWith(RobolectricTestRunner::class)
// Espresso reflects on InputManager.getInstance(), which API 37 removed; see SurveyScreenContentTest.
@Config(sdk = [35], qualifiers = "w411dp-h1600dp")
class ChangeSetupSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val info = DestinationInfo(
        communityTargets = setOf(RecordType.CELLULAR, RecordType.WIFI), openCelliDSelected = true, beaconDbSelected = true,
    )
    private var applied: Set<Destination>? = null

    @Before
    fun setUp() {
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
    }

    private fun showAndTapCommunity() {
        compose.setContent {
            NsTheme(darkTheme = false) {
                ChangeSetupSheet(
                    initial = SurveySetup.custom(setOf(RecordType.CELLULAR), setOf(Destination.LOG_FILES)),
                    preview = { types, destinations ->
                        SurveyUiStateMapper.map(
                            SurveyInputs(
                                runtime = SurveyRuntimeState(), userSetup = SurveySetup.custom(types, destinations),
                                autoIncludePhoneState = true, destinationInfo = info,
                                location = LocationStatus.Fixed(accuracyMeters = 4), nowMs = 0L,
                            ),
                        )
                    },
                    onApply = { _, destinations -> applied = destinations },
                    onOpenDestination = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNode(hasContentDescription(app.getString(R.string.survey_dest_community)) and isToggleable()).performScrollTo().performClick()
    }

    private fun introTitle() = hasText(app.getString(R.string.community_intro_dialog_title))

    private fun apply() = compose.onNodeWithText(app.getString(R.string.survey_apply_now)).performClick()

    @Test
    fun cancel_leavesThemOff() {
        showAndTapCommunity()
        compose.onNodeWithText(app.getString(R.string.community_intro_dialog_title)).assertIsDisplayed()
        // The sheet under the dialog has a Cancel too
        compose.onNode(hasText(app.getString(R.string.cancel)) and hasAnyAncestor(isDialog() and hasAnyDescendant(introTitle()))).performClick()

        apply()

        assertEquals(setOf(Destination.LOG_FILES), applied)
    }

    @Test
    fun turnOn_addsThem_andIsNotAskedAgain() {
        showAndTapCommunity()
        compose.onNodeWithText(app.getString(R.string.community_intro_dialog_confirm)).performClick()

        apply()

        assertEquals(setOf(Destination.LOG_FILES, Destination.COMMUNITY), applied)
        assertFalse(CommunityIntro.isNeeded(app))
    }
}

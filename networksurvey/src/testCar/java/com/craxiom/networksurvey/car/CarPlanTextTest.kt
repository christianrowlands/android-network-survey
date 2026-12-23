package com.craxiom.networksurvey.car

import androidx.car.app.model.CarText
import com.craxiom.networksurvey.survey.engine.FakeSurveyOutputs
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.engine.SurveyOrchestrator
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.survey.mdm.RestrictionsSnapshot
import com.craxiom.networksurvey.survey.mdm.SurveyMdmKeys
import com.craxiom.networksurvey.survey.mdm.SurveyPolicy
import com.craxiom.networksurvey.survey.mdm.SurveyPolicyState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.Destination.COMMUNITY
import com.craxiom.networksurvey.survey.model.Destination.LOG_FILES
import com.craxiom.networksurvey.survey.model.Destination.MQTT
import com.craxiom.networksurvey.survey.model.Destination.NS_ANALYTICS
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.RecordType.BLUETOOTH
import com.craxiom.networksurvey.survey.model.RecordType.CDR
import com.craxiom.networksurvey.survey.model.RecordType.CELLULAR
import com.craxiom.networksurvey.survey.model.RecordType.GNSS
import com.craxiom.networksurvey.survey.model.RecordType.PHONE_STATE
import com.craxiom.networksurvey.survey.model.RecordType.WIFI
import com.craxiom.networksurvey.survey.model.SurveySetup
import com.craxiom.networksurvey.survey.status.LeftOutItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The Survey row names the survey Start really starts, worked out by the start rules themselves. */
@RunWith(RobolectricTestRunner::class)
class CarPlanTextTest {
    private val resources = RuntimeEnvironment.getApplication().resources
    private val outputs = FakeSurveyOutputs()
    private var policy: SurveyPolicyState = SurveyPolicyState.UNMANAGED
    private val orchestrator = SurveyOrchestrator(outputs) { policy }

    private fun plan(types: Set<RecordType>, places: Set<Destination>): SurveyPlan =
        orchestrator.plan(policy.effectiveSetup(SurveySetup.custom(types, places)))

    private fun row(plan: SurveyPlan): List<String> = lines(plan).map { it.toString() }

    private fun lines(plan: SurveyPlan): List<CarText> = listOf(
        CarPlanText.what(resources, plan),
        CarPlanText.where(resources, plan, anyAllowed = Destination.entries.any(policy::isDestinationAvailable))
    )

    @Test
    fun `cellular only, to log files`() =
        assertEquals(listOf("Cellular", "To Log files"), row(plan(setOf(CELLULAR), setOf(LOG_FILES))))

    @Test
    fun `everything the phone streams, in the phone's order and without phone state`() = assertEquals(
        listOf("Cellular, Wi-Fi, Bluetooth, GNSS", "To NS Analytics, MQTT stream"),
        row(plan(setOf(GNSS, BLUETOOTH, WIFI, PHONE_STATE, CELLULAR), setOf(MQTT, NS_ANALYTICS)))
    )

    @Test
    fun `community only names what the databases take`() = assertEquals(
        listOf("Cellular, Wi-Fi", "To Community databases"), row(plan(setOf(CELLULAR, WIFI, BLUETOOTH), setOf(COMMUNITY)))
    )

    @Test
    fun `nothing set up asks for both`() = assertEquals(
        listOf("Choose at least one thing to survey", "Turn on a place for the data to go"), row(plan(emptySet(), emptySet()))
    )

    @Test
    fun `a survey without a destination keeps its types`() = assertEquals(
        listOf("Cellular", "Turn on a place for the data to go"), row(plan(setOf(CELLULAR), emptySet()))
    )

    @Test
    fun `phone state is named only without cellular`() =
        assertEquals("Phone state", row(plan(setOf(PHONE_STATE), setOf(LOG_FILES))).first())

    @Test
    fun `a destination that is not set up is left out`() {
        outputs.destinationProblems[MQTT] = SkipReason.NOT_CONFIGURED

        assertEquals("To Log files", row(plan(setOf(CELLULAR), setOf(MQTT, LOG_FILES))).last())
        assertEquals(listOf("Cellular", "MQTT stream isn't set up"), row(plan(setOf(CELLULAR), setOf(MQTT))))
    }

    @Test
    fun `a type that cannot run or goes nowhere is left out`() {
        outputs.typeProblems[BLUETOOTH] = SkipReason.RADIO_OFF

        assertEquals("Cellular", row(plan(setOf(CELLULAR, BLUETOOTH, CDR), setOf(MQTT))).first())
        assertEquals(
            listOf("Bluetooth", "Bluetooth is off, so Bluetooth isn't being collected"), row(plan(setOf(BLUETOOTH), setOf(LOG_FILES)))
        )
    }

    @Test
    fun `Wi-Fi is not promised while it is off`() {
        val places = setOf(LOG_FILES)
        assertEquals(listOf("Cellular", "To Log files"), row(plan(setOf(CELLULAR, WIFI), places).withWifiOff()))
        assertEquals(listOf("Wi-Fi", "Wi-Fi is off, so Wi-Fi isn't being collected"), row(plan(setOf(WIFI), places).withWifiOff()))
    }

    @Test
    fun `the organization's locks are what counts`() {
        policy = SurveyPolicy.evaluate(
            RestrictionsSnapshot(mapOf(SurveyMdmKeys.SURVEY_GNSS to "on", SurveyMdmKeys.SURVEY_WIFI to "off")), overrideOn = false
        )

        assertEquals("Cellular, GNSS", row(plan(setOf(CELLULAR, WIFI), setOf(LOG_FILES))).first())
    }

    @Test
    fun `MQTT with no record types sends device status`() {
        outputs.mqttSendsWithoutRecordTypes = true

        assertEquals(listOf("Device status only", "To MQTT stream"), row(plan(emptySet(), setOf(MQTT))))
    }

    @Test
    fun `a long setup names what fits and counts the rest`() {
        assertEquals(
            listOf("Cellular, Wi-Fi +3\u00A0more", "To Log files +2\u00A0more"),
            row(plan(setOf(CELLULAR, WIFI, BLUETOOTH, GNSS, CDR), setOf(LOG_FILES, NS_ANALYTICS, COMMUNITY)))
        )
    }

    @Test
    fun `planning starts nothing`() {
        plan(setOf(CELLULAR, WIFI), Destination.entries.toSet())

        assertEquals(emptyList<String>(), outputs.calls)
        assertEquals(0, outputs.rolls)
    }

    @Test
    fun `what Start left out is named`() {
        val items = listOf(LeftOutItem.Type(BLUETOOTH, SkipReason.RADIO_OFF), LeftOutItem.Dest(MQTT, SkipReason.NOT_CONFIGURED))

        assertEquals("Left out: Bluetooth, MQTT stream", CarPlanText.leftOut(resources, items))
        assertNull(CarPlanText.leftOut(resources, emptyList()))
    }
}

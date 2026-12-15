package com.craxiom.networksurvey.ui.scout

import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.scout.ScoutPolicy
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.survey.mdm.RestrictionsSnapshot
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale

/** The one NS Scout vocabulary: words, levels and detail lines for every state, Ready and Recording. */
@RunWith(RobolectricTestRunner::class)
class ScoutStatusTextTest {

    private val resources = RuntimeEnvironment.getApplication().resources

    @Test
    fun connected_readsBandsAndPowerBeforeStart_andChannelAndFramesWhileRecording() {
        val idle = ScoutState.Connected(SCOUT, batteryPercent = 82, channel = 0, framesPerSecond = 0, capturing = false, dataMissed = false)
        assertEquals("Connected", ScoutStatusText.word(resources, idle, recording = false))
        assertEquals("2.4 and 5 GHz · 82% battery", detail(idle, recording = false))

        val capturing = idle.copy(batteryPercent = null, channel = 36, framesPerSecond = 1_074, capturing = true)
        assertEquals("Ch 36 · hearing 1,074 frames/s", detail(capturing, recording = true))
        assertEquals("2.4 and 5 GHz · USB powered", detail(capturing, recording = false))
        assertEquals(ScoutLevel.OK, ScoutStatusText.level(capturing))
    }

    @Test
    fun heldRecords_sayHowMuchTheScoutHoldsForTheNextSurvey_andAreOfferedOnlyBeforeStart() {
        val idle = ScoutState.Connected(SCOUT, batteryPercent = 82, channel = 0, framesPerSecond = 0, capturing = false, dataMissed = false)
        val held = idle.copy(holdsRecords = true, heldBytes = 120_001)
        assertEquals("Connected", ScoutStatusText.word(resources, held, recording = false))
        assertEquals("Holding 121 KB for your next survey", detail(held, recording = false))
        assertEquals("Holding records for your next survey", detail(held.copy(heldBytes = 0), recording = false))
        assertTrue(ScoutStatusText.offersHeldRecords(held, recording = false))

        assertFalse(ScoutStatusText.offersHeldRecords(held, recording = true))
        assertFalse(ScoutStatusText.offersHeldRecords(idle, recording = false))
        assertEquals("2.4 and 5 GHz · 82% battery", detail(idle, recording = false))
    }

    @Test
    fun outOfRange_isNotConnectedBeforeStart_andOutOfRangeWhileRecording() {
        val state = ScoutState.OutOfRange(SCOUT, batteryMayBeEmpty = false)
        assertEquals("Not connected", ScoutStatusText.word(resources, state, recording = false))
        assertEquals("Out of range", ScoutStatusText.word(resources, state, recording = true))
        assertEquals(ScoutLevel.WARN, ScoutStatusText.level(state))
    }

    @Test
    fun cantConnect_readsTheSameBeforeStartAndWhileRecording_andSaysToUnplugIt() {
        val state = ScoutState.CantConnect(SCOUT)
        assertEquals("Can't connect", ScoutStatusText.word(resources, state, recording = false))
        assertEquals("Can't connect", ScoutStatusText.word(resources, state, recording = true))
        val unplug = "NS-A1B2 answers but won't finish connecting. Unplug it for 5 seconds and plug it back in."
        assertEquals(unplug, detail(state, recording = false))
        assertEquals(unplug, detail(state, recording = true, lastHeard = NOW - 2 * MINUTE))
        assertEquals(ScoutLevel.BAD, ScoutStatusText.level(state))
    }

    @Test
    fun outOfRange_withAckedDelivery_saysTheScoutStoresWhatItHearsUntilItsLimit() {
        val state = ScoutState.OutOfRange(SCOUT, batteryMayBeEmpty = false, storesForMs = 240 * MINUTE)
        assertEquals("Storing what it hears while it has room · last heard 12 minutes ago", detail(state, recording = true, lastHeard = NOW - 12 * MINUTE))
        assertEquals("Last heard 5 hours ago", detail(state, recording = true, lastHeard = NOW - 300 * MINUTE))
        assertEquals("Last heard 12 minutes ago", detail(state, recording = false, lastHeard = NOW - 12 * MINUTE))
    }

    @Test
    fun finishing_showsWhatIsLeftToSend() {
        val state = ScoutState.Finishing(SCOUT, remainingBytes = 120_001, dataMissed = false)
        assertEquals("Finishing", ScoutStatusText.word(resources, state, recording = true))
        assertEquals("121 KB left to send", detail(state, recording = true))
        assertEquals("Sending what it stored", detail(state.copy(remainingBytes = null), recording = true))
        assertEquals(ScoutLevel.OK, ScoutStatusText.level(state))
    }

    @Test
    fun outOfRange_whileRecording_saysTheScoutStillListensForFiveMinutes() {
        val state = ScoutState.OutOfRange(SCOUT, batteryMayBeEmpty = false)
        assertEquals("Still listening on the Scout · last heard 2 minutes ago", detail(state, recording = true, lastHeard = NOW - 2 * MINUTE))
        assertEquals("Last heard 12 minutes ago", detail(state, recording = true, lastHeard = NOW - 12 * MINUTE))
        assertEquals("Plug it in and hold it near this phone", detail(state, recording = true, lastHeard = null))
        // Before Start the plate says that, so the row describes the Scout instead
        assertEquals("2.4 and 5 GHz", detail(state, recording = false, lastHeard = null))
        assertEquals("Battery may be empty", detail(state.copy(batteryMayBeEmpty = true), recording = true, lastHeard = NOW - 2 * MINUTE))
    }

    @Test
    fun theStatesThatNeedTheUser_areRed_andSayWhy() {
        assertEquals(ScoutLevel.BAD, ScoutStatusText.level(ScoutState.BluetoothOff(SCOUT)))
        assertEquals("Allow Nearby devices", ScoutStatusText.word(resources, ScoutState.PermissionMissing(SCOUT), recording = false))
        val firmware = ScoutState.NeedsFirmwareUpdate(SCOUT, "0.1.0")
        assertEquals("Needs a firmware update", ScoutStatusText.word(resources, firmware, recording = false))
        assertEquals("Firmware 0.1.0 is too old for this app", detail(firmware, recording = false))
        assertEquals("Update Network Survey to use NS-A1B2", detail(ScoutState.AppUpdateNeeded(SCOUT), recording = false))
        assertEquals(ScoutLevel.BAD, ScoutStatusText.level(ScoutState.PairingLost(SCOUT)))
    }

    @Test
    fun connecting_saysToHoldItNear_thenHowToTurnOnAScoutThatMayHaveTurnedItselfOff() {
        assertEquals("Hold it near this phone", detail(ScoutState.Connecting(SCOUT), recording = false))
        assertEquals(
            "NS-A1B2 is probably off. Hold its IO0 button for 2 seconds to turn it on.",
            detail(ScoutState.Connecting(SCOUT, mayBeOff = true), recording = true),
        )
    }

    @Test
    fun aScoutWithAScreen_thatIsNotConnected_saysHowToTurnItOn_untilTheTipBelowSaysIt() {
        val out = ScoutState.OutOfRange(DISPLAY, batteryMayBeEmpty = false, storesForMs = 240 * MINUTE, mayBeOff = true)
        assertEquals(OFF_HINT, detail(out, recording = false, lastHeard = NOW - 12 * MINUTE))
        assertEquals(OFF_HINT, detail(out, recording = false))
        // While it stores what it hears it is on; past its limit it may be off
        assertEquals("Storing what it hears while it has room · last heard 12 minutes ago", detail(out, recording = true, lastHeard = NOW - 12 * MINUTE))
        assertEquals(OFF_HINT, detail(out, recording = true, lastHeard = NOW - 300 * MINUTE))
        assertEquals("Battery may be empty", detail(out.copy(batteryMayBeEmpty = true), recording = false))
        // The Scout page's tip says it, so its line does not
        val lastHeard = ScoutStatusText.detail(resources, out, false, NOW - 12 * MINUTE, NOW, Locale.US, offHint = false)
        assertEquals("Last heard 12 minutes ago", lastHeard)
        val connecting = ScoutStatusText.detail(resources, ScoutState.Connecting(DISPLAY, mayBeOff = true), false, null, NOW, Locale.US, offHint = false)
        assertEquals("Hold it near this phone", connecting)
    }

    @Test
    fun aScoutThatTurnedItselfOff_readsTurnedOff_withHowToTurnItOn_neverAsAnError() {
        val off = ScoutState.TurnedOff(DISPLAY)
        assertEquals("Turned off", ScoutStatusText.word(resources, off, recording = false))
        assertEquals("Turned off", ScoutStatusText.word(resources, off, recording = true))
        assertEquals(ScoutLevel.WARN, ScoutStatusText.level(off))
        assertEquals("Hold its IO0 button for 2 seconds to turn it on", detail(off, recording = true))
        assertEquals("Turn it back on to use it", detail(ScoutState.TurnedOff(SCOUT), recording = false))
        // The line says how to turn it on, so no tip below repeats it
        assertEquals(null, ScoutStatusText.outHintRes(off, recording = false))
    }

    @Test
    fun theTipUnderAScoutNotReached_checksItsScreen_orItsLightOnABoardWithoutOne() {
        val screen = "Check that its screen is on and it is within a few meters. If the screen is dark, hold IO0 for 2 seconds " +
            "to turn it on. If it was used with another phone, hold its BOOT button for about 3 seconds."
        val light = "Check that it is plugged in (its light blinks) and within a few meters. If it was used with another phone, " +
            "hold its BOOT button for about 3 seconds."
        assertEquals(screen, tip(ScoutState.OutOfRange(DISPLAY, batteryMayBeEmpty = false, mayBeOff = true), recording = false))
        assertEquals(screen, tip(ScoutState.Connecting(DISPLAY), recording = false))
        assertEquals(light, tip(ScoutState.OutOfRange(SCOUT, batteryMayBeEmpty = false), recording = false))
        assertEquals(light, tip(ScoutState.Connecting(SCOUT), recording = false))
        // While recording the row says what the Scout stores, and other states have their own fix
        assertEquals(null, ScoutStatusText.outHintRes(ScoutState.OutOfRange(DISPLAY, batteryMayBeEmpty = false), recording = true))
        assertEquals(null, ScoutStatusText.outHintRes(ScoutState.CantConnect(DISPLAY), recording = false))
        assertEquals(null, ScoutStatusText.outHintRes(ScoutState.NotConnected(DISPLAY), recording = false))
    }

    @Test
    fun catchingUp_countsWhatCameFromTheBuffer() {
        val state = ScoutState.CatchingUp(SCOUT, backlogRecords = 1_240, ringFillPercent = 30, dataMissed = false)
        assertEquals("1,240 records from its buffer · placed where they were heard", detail(state, recording = true))
    }

    @Test
    fun notInUse_isNeutral_withNoDetail() {
        assertEquals(ScoutLevel.OFF, ScoutStatusText.level(ScoutState.NotInUse(SCOUT)))
        assertEquals(null, detail(ScoutState.NotInUse(SCOUT), recording = false))
    }

    @Test
    fun theOrganizationPolicy_allowsUnlessSetToFalse() {
        assertTrue(ScoutPolicy.isAllowed(RestrictionsSnapshot(emptyMap())))
        assertTrue(ScoutPolicy.isAllowed(RestrictionsSnapshot(mapOf(NetworkSurveyConstants.MDM_PROPERTY_ALLOW_NS_SCOUT to true))))
        assertFalse(ScoutPolicy.isAllowed(RestrictionsSnapshot(mapOf(NetworkSurveyConstants.MDM_PROPERTY_ALLOW_NS_SCOUT to false))))
    }

    @Test
    fun savedSetupsWithWifiClientsNeedAScout() {
        assertTrue(RecordType.WIFI_CLIENTS in ScoutSetups.SCOUT_ONLY_TYPES)
        val phoneOnly = SurveySetup.custom(setOf(RecordType.WIFI), setOf(Destination.LOG_FILES))
        val clients = SurveySetup.custom(setOf(RecordType.WIFI, RecordType.WIFI_CLIENTS), setOf(Destination.LOG_FILES))
        assertEquals(listOf(clients), ScoutSetups.needingScout(listOf(SurveySetup.empty(), phoneOnly, clients)))
    }

    private fun detail(state: ScoutState, recording: Boolean, lastHeard: Long? = null) =
        ScoutStatusText.detail(resources, state, recording, lastHeard, NOW, Locale.US)

    private fun tip(state: ScoutState, recording: Boolean) = ScoutStatusText.outHintRes(state, recording)?.let(resources::getString)

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val MINUTE = 60_000L
        val SCOUT = PairedScout(
            id = "NS-02000000A1B2", address = "02:00:00:00:A1:B2", shortId = "A1B2", boardModel = 2, modelName = "",
            firmwareVersion = "0.1.0", protocolMajor = 1, bands = listOf(1, 2), pairedAtMs = 0L,
        )
        val DISPLAY = SCOUT.copy(boardModel = BoardModel.BOARD_MODEL_LILYGO_T_DISPLAY_C5_VALUE)
        const val OFF_HINT = "NS-A1B2 is probably off. Hold its IO0 button for 2 seconds to turn it on."
    }
}

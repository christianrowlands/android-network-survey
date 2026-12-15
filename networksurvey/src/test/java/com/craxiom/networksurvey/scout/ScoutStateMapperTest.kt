package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.scout.link.ScoutCompatibility
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.scout.model.WifiSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one Scout status: its precedence, the 30 s connect grace and the hint that it may be off. */
class ScoutStateMapperTest {
    private val scout = PairedScout(
        id = "NS-02005E00ABCD", address = "02:00:5E:00:AB:CD", shortId = "ABCD", boardModel = 2,
        modelName = "", firmwareVersion = "0.1.0", protocolMajor = 1, bands = listOf(1, 2), pairedAtMs = 0,
    )

    private val ready = ScoutStateInputs(
        scout = scout,
        source = WifiSource.SCOUT,
        hasPermission = true,
        bluetoothOn = true,
        compatibility = ScoutCompatibility.COMPATIBLE,
        phase = ScoutLinkPhase.READY,
        nowMs = 100_000,
    )

    private fun map(inputs: ScoutStateInputs) = ScoutStateMapper.map(inputs)

    @Test
    fun noScout_isNotPaired() {
        assertEquals(ScoutState.NotPaired, map(ready.copy(scout = null, source = WifiSource.PHONE)))
    }

    @Test
    fun phoneSource_isNotInUse_evenWithBluetoothOffOrAProblem() {
        val inputs = ready.copy(source = WifiSource.PHONE, bluetoothOn = false, issue = ScoutIssue.PAIRING_LOST)
        assertEquals(ScoutState.NotInUse(scout), map(inputs))
    }

    @Test
    fun precedence_permissionThenBluetoothThenUpdateThenPairingThenProtocol() {
        val everything = ready.copy(
            hasPermission = false, bluetoothOn = false, updatingFirmware = true,
            issue = ScoutIssue.PAIRING_LOST, compatibility = ScoutCompatibility.NEEDS_FIRMWARE_UPDATE,
        )
        assertTrue(map(everything) is ScoutState.PermissionMissing)
        assertTrue(map(everything.copy(hasPermission = true)) is ScoutState.BluetoothOff)
        assertTrue(map(everything.copy(hasPermission = true, bluetoothOn = true)) is ScoutState.UpdatingFirmware)
        val noUpdate = everything.copy(hasPermission = true, bluetoothOn = true, updatingFirmware = false)
        assertTrue(map(noUpdate) is ScoutState.PairingLost)
        assertTrue(map(noUpdate.copy(issue = ScoutIssue.PAIRING_REFUSED)) is ScoutState.PairingRefused)
        assertEquals(ScoutState.NeedsFirmwareUpdate(scout, "0.1.0"), map(noUpdate.copy(issue = null)))
        assertEquals(
            ScoutState.AppUpdateNeeded(scout),
            map(noUpdate.copy(issue = null, compatibility = ScoutCompatibility.NEEDS_APP_UPDATE)),
        )
    }

    @Test
    fun aScoutThatTurnedItselfOff_readsTurnedOff_afterThePhonesOwnProblems_andNeverOutOfRange() {
        val off = ready.copy(turnedOff = true, phase = ScoutLinkPhase.IDLE)
        assertEquals(ScoutState.TurnedOff(scout), map(off))
        // Its last Status arrives on a live link, and no grace turns it into Out of range
        assertEquals(ScoutState.TurnedOff(scout), map(off.copy(phase = ScoutLinkPhase.READY)))
        assertEquals(ScoutState.TurnedOff(scout), map(off.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 0, nowMs = 3_600_000)))
        // The phone's own problems come first, and the phone as the source hides the Scout
        assertTrue(map(off.copy(bluetoothOn = false)) is ScoutState.BluetoothOff)
        assertTrue(map(off.copy(hasPermission = false)) is ScoutState.PermissionMissing)
        assertTrue(map(off.copy(source = WifiSource.PHONE)) is ScoutState.NotInUse)
        assertNull(ScoutStateMapper.nextChangeAtMs(off))
    }

    @Test
    fun idle_isNotConnected() {
        assertEquals(ScoutState.NotConnected(scout), map(ready.copy(phase = ScoutLinkPhase.IDLE)))
    }

    @Test
    fun connecting_readsConnectingForThirtySecondsThenOutOfRange() {
        val connecting = ready.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 100_000)
        assertEquals(ScoutState.Connecting(scout), map(connecting.copy(nowMs = 129_999)))
        assertEquals(120_000L, ScoutStateMapper.nextChangeAtMs(connecting))
        assertEquals(130_000L, ScoutStateMapper.nextChangeAtMs(connecting.copy(nowMs = 120_000)))
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = false), map(connecting.copy(nowMs = 130_000)))
        assertNull(ScoutStateMapper.nextChangeAtMs(connecting.copy(nowMs = 130_000)))
    }

    @Test
    fun connectingTwentySecondsToAScoutWithAScreen_saysItMayHaveTurnedItselfOff() {
        val display = scout.copy(boardModel = BoardModel.BOARD_MODEL_LILYGO_T_DISPLAY_C5_VALUE)
        val connecting = ready.copy(scout = display, phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 100_000)

        assertEquals(ScoutState.Connecting(display, mayBeOff = false), map(connecting.copy(nowMs = 119_999)))
        assertEquals(ScoutState.Connecting(display, mayBeOff = true), map(connecting.copy(nowMs = 120_000)))
        // An attempt that reached the Scout shows it is on
        assertEquals(ScoutState.Connecting(display, mayBeOff = false), map(connecting.copy(nowMs = 120_000, failedAfterConnect = 1)))
        // A board without a screen never turns itself off this way
        assertEquals(ScoutState.Connecting(scout, mayBeOff = false), map(connecting.copy(scout = scout, nowMs = 120_000)))
    }

    @Test
    fun aScoutWithAScreen_thatReadsOutOfRange_stillSaysItMayHaveTurnedItselfOff() {
        val display = scout.copy(boardModel = BoardModel.BOARD_MODEL_LILYGO_T_DISPLAY_C5_VALUE)
        assertTrue(display.hasScreen)
        assertFalse(scout.hasScreen)
        val out = ready.copy(scout = display, phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 0, nowMs = 3_600_000)

        assertEquals(ScoutState.OutOfRange(display, batteryMayBeEmpty = false, mayBeOff = true), map(out))
        // An attempt that reached the Scout shows it is on
        assertEquals(ScoutState.OutOfRange(display, batteryMayBeEmpty = false, mayBeOff = false), map(out.copy(failedAfterConnect = 2)))
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = false, mayBeOff = false), map(out.copy(scout = scout)))
    }

    @Test
    fun threeAttemptsThatReachTheScoutAndFail_readCantConnect_evenWithinTheGrace() {
        val connecting = ready.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 100_000, nowMs = 110_000)
        assertEquals(ScoutState.Connecting(scout), map(connecting.copy(failedAfterConnect = 2)))
        assertEquals(ScoutState.CantConnect(scout), map(connecting.copy(failedAfterConnect = 3)))
        assertNull(ScoutStateMapper.nextChangeAtMs(connecting.copy(failedAfterConnect = 3)))
        assertEquals(ScoutState.CantConnect(scout), map(connecting.copy(nowMs = 200_000, failedAfterConnect = 4)))
        // Only a link that is still trying: Ready, idle and the user's problems come first
        assertTrue(map(ready.copy(failedAfterConnect = 3)) is ScoutState.Connected)
        assertEquals(ScoutState.NotConnected(scout), map(connecting.copy(phase = ScoutLinkPhase.IDLE, failedAfterConnect = 3)))
        assertEquals(ScoutState.BluetoothOff(scout), map(connecting.copy(bluetoothOn = false, failedAfterConnect = 3)))
        assertEquals(false, ScoutState.CantConnect(scout).isUsable)
    }

    @Test
    fun outOfRange_saysTheBatteryMayBeEmptyAtTenPercentOrLess() {
        val out = ready.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 0)
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = true), map(out.copy(lastBatteryPercent = 10)))
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = false), map(out.copy(lastBatteryPercent = 11)))
    }

    @Test
    fun connected_carriesBatteryChannelFramesAndDataMissed() {
        val status = BoardStatus.newBuilder().setCurrentChannel(36).setRxFramesPerSec(74).setBatteryMv(3900).build()
        val state = map(ready.copy(status = status, capturing = true, dataMissed = true))
        assertEquals(ScoutState.Connected(scout, 65, 36, 74, capturing = true, dataMissed = true), state)
        assertTrue(state.isUsable)
    }

    @Test
    fun connected_withoutABatteryReadingIsUsbPowered() {
        val status = BoardStatus.newBuilder().setCurrentChannel(6).build()
        assertNull((map(ready.copy(status = status)) as ScoutState.Connected).batteryPercent)
    }

    @Test
    fun aRefusedCapture_isNeverAHealthyConnected() {
        val refused = ready.copy(captureRejected = true)
        assertEquals(ScoutState.CantConnect(scout), map(refused))
        assertEquals(false, map(refused).isUsable)
        val catchingUp = ScoutCatchUpTracker.Snapshot(backlogRecords = 1240, ringFillPercent = 40)
        assertEquals(ScoutState.CantConnect(scout), map(refused.copy(catchUp = catchingUp)))
        // Only a link that is up: the user's problems and a link that is down say their own thing
        assertEquals(ScoutState.BluetoothOff(scout), map(refused.copy(bluetoothOn = false)))
        assertEquals(ScoutState.NotConnected(scout), map(refused.copy(phase = ScoutLinkPhase.IDLE)))
    }

    @Test
    fun catchUp_winsOverConnected() {
        val state = map(ready.copy(catchUp = ScoutCatchUpTracker.Snapshot(backlogRecords = 1240, ringFillPercent = 40)))
        assertEquals(ScoutState.CatchingUp(scout, 1240, 40, dataMissed = false), state)
    }

    @Test
    fun finishing_winsOverCatchUpWhileTheLinkIsUp() {
        val finishing = ready.copy(
            finishing = true,
            finishRemainingBytes = 120_000,
            catchUp = ScoutCatchUpTracker.Snapshot(backlogRecords = 10, ringFillPercent = 40),
        )
        assertEquals(ScoutState.Finishing(scout, 120_000, dataMissed = false), map(finishing))
        // A link that drops while finishing says so
        assertEquals(ScoutState.NotConnected(scout), map(finishing.copy(phase = ScoutLinkPhase.IDLE)))
    }

    @Test
    fun outOfRange_carriesHowLongAnAckedScoutKeepsStoring() {
        val out = ready.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 0, nowMs = 60_000, orphanMaxMs = 14_400_000)
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = false, storesForMs = 14_400_000), map(out))
    }

    @Test
    fun outOfRange_saysAScoutWithout1_1AckedDeliveryKeepsOnlyItsNewestRecords() {
        val out = ready.copy(phase = ScoutLinkPhase.CONNECTING, connectingSinceMs = 0, nowMs = 60_000, keepsOnlyRecent = true)
        assertEquals(ScoutState.OutOfRange(scout, batteryMayBeEmpty = false, keepsOnlyRecent = true), map(out))
    }

    @Test
    fun heldRecords_withNoSurveyAreOfferedOnAConnectedScout_evenOverCatchUp() {
        val held = ready.copy(heldBytes = 30_720, catchUp = ScoutCatchUpTracker.Snapshot(backlogRecords = 10, ringFillPercent = 40))
        val state = map(held) as ScoutState.Connected
        assertTrue(state.holdsRecords)
        assertEquals(30_720L, state.heldBytes)
    }

    @Test
    fun heldRecords_goIntoARunningSurveyAndAreNotOffered() {
        val consuming = ready.copy(heldBytes = 30_720, surveyConsuming = true, capturing = true)
        val state = map(consuming) as ScoutState.Connected
        assertTrue(!state.holdsRecords)
        // Finishing wins too: the stopping survey is still taking them
        assertTrue(map(ready.copy(heldBytes = 30_720, finishing = true)) is ScoutState.Finishing)
    }
}

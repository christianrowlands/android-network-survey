package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.StopReason
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutLinkDetails
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.ui.scout.ScoutPageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The plain words for a survey the NS Scout stopped on its own, in its alert and on its page. */
@RunWith(RobolectricTestRunner::class)
class ScoutAlertNotificationTest {
    private val resources = RuntimeEnvironment.getApplication().resources
    private val scout = PairedScout("NS-02005E0091AA", "02:00:5E:00:91:AA", "91AA", 7, "", "0.2.0", 1, listOf(1, 2), 0)

    @Test
    fun eachReasonTheBoardStopsForItself_readsInPlainWords() {
        val words = mapOf(
            StopReason.STOP_REASON_ORPHAN_TIMEOUT to "Stopped on its own after 5 minutes without a phone",
            StopReason.STOP_REASON_LOCATION_WINDOW to "Stopped on its own: away too long for the phone to place what it heard",
            StopReason.STOP_REASON_STORAGE_FULL to "Stopped on its own: its storage was full",
            StopReason.STOP_REASON_ORPHAN_LIMIT to "Stopped on its own after its longest time without a phone",
            StopReason.STOP_REASON_OTA to "Stopped for a firmware update",
        )
        words.forEach { (reason, text) -> assertEquals(reason.name, text, ScoutPageText.stoppedRes(reason)?.let(resources::getString)) }
        assertEquals(ScoutSurveyAlerts.BOARD_STOPS, words.keys)
        assertNull(ScoutPageText.stoppedRes(StopReason.STOP_REASON_STOP))
        assertNull(ScoutPageText.stoppedRes(StopReason.STOP_REASON_NONE))
    }

    @Test
    fun theAlert_namesTheScout_andSaysWhatIsMissing() {
        val content = ScoutAlertNotification.content(resources, ScoutAlert.StoppedOnItsOwn("NS-91AA", StopReason.STOP_REASON_STORAGE_FULL))
        assertEquals("NS-91AA stopped listening", content?.title)
        assertEquals("Stopped on its own: its storage was full. Wi-Fi from while it was stopped is missing from this survey.", content?.text)
    }

    @Test
    fun theBatteryAlert_saysTheCharge_andMoreUrgentlyAt10() {
        val low = ScoutAlertNotification.content(resources, ScoutAlert.BatteryLow("NS-91AA", 19, 20))
        assertEquals("NS-91AA battery at 19%", low?.title)
        assertEquals("Charge it soon. Once it runs out, this survey stops getting Wi-Fi from it.", low?.text)
        val critical = ScoutAlertNotification.content(resources, ScoutAlert.BatteryLow("NS-91AA", 9, 10))
        assertEquals("NS-91AA battery at 9%", critical?.title)
        assertEquals("It turns itself off soon. Plug it in to keep Wi-Fi from it in this survey.", critical?.text)
    }

    @Test
    fun theScoutPage_saysWhyAnIdleScoutStoppedItsLastSurvey() {
        val idle = ScoutState.Connected(scout, batteryPercent = 50, channel = 0, framesPerSecond = 0, capturing = false, dataMissed = false)
        fun doing(reason: StopReason) = ScoutPageText.doing(
            resources, idle,
            ScoutLinkDetails(status = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).setStopReason(reason).build()),
        )
        assertEquals("Stopped on its own: its storage was full", doing(StopReason.STOP_REASON_STORAGE_FULL))
        assertEquals("Waiting for a survey or a Wi-Fi screen", doing(StopReason.STOP_REASON_STOP))
        assertEquals("Waiting for a survey or a Wi-Fi screen", doing(StopReason.STOP_REASON_NONE))
    }
}

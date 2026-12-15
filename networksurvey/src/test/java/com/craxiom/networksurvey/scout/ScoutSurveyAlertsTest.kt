package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.StopReason
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a running survey tells the user about its NS Scout, once per survey. */
class ScoutSurveyAlertsTest {
    private val alerts = ScoutSurveyAlerts()

    @Test
    fun aSurveyTheScoutStoppedOnItsOwn_isToldOnce_untilItSurveysAgain() {
        assertEquals(emptyList<ScoutAlert>(), status(surveying()))
        val stopped = idle(StopReason.STOP_REASON_STORAGE_FULL)
        assertEquals(listOf(ScoutAlert.StoppedOnItsOwn(NAME, StopReason.STOP_REASON_STORAGE_FULL)), status(stopped))
        // The board repeats its reason in every Status until it starts again
        assertEquals(emptyList<ScoutAlert>(), status(stopped))

        // Started again on the reconnect, then stopped again later
        status(surveying())
        assertEquals(listOf(ScoutAlert.StoppedOnItsOwn(NAME, StopReason.STOP_REASON_ORPHAN_TIMEOUT)), status(idle(StopReason.STOP_REASON_ORPHAN_TIMEOUT)))
    }

    @Test
    fun everyReasonTheBoardStopsForItself_isTold_butNeverThePhonesStop() {
        val told = StopReason.entries.filter { it != StopReason.UNRECOGNIZED }.filter { reason ->
            val fresh = ScoutSurveyAlerts()
            fresh.onStatus(NAME, surveying(), START)
            fresh.onStatus(NAME, idle(reason), START).isNotEmpty()
        }
        assertEquals(
            listOf(
                StopReason.STOP_REASON_OTA, StopReason.STOP_REASON_ORPHAN_TIMEOUT, StopReason.STOP_REASON_LOCATION_WINDOW,
                StopReason.STOP_REASON_STORAGE_FULL, StopReason.STOP_REASON_ORPHAN_LIMIT,
            ),
            told,
        )
    }

    @Test
    fun aReasonLeftOverFromBeforeTheSurvey_orWithNoSurvey_isNotNews() {
        // The board stopped on its own before this survey began, and says so until it starts
        assertEquals(emptyList<ScoutAlert>(), status(idle(StopReason.STOP_REASON_LOCATION_WINDOW)))
        // No survey takes Wi-Fi from it
        assertEquals(emptyList<ScoutAlert>(), alerts.onStatus(NAME, surveying(), null))
        assertEquals(emptyList<ScoutAlert>(), alerts.onStatus(NAME, idle(StopReason.STOP_REASON_STORAGE_FULL), null))
    }

    @Test
    fun aNewSurvey_startsOver() {
        status(surveying())
        // The next survey has not seen the board survey yet
        assertEquals(emptyList<ScoutAlert>(), alerts.onStatus(NAME, idle(StopReason.STOP_REASON_STORAGE_FULL), START + 1))
    }

    @Test
    fun theBattery_isToldOnceAt20AndOnceAt10_perSurvey() {
        assertEquals(emptyList<ScoutAlert>(), status(surveying(gauge = 21)))
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 20, 20)), status(surveying(gauge = 20)))
        // A reading that bounces back up and down again is not told twice
        assertEquals(emptyList<ScoutAlert>(), status(surveying(gauge = 21)))
        assertEquals(emptyList<ScoutAlert>(), status(surveying(gauge = 19)))
        assertEquals(emptyList<ScoutAlert>(), status(surveying(gauge = 11)))
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 10, 10)), status(surveying(gauge = 10)))
        assertEquals(emptyList<ScoutAlert>(), status(surveying(gauge = 4)))

        // The next survey tells them again
        assertEquals(emptyList<ScoutAlert>(), alerts.onStatus(NAME, surveying(gauge = 4), null))
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 4, 10)), alerts.onStatus(NAME, surveying(gauge = 4), START + 1))
    }

    @Test
    fun aSurveyThatStartsLow_isToldTheLowestThresholdOnly() {
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 15, 20)), status(surveying(gauge = 15)))
        val fresh = ScoutSurveyAlerts()
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 8, 10)), fresh.onStatus(NAME, surveying(gauge = 8), START))
        assertEquals(emptyList<ScoutAlert>(), fresh.onStatus(NAME, surveying(gauge = 12), START))
    }

    @Test
    fun withoutAGauge_theVoltageEstimateIsUsed_andUsbPowerIsNeverTold() {
        // 3.60 V reads 10% on the curve
        val voltage = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_SURVEYING).setBatteryMv(3_600).build()
        assertEquals(listOf(ScoutAlert.BatteryLow(NAME, 10, 10)), status(voltage))
        val usb = ScoutSurveyAlerts()
        assertEquals(emptyList<ScoutAlert>(), usb.onStatus(NAME, surveying(), START))
    }

    @Test
    fun aScoutTheSurveyHasNotUsed_isNotTold() {
        // Connected for its page while a survey runs without Wi-Fi from it: it never surveys
        val idle = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).setBatteryPercent(5).build()
        assertEquals(emptyList<ScoutAlert>(), status(idle))
        // A stop and a low battery in one Status are both told
        status(surveying(gauge = 50))
        val both = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE)
            .setStopReason(StopReason.STOP_REASON_STORAGE_FULL).setBatteryPercent(18).build()
        assertEquals(
            listOf(ScoutAlert.StoppedOnItsOwn(NAME, StopReason.STOP_REASON_STORAGE_FULL), ScoutAlert.BatteryLow(NAME, 18, 20)),
            status(both),
        )
    }

    private fun status(status: BoardStatus, start: Long = START) = alerts.onStatus(NAME, status, start)

    private fun surveying(gauge: Int): BoardStatus =
        BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_SURVEYING).setBatteryPercent(gauge).build()

    private fun surveying(): BoardStatus = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_SURVEYING).build()

    private fun idle(reason: StopReason): BoardStatus =
        BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).setStopReason(reason).build()

    private companion object {
        const val NAME = "NS-91AA"
        const val START = 1_800_000_000_000L
    }
}

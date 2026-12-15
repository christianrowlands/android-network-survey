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

    private fun status(status: BoardStatus, start: Long = START) = alerts.onStatus(NAME, status, start)

    private fun surveying(): BoardStatus = BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_SURVEYING).build()

    private fun idle(reason: StopReason): BoardStatus =
        BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_IDLE).setStopReason(reason).build()

    private companion object {
        const val NAME = "NS-91AA"
        const val START = 1_800_000_000_000L
    }
}

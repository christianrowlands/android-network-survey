package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.StopReason

/** Something about the NS Scout that a running survey tells the user once. */
sealed interface ScoutAlert {
    /** The Scout's name, "NS-91AA". */
    val scoutName: String

    /**
     * The Scout stopped surveying on its own while this survey ran ([reason], never the phone's
     * Stop): it had no phone for too long, its storage filled, or a firmware update began. What it
     * would have heard until it started again is missing.
     */
    data class StoppedOnItsOwn(override val scoutName: String, val reason: StopReason) : ScoutAlert
}

/**
 * Decides, from each Status of the paired Scout, what a running survey that records Wi-Fi from it
 * tells the user, once per survey session. Pure, so it is unit tested.
 *
 * A board reports why its last survey ended (`BoardStatus.stop_reason`) until it starts again, so
 * a reason is told only once the board has surveyed in this session: one left over from before the
 * survey started is not news.
 *
 * Not thread safe: [ScoutSurveyStatusMonitor][com.craxiom.networksurvey.scout.wifi.ScoutSurveyStatusMonitor]
 * calls it on the Scout thread.
 */
class ScoutSurveyAlerts {
    /** The survey session the state below belongs to, null when none runs. */
    private var sessionStartMs: Long? = null

    /** The board surveyed in this session since its last stop was told. */
    private var surveyed = false

    /**
     * @param scoutName The Scout's name.
     * @param status The Status just received.
     * @param surveyStartMs When the survey session started, or null when no survey records Wi-Fi
     * from the Scout.
     * @return What to tell the user now, often nothing.
     */
    fun onStatus(scoutName: String, status: BoardStatus, surveyStartMs: Long?): List<ScoutAlert> {
        if (surveyStartMs != sessionStartMs) {
            sessionStartMs = surveyStartMs
            surveyed = false
        }
        if (surveyStartMs == null) return emptyList()
        val alerts = mutableListOf<ScoutAlert>()
        stoppedOnItsOwn(scoutName, status)?.let(alerts::add)
        return alerts
    }

    private fun stoppedOnItsOwn(scoutName: String, status: BoardStatus): ScoutAlert? {
        if (status.state == BoardState.BOARD_STATE_SURVEYING) {
            surveyed = true
            return null
        }
        if (!surveyed || status.stopReason !in BOARD_STOPS) return null
        surveyed = false
        return ScoutAlert.StoppedOnItsOwn(scoutName, status.stopReason)
    }

    companion object {
        /** The reasons a board stops a survey by itself; Stop is the phone's and NONE is no stop. */
        val BOARD_STOPS = setOf(
            StopReason.STOP_REASON_ORPHAN_TIMEOUT,
            StopReason.STOP_REASON_LOCATION_WINDOW,
            StopReason.STOP_REASON_STORAGE_FULL,
            StopReason.STOP_REASON_ORPHAN_LIMIT,
            StopReason.STOP_REASON_OTA,
        )
    }
}

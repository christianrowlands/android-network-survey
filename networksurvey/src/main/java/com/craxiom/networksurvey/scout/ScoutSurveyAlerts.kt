package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.StopReason
import com.craxiom.networksurvey.scout.model.ScoutBattery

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

    /**
     * The Scout's battery fell to [threshold] percent or below ([percent] now): from its fuel gauge
     * when it has one, else from its voltage ([ScoutBattery]).
     */
    data class BatteryLow(override val scoutName: String, val percent: Int, val threshold: Int) : ScoutAlert
}

/**
 * Decides, from each Status of the paired Scout, what a running survey that records Wi-Fi from it
 * tells the user, once per survey session. Pure, so it is unit tested.
 *
 * The battery is told once at [BATTERY_THRESHOLDS] 20% and once at 10%, from the first Status that
 * reads at or below each, and only once the board surveyed for this session: a battery that starts
 * the survey at 15% is told at once, one that starts at 8% only at 10%. A board on USB power
 * reports no battery and is never told.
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

    /** The board surveyed at some point in this session, so the survey uses it. */
    private var inUse = false

    /** The battery thresholds told in this session. */
    private val batteryTold = mutableSetOf<Int>()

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
            inUse = false
            batteryTold.clear()
        }
        if (surveyStartMs == null) return emptyList()
        val alerts = mutableListOf<ScoutAlert>()
        stoppedOnItsOwn(scoutName, status)?.let(alerts::add)
        batteryLow(scoutName, status)?.let(alerts::add)
        return alerts
    }

    private fun batteryLow(scoutName: String, status: BoardStatus): ScoutAlert? {
        if (!inUse) return null
        val percent = ScoutBattery.percent(status) ?: return null
        // The lowest threshold reached; a higher one not told yet is not worth telling after it
        val threshold = BATTERY_THRESHOLDS.filter { percent <= it }.minOrNull() ?: return null
        if (threshold in batteryTold) return null
        batteryTold += BATTERY_THRESHOLDS.filter { it >= threshold }
        return ScoutAlert.BatteryLow(scoutName, percent, threshold)
    }

    private fun stoppedOnItsOwn(scoutName: String, status: BoardStatus): ScoutAlert? {
        if (status.state == BoardState.BOARD_STATE_SURVEYING) {
            surveyed = true
            inUse = true
            return null
        }
        if (!surveyed || status.stopReason !in BOARD_STOPS) return null
        surveyed = false
        return ScoutAlert.StoppedOnItsOwn(scoutName, status.stopReason)
    }

    companion object {
        /** The battery charges, in percent, a survey tells the user about. */
        val BATTERY_THRESHOLDS = listOf(20, 10)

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

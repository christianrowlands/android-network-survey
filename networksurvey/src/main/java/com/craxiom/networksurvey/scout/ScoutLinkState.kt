package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ConfigureResult
import com.craxiom.networksurvey.board.v1.OtaAck
import com.craxiom.networksurvey.board.v1.Record
import com.craxiom.networksurvey.board.v1.StopReason
import com.craxiom.networksurvey.scout.link.ReceivedRawFrames
import com.craxiom.networksurvey.scout.link.ReceivedRecordBatch
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutClock
import com.craxiom.networksurvey.scout.link.ScoutCompatibility
import com.craxiom.networksurvey.scout.link.ScoutLinkFailure
import com.craxiom.networksurvey.scout.link.ScoutLinkInfo
import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutBattery
import com.craxiom.networksurvey.scout.model.ScoutId
import com.craxiom.networksurvey.scout.model.ScoutLinkDetails
import com.craxiom.networksurvey.scout.model.ScoutRawFrames
import com.craxiom.networksurvey.scout.model.ScoutRecordListener
import com.craxiom.networksurvey.scout.model.ScoutRecords
import com.craxiom.networksurvey.scout.model.WifiSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * What the Scout manager knows about the link, kept apart from the manager's demand and pairing
 * logic: the link phase and its connect grace, compatibility, the latest status and battery,
 * pairing problems, data missed and catch-up. It turns [ScoutLinkController] events into this
 * state and into [ScoutRecordListener] calls, and assembles [ScoutStateInputs].
 *
 * Used on the Scout thread only.
 */
internal class ScoutLinkState(private val clock: ScoutClock) {
    /** What the manager hears back. */
    sealed interface Event {
        /** A link finished setup. */
        data class Ready(val info: ScoutLinkInfo) : Event

        /** Something about the link changed that the state should show. */
        data object Changed : Event

        /** Acked delivery reported where the record stream stands (from a HelloResult or a Status). */
        data class Stream(val update: ScoutStreamUpdate) : Event

        /**
         * The Scout said it is turning itself off (Status `BOARD_STATE_OFF`): it already stopped
         * its survey and its advertising, so the link that drops next is not worth reconnecting.
         */
        data object TurnedOff : Event
    }

    private val catchUp = ScoutCatchUpTracker()
    private val drops = ScoutDropTracker()
    private val mutableDetails = MutableStateFlow(ScoutLinkDetails())
    private var connectingSinceMs: Long? = null
    private var compatibility: ScoutCompatibility? = null
    private var lastBatteryPercent: Int? = null

    /** Attempts in a row that reached the Scout and then failed to finish setting up. */
    private var failedAfterConnect = 0

    /** The board refused the wanted capture on this link and hasn't taken it since. */
    private var captureRejected = false

    /** Why the board's last survey ended, as last reported (protocol 1.1), for the log. */
    private var stopReason: StopReason? = null

    /**
     * How long the Scout keeps surveying with no phone, from the last link with acked delivery
     * (`HelloResult.orphan_max_s`); null when the last link used 1.0 delivery, whose boards stop
     * after 5 minutes. Kept across links for the Out of range wording.
     */
    private var orphanMaxMs: Long? = null

    /**
     * The last link used 1.0 delivery (1.0 firmware, or a board that declined acked delivery because
     * its record ring is not in PSRAM): away from the phone it keeps only what fits in its ring,
     * oldest dropped first, and stops after 5 minutes. False before the first link, when it is not
     * known. Kept across links for the Out of range wording.
     */
    private var keepsOnlyRecent = false

    /** The board holds records on this link that no survey consumed ([ScoutStreamUpdate.withheld]). */
    private var withheld = false

    /** Some of the [withheld] records are Wi-Fi clients or probe requests. */
    private var withheldClients = false

    /** A Discard went out: the board's backlog in a Status sent before it is stale until the next one. */
    private var discardPending = false

    /**
     * The Scout said it was turning itself off ([Event.TurnedOff]). Cleared by the next link that
     * comes up, or by [clearTurnedOff] when something asks to reach it again.
     */
    var turnedOff: Boolean = false
        private set

    /** True while the current link has acked delivery (protocol 1.1). */
    var ackedDelivery: Boolean = false
        private set

    /** Details for the Scout page. */
    val details: StateFlow<ScoutLinkDetails> = mutableDetails.asStateFlow()

    var phase: ScoutLinkPhase = ScoutLinkPhase.IDLE
        private set

    /** A problem only the user can fix; reconnects stay off while it is set. */
    var issue: ScoutIssue? = null
        private set

    /** A new capture starts: data missed and catch-up count from zero. */
    fun startCapture() {
        drops.reset()
        catchUp.reset()
        mutableDetails.value = mutableDetails.value.copy(drops = drops.current)
    }

    fun clearIssue() {
        issue = null
    }

    /** Something asks to reach the Scout again (the user, a new survey): try, as for any Scout. */
    fun clearTurnedOff() {
        turnedOff = false
    }

    /** The user discarded what the Scout held for the next survey; the next Status says what is left. */
    fun onDiscarded() {
        withheld = false
        discardPending = true
    }

    /** The Scout was removed: forget everything learned from it. */
    fun forgetScout() {
        issue = null
        turnedOff = false
        orphanMaxMs = null
        keepsOnlyRecent = false
        compatibility = null
        lastBatteryPercent = null
        catchUp.reset()
        drops.reset()
        mutableDetails.value = ScoutLinkDetails()
    }

    /** @return The mapper inputs for the current link and the given surroundings. */
    fun inputs(
        scout: PairedScout?,
        source: WifiSource,
        hasPermission: Boolean,
        bluetoothOn: Boolean,
        capturing: Boolean,
    ): ScoutStateInputs {
        val details = mutableDetails.value
        return ScoutStateInputs(
            scout = scout,
            source = source,
            hasPermission = hasPermission,
            bluetoothOn = bluetoothOn,
            issue = issue,
            compatibility = compatibility,
            firmwareVersion = details.firmwareVersion,
            phase = phase,
            connectingSinceMs = connectingSinceMs,
            nowMs = clock.elapsedMs(),
            status = details.status,
            lastBatteryPercent = lastBatteryPercent,
            capturing = capturing,
            catchUp = catchUp.snapshot,
            dataMissed = drops.current.dataMissed,
            failedAfterConnect = failedAfterConnect,
            captureRejected = captureRejected,
            orphanMaxMs = orphanMaxMs,
            keepsOnlyRecent = keepsOnlyRecent,
            heldBytes = heldBytes(details.status),
            heldClients = withheld && withheldClients,
            turnedOff = turnedOff,
        )
    }

    /**
     * @return What the board holds that no survey consumed (protocol.md section 8, "No survey
     * running"): its `backlog_bytes`, 0 when it did not say how much, or null when it holds
     * nothing. Held means backlog records arrived that nothing consumed, or an idle board still has
     * a backlog to send. Whether a survey would now take them is the mapper's call.
     */
    private fun heldBytes(status: BoardStatus?): Long? {
        if (!ackedDelivery || phase != ScoutLinkPhase.READY) return null
        val bytes = status?.let { Integer.toUnsignedLong(it.backlogBytes) } ?: 0L
        val idleBacklog = status?.state == BoardState.BOARD_STATE_IDLE && bytes > 0 && !discardPending
        return if (withheld || idleBacklog) bytes else null
    }

    /**
     * @return The controller callbacks: they update this state, report to [onEvent] and hand
     * records to [listeners] stamped with the paired Scout's ID from [scoutId]. OTA acks go to
     * [otaAcks], for a firmware update.
     */
    fun events(
        onEvent: (Event) -> Unit,
        listeners: Collection<ScoutRecordListener>,
        scoutId: () -> ScoutId?,
        otaAcks: (OtaAck) -> Unit = {},
    ): ScoutLinkEvents = object : ScoutLinkEvents {
        override fun onPhase(phase: ScoutLinkPhase) {
            if (phase == this@ScoutLinkState.phase) return
            connectingSinceMs = if (phase == ScoutLinkPhase.CONNECTING) clock.elapsedMs() else null
            if (phase != ScoutLinkPhase.READY) {
                ackedDelivery = false
                withheld = false
            }
            if (phase == ScoutLinkPhase.IDLE) {
                failedAfterConnect = 0
                captureRejected = false
                // A link the app closed reports no loss; its MTU and status must not outlive it
                mutableDetails.value = mutableDetails.value.copy(status = null, mtu = 0, capturing = false)
            }
            this@ScoutLinkState.phase = phase
            onEvent(Event.Changed)
        }

        override fun onReady(info: ScoutLinkInfo) {
            turnedOff = false
            failedAfterConnect = 0
            captureRejected = false
            withheld = false
            discardPending = false
            // Whatever this link is catching up on, it says so itself once a capture runs on it
            catchUp.reset()
            drops.ackedDelivery = info.ackedDelivery
            ackedDelivery = info.ackedDelivery
            orphanMaxMs = info.hello?.takeIf { info.ackedDelivery }?.let { it.orphanMaxS * MILLIS_PER_SECOND }
            keepsOnlyRecent = !info.ackedDelivery
            compatibility = info.compatibility
            mutableDetails.value = mutableDetails.value.copy(info = info.info, firmwareVersion = info.firmwareVersion, mtu = info.mtu)
            onEvent(Event.Ready(info))
        }

        override fun onLinkLost(failure: ScoutLinkFailure) {
            captureRejected = false
            ackedDelivery = false
            mutableDetails.value = mutableDetails.value.copy(status = null, mtu = 0, capturing = false)
            onEvent(Event.Changed)
        }

        override fun onAttemptFailed(reachedScout: Boolean) {
            val count = if (reachedScout) failedAfterConnect + 1 else 0
            if (count == failedAfterConnect) return
            failedAfterConnect = count
            onEvent(Event.Changed)
        }

        override fun onNeedsUser(failure: ScoutLinkFailure) {
            issue = if (failure == ScoutLinkFailure.PAIRING_REJECTED) ScoutIssue.PAIRING_REFUSED else ScoutIssue.PAIRING_LOST
            onEvent(Event.Changed)
        }

        override fun onCaptureChanged(capture: ScoutCapture?, configured: ConfigureResult?) {
            captureRejected = false
            if (capture == null) catchUp.reset()
            mutableDetails.value = mutableDetails.value.copy(capturing = capture != null, configured = configured)
            onEvent(Event.Changed)
        }

        override fun onCaptureRejected() {
            captureRejected = true
            onEvent(Event.Changed)
        }

        override fun onRecords(batch: ReceivedRecordBatch) {
            drops.onNotification(batch.missedNotifications, clock.elapsedMs())
            // With no capture running nothing would ever end a catch-up (Stop's last batch can be late)
            val catchUpChanged = mutableDetails.value.capturing && catchUp.onBatch(batch)
            if (batch.missedNotifications > 0 || catchUpChanged) {
                mutableDetails.value = mutableDetails.value.copy(drops = drops.current)
                onEvent(Event.Changed)
            }
            val id = scoutId() ?: return
            val records = split(id, batch)
            listeners.forEach { listener -> deliver { listener.onScoutRecords(records) } }
        }

        override fun onRawFrames(frames: ReceivedRawFrames) {
            val id = scoutId() ?: return
            val raw = ScoutRawFrames(id, frames.receivedAtMs, frames.frames, frames.missedNotifications)
            listeners.forEach { listener -> deliver { listener.onScoutRawFrames(raw) } }
        }

        override fun onStatus(status: BoardStatus) {
            discardPending = false
            noteStopReason(status)
            ScoutBattery.percent(status)?.let { lastBatteryPercent = it }
            catchUp.onRingFill(status.ringFillPercent)
            drops.onStatus(status)
            mutableDetails.value = mutableDetails.value.copy(status = status, drops = drops.current, lastHeardAtMs = clock.wallMs())
            onEvent(Event.Changed)
            scoutId()?.let { id -> listeners.forEach { listener -> deliver { listener.onScoutStatus(id, status) } } }
            if (status.state == BoardState.BOARD_STATE_OFF && !turnedOff) {
                Timber.i("The Scout is turning itself off")
                turnedOff = true
                onEvent(Event.TurnedOff)
            }
        }

        override fun onOtaAck(ack: OtaAck) = otaAcks(ack)

        override fun onRecordStream(update: ScoutStreamUpdate) {
            drops.ackedDelivery = true
            withheld = update.withheld
            withheldClients = update.withheldClients
            var changed = drops.onRecordsLost(update.lostRecords)
            // Only a restart that lost records the phone still needed is data missed: one of an idle
            // board the last survey drained (it turned itself off, or was power cycled) loses nothing
            if (update.restartLostRecords) changed = drops.onBoardRestarted() || changed
            // As with time-based catch-up, only a running capture shows it
            if (mutableDetails.value.capturing) changed = catchUp.onStream(update.backlogRemaining, update.backlogBytes) || changed
            if (changed) mutableDetails.value = mutableDetails.value.copy(drops = drops.current)
            onEvent(Event.Stream(update))
        }
    }

    /** Logs why the board's last survey ended when that changes; the app shows no reason of its own. */
    private fun noteStopReason(status: BoardStatus) {
        val reason = status.stopReason
        if (reason == stopReason) return
        stopReason = reason
        if (reason != StopReason.STOP_REASON_NONE) Timber.i("The Scout's last survey ended: %s (state %s)", reason, status.state)
    }

    /** Runs one listener call; a failing listener must not break the link or the others. */
    private inline fun deliver(call: () -> Unit) {
        try {
            call()
        } catch (e: RuntimeException) {
            Timber.e(e, "A Scout record listener failed")
        }
    }

    private fun split(id: ScoutId, received: ReceivedRecordBatch): ScoutRecords {
        val records = received.batch.recordsList
        return ScoutRecords(
            scoutId = id,
            receivedAtMs = received.receivedAtMs,
            timeSynced = received.batch.timeSynced,
            accessPoints = records.filter { it.kindCase == Record.KindCase.AP }.map { it.ap },
            clients = records.filter { it.kindCase == Record.KindCase.CLIENT }.map { it.client },
            probes = records.filter { it.kindCase == Record.KindCase.PROBE }.map { it.probe },
            missedNotifications = received.missedNotifications,
            backlog = received.backlog,
        )
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
    }
}

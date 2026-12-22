package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.scout.link.ScoutCompatibility
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutBattery
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.scout.model.WifiSource

/** Where the Scout link is. */
enum class ScoutLinkPhase {
    /** No link and none wanted: nothing needs the Scout. */
    IDLE,

    /** Connecting or reconnecting (with backoff) because something needs the Scout. */
    CONNECTING,

    /** Connected and set up (Hello and SetTime done, or only Control for an incompatible board). */
    READY,
}

/** A user-needed problem that stops reconnects until the user acts. */
enum class ScoutIssue {
    /** The Scout or Android lost the bond. */
    PAIRING_LOST,

    /** Pairing was refused or not answered. */
    PAIRING_REFUSED,
}

/** Everything [ScoutStateMapper] needs, gathered by the manager on the Scout thread. */
data class ScoutStateInputs(
    val scout: PairedScout?,
    val source: WifiSource,
    val hasPermission: Boolean,
    val bluetoothOn: Boolean,
    val updatingFirmware: Boolean = false,
    val issue: ScoutIssue? = null,
    /** From the current or last link, null before the first link. */
    val compatibility: ScoutCompatibility? = null,
    /** The firmware version from the current or last link. */
    val firmwareVersion: String = "",
    val phase: ScoutLinkPhase = ScoutLinkPhase.IDLE,
    /** Monotonic time the current run of connect attempts began, null unless connecting. */
    val connectingSinceMs: Long? = null,
    val nowMs: Long = 0,
    /** The latest status on this link, null before the first one. */
    val status: BoardStatus? = null,
    /** The last battery charge ever reported, kept across links for the Out of range hint. */
    val lastBatteryPercent: Int? = null,
    val capturing: Boolean = false,
    val catchUp: ScoutCatchUpTracker.Snapshot? = null,
    val dataMissed: Boolean = false,
    /** Connect attempts in a row that reached the Scout and then failed to finish setting up. */
    val failedAfterConnect: Int = 0,
    /** The link is up, but the board refused the capture that is wanted (retried with backoff). */
    val captureRejected: Boolean = false,
    /** How long the Scout keeps surveying with no phone (last acked link), null for a 1.0 board. */
    val orphanMaxMs: Long? = null,
    /** The last link used 1.0 delivery, so away from the phone the Scout keeps only its newest records. */
    val keepsOnlyRecent: Boolean = false,
    /** A stopping survey waits for the Scout to send what it still stores. */
    val finishing: Boolean = false,
    /** What the Scout still has to send while [finishing], null before its first Status. */
    val finishRemainingBytes: Long? = null,
    /**
     * What the Scout holds that no survey consumed ([ScoutLinkState]): its backlog bytes, 0 when
     * unknown, null when it holds nothing.
     */
    val heldBytes: Long? = null,
    /** Some of what the Scout holds are Wi-Fi clients or probe requests. */
    val heldClients: Boolean = false,
    /** A running survey consumes the Scout's records, so whatever it holds goes into that survey. */
    val surveyConsuming: Boolean = false,
    /** The Scout said it was turning itself off, and nothing has asked to reach it since. */
    val turnedOff: Boolean = false,
)

/**
 * Maps the Scout's situation to one [ScoutState]. Pure, so the precedence is unit tested: no
 * Scout, phone source, permission, Bluetooth, firmware update in progress, pairing problems,
 * protocol mismatch, a Scout that turned itself off, then the link itself (with the 30 s connect grace before Out of range, the
 * hint at [OFF_HINT_MS] that the Scout may have turned itself off, kept once it reads Out of
 * range, and Can't connect once
 * [CANT_CONNECT_ATTEMPTS] attempts in a row reached the Scout and then failed).
 */
object ScoutStateMapper {
    /** How long connect attempts read as Connecting before they read as Out of range. */
    const val CONNECT_GRACE_MS = 30_000L

    /**
     * How long connect attempts run without reaching the Scout before Connecting says it may have
     * turned itself off. A Scout that is on and near answers within a few seconds.
     */
    const val OFF_HINT_MS = 20_000L

    /**
     * Attempts in a row that reach the Scout and fail before it reads Can't connect: the Scout is
     * near and answering, so "Out of range" would send the user looking in the wrong place.
     */
    const val CANT_CONNECT_ATTEMPTS = 3

    /** @return The state for [inputs]. */
    @JvmStatic
    fun map(inputs: ScoutStateInputs): ScoutState {
        val scout = inputs.scout ?: return ScoutState.NotPaired
        return when {
            inputs.source == WifiSource.PHONE -> ScoutState.NotInUse(scout)
            !inputs.hasPermission -> ScoutState.PermissionMissing(scout)
            !inputs.bluetoothOn -> ScoutState.BluetoothOff(scout)
            inputs.updatingFirmware -> ScoutState.UpdatingFirmware(scout)
            inputs.issue == ScoutIssue.PAIRING_LOST -> ScoutState.PairingLost(scout)
            inputs.issue == ScoutIssue.PAIRING_REFUSED -> ScoutState.PairingRefused(scout)
            inputs.compatibility == ScoutCompatibility.NEEDS_FIRMWARE_UPDATE ->
                ScoutState.NeedsFirmwareUpdate(scout, inputs.firmwareVersion.ifEmpty { scout.firmwareVersion })

            inputs.compatibility == ScoutCompatibility.NEEDS_APP_UPDATE -> ScoutState.AppUpdateNeeded(scout)
            // It said so itself, so it reads as off, not as out of range or an error
            inputs.turnedOff -> ScoutState.TurnedOff(scout)
            else -> mapLink(scout, inputs)
        }
    }

    /**
     * @return When a Connecting state next changes by itself (it adds the off hint, then turns into
     * Out of range), or null when it never will.
     */
    @JvmStatic
    fun nextChangeAtMs(inputs: ScoutStateInputs): Long? {
        val since = inputs.connectingSinceMs ?: return null
        if (inputs.phase != ScoutLinkPhase.CONNECTING || inputs.failedAfterConnect >= CANT_CONNECT_ATTEMPTS) return null
        return listOf(since + OFF_HINT_MS, since + CONNECT_GRACE_MS).firstOrNull { it > inputs.nowMs }
    }

    /**
     * @return True when the Scout may have turned itself off ([PairedScout.hasScreen]) rather than
     * being away. An attempt that reached the Scout shows it is on.
     */
    private fun mayBeOff(scout: PairedScout, inputs: ScoutStateInputs): Boolean =
        scout.hasScreen && inputs.failedAfterConnect == 0

    private fun mapLink(scout: PairedScout, inputs: ScoutStateInputs): ScoutState = when (inputs.phase) {
        ScoutLinkPhase.IDLE -> ScoutState.NotConnected(scout)
        ScoutLinkPhase.CONNECTING -> {
            val since = inputs.connectingSinceMs ?: inputs.nowMs
            if (inputs.failedAfterConnect >= CANT_CONNECT_ATTEMPTS) {
                ScoutState.CantConnect(scout)
            } else if (inputs.nowMs - since < CONNECT_GRACE_MS) {
                ScoutState.Connecting(scout, mayBeOff = inputs.nowMs - since >= OFF_HINT_MS && mayBeOff(scout, inputs))
            } else {
                val battery = inputs.lastBatteryPercent
                ScoutState.OutOfRange(
                    scout,
                    batteryMayBeEmpty = battery != null && battery <= ScoutBattery.LOW_PERCENT,
                    storesForMs = inputs.orphanMaxMs,
                    mayBeOff = mayBeOff(scout, inputs),
                    keepsOnlyRecent = inputs.keepsOnlyRecent,
                )
            }
        }

        ScoutLinkPhase.READY -> {
            // Records no survey consumed wait on the Scout: the user saves them to a survey or discards them
            val held = inputs.heldBytes?.takeIf { !inputs.surveyConsuming }
            val catchUp = inputs.catchUp?.takeIf { held == null }
            if (inputs.finishing) {
                ScoutState.Finishing(scout, inputs.finishRemainingBytes, inputs.dataMissed)
            } else if (inputs.captureRejected) {
                // Connected but not capturing what is wanted: an outage, never a healthy Connected
                ScoutState.CantConnect(scout)
            } else if (catchUp != null) {
                ScoutState.CatchingUp(scout, catchUp.backlogRecords, catchUp.ringFillPercent, inputs.dataMissed, catchUp.remainingBytes)
            } else {
                val status = inputs.status
                ScoutState.Connected(
                    scout = scout,
                    batteryPercent = ScoutBattery.percent(status),
                    channel = status?.currentChannel ?: 0,
                    framesPerSecond = status?.rxFramesPerSec ?: 0,
                    capturing = inputs.capturing,
                    dataMissed = inputs.dataMissed,
                    holdsRecords = held != null,
                    heldBytes = held ?: 0L,
                    holdsClients = held != null && inputs.heldClients,
                )
            }
        }
    }
}

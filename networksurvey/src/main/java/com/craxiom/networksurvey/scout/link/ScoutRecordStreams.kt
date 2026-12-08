package com.craxiom.networksurvey.scout.link

import com.craxiom.networksurvey.scout.model.ScoutId
import kotlinx.coroutines.CoroutineScope

/** Saves each board's [ScoutStreamPosition], so acked delivery resumes after an app restart. */
interface ScoutStreamPositionStore {
    /** @return The saved position of the Scout [id], null when none is saved. */
    fun streamPosition(id: ScoutId): ScoutStreamPosition?

    /** Saves [position] for the Scout [id]. */
    fun saveStreamPosition(id: ScoutId, position: ScoutStreamPosition)

    /** Forgets the position of the Scout [id]. */
    fun removeStreamPosition(id: ScoutId)
}

/**
 * The [ScoutRecordStream] of every board this process talked to, keyed by Scout ID (from
 * `BoardInfo.bt_address`, as protocol.md section 8 asks), loaded from and saved to [store]. A
 * stream outlives its connections: its received ranges let the phone drop records a dropped link
 * already delivered when the board sends them again.
 *
 * Used on the Scout thread only.
 */
class ScoutRecordStreams(private val store: ScoutStreamPositionStore) {
    private val streams = HashMap<ScoutId, ScoutRecordStream>()

    /** The last position saved for each Scout, so an unchanged one is not written again. */
    private val lastSaved = HashMap<ScoutId, ScoutStreamPosition>()

    /** @return The stream of the Scout [id], from its saved position the first time. */
    fun streamFor(id: ScoutId): ScoutRecordStream =
        streams.getOrPut(id) { ScoutRecordStream(store.streamPosition(id)) }

    /** Saves the position of the Scout [id]'s stream. */
    fun save(id: ScoutId) {
        val position = streams[id]?.position() ?: return
        if (position == lastSaved[id]) return
        store.saveStreamPosition(id, position)
        lastSaved[id] = position
    }

    /** Forgets the Scout [id], for a Scout that was removed. */
    fun forget(id: ScoutId) {
        streams.remove(id)
        lastSaved.remove(id)
        store.removeStreamPosition(id)
    }
}

/**
 * What a session needs to ask for acked delivery (protocol 1.1): the per-board [streams], the
 * [scope] the acks are written in (on the Scout thread), the phone's location window, and whether
 * a survey consumes the records right now. One instance serves every session of a controller.
 */
class ScoutAckSettings(
    val streams: ScoutRecordStreams,
    val scope: CoroutineScope,
    /** How old a record can be for the phone to still place it (`Hello.location_window_s`). */
    val locationWindowS: Int,
) {
    /**
     * True while a survey runs to store the records (protocol.md section 8, "No survey, no acks").
     * Read by the sessions at every notification; set on the Scout thread.
     */
    var consuming: Boolean = false

    /** True while a capture is wanted (a survey or a live screen): with no survey, live records are acknowledged. */
    var liveViewing: Boolean = false
}

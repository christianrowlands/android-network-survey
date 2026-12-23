package com.craxiom.networksurvey.survey.engine

import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the survey session and the Mission ID rules, independent of the Android service so the
 * rules can be unit tested.
 *
 * - A **session** runs from the first destination starting until the last one stops. It carries the
 *   start time and the record counts.
 * - The **Mission ID** rolls when the first mission relevant destination starts (every destination
 *   except the community databases), stays fixed while destinations are added or removed, and is
 *   kept as the most recent value after the session ends.
 *
 * The caller supplies the activity checks. They must count destinations that are still connecting
 * (MQTT and gRPC), otherwise swapping one destination for a connecting one would end the session
 * in between and roll a second Mission ID when the connection completes.
 *
 * @param generateMissionId                Creates a new Mission ID value.
 * @param isAnySurveyActive                True while any destination (including community) runs.
 * @param isAnyMissionRelevantSurveyActive True while any mission relevant destination runs or is
 *                                         connecting.
 * @param onMissionIdChanged               Called (outside the lock) when the Mission ID rolls, is
 *                                         restored, or its session ends.
 * @param onSessionEnded                   Called (outside the lock) with the session that just ended,
 *                                         so it can be persisted.
 * @param onSessionStarted                 Called (inside the lock) when a new session starts, before
 *                                         the caller registers any listener that can emit a record.
 * @param onSessionClosed                  Called (inside the lock) when the session ends or a failed
 *                                         start clears it. With [onSessionStarted] it runs under the
 *                                         lock, so a Stop and a Start racing on two threads always
 *                                         reach these hooks in the order the sessions changed (an end
 *                                         never lands after the next start). Both must be short and
 *                                         must never call back into this tracker.
 */
class MissionSessionTracker(
    private val generateMissionId: () -> String,
    private val isAnySurveyActive: () -> Boolean,
    private val isAnyMissionRelevantSurveyActive: () -> Boolean,
    private val onMissionIdChanged: (missionId: String?, missionSessionActive: Boolean) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onSessionEnded: (LastSession) -> Unit = {},
    private val onSessionStarted: () -> Unit = {},
    private val onSessionClosed: () -> Unit = {},
) {
    private val lock = Any()

    /** The aggregate record count for the session; the stall watchdog watches it. */
    val recordCount = AtomicInteger(0)

    /** Per record type counts for the session, of every record processed. */
    val counters = SurveySessionCounters(clock)

    /**
     * Per record type counts of the records saved for the community databases this session, which
     * pass the upload filters (moved far enough, accurate enough, a complete cell identity).
     */
    val communityCounters = SurveySessionCounters(clock)

    /** The different networks and cells this session heard, and the trail of where surveys have been. */
    val finds = SurveyFinds()

    /** True once anything other than the community databases ran in this session. */
    private var sawMissionRelevant = false

    @Volatile
    private var missionId: String? = null
    private var missionSessionActive = false
    private var sessionStartTimeMs: Long? = null
    private var paused = false

    @Volatile
    private var lastSession: LastSession? = null

    /** A copy of the Mission ID state, used to undo an optimistic start. */
    data class Snapshot(val missionId: String?, val missionSessionActive: Boolean, val sawMissionRelevant: Boolean = false)

    /** @return The current Mission ID state. */
    fun snapshot(): Snapshot = synchronized(lock) { Snapshot(missionId, missionSessionActive, sawMissionRelevant) }

    /** @return When the session started, in epoch milliseconds, or null when no session is running. */
    fun sessionStartTimeMs(): Long? = synchronized(lock) { sessionStartTimeMs }

    /** @return The most recent session that ended, or null if none has. */
    fun lastSession(): LastSession? = lastSession

    /** Restores the last session persisted before the app restarted. */
    fun restoreLastSession(session: LastSession?) {
        if (lastSession == null) lastSession = session
    }

    /** @return True while at least one mission relevant destination is running. */
    fun isMissionSessionActive(): Boolean = synchronized(lock) { missionSessionActive }

    /** @return The rolled Mission ID for display, or null if none has rolled in this app session. */
    fun rolledMissionId(): String? = missionId

    /**
     * @return The Mission ID to stamp on records: the rolled value, or an empty string before the
     * first roll (only reachable when nothing but community scanning runs, which discards it).
     */
    fun missionIdForRecords(): String = missionId ?: ""

    /**
     * Called when a destination starts. Starts the session if none is running, and rolls the
     * Mission ID if [missionRelevant] and no mission session is active yet.
     *
     * Callers must call this before registering any listener that can emit a record immediately,
     * so that record cannot capture a pre-roll Mission ID.
     */
    fun onSurveyStarted(missionRelevant: Boolean) {
        val notify: Snapshot?
        synchronized(lock) {
            if (sessionStartTimeMs == null) {
                Timber.i("Starting new survey session")
                sessionStartTimeMs = clock()
                resetCounts()
                finds.trail.startSegment()
                onSessionStarted()
            }

            if (missionRelevant) sawMissionRelevant = true
            notify = if (missionRelevant && !missionSessionActive) {
                missionSessionActive = true
                missionId = generateMissionId()
                Timber.i("Rolled to a new Mission ID: %s", missionId)
                Snapshot(missionId, true)
            } else {
                null
            }
        }
        notify?.let { onMissionIdChanged(it.missionId, it.missionSessionActive) }
    }

    /**
     * Called with every published survey state. A pause ends the trail's segment: nothing is kept
     * until it is over, so what comes after it is a new stretch.
     */
    fun onPausedPublished(paused: Boolean) = synchronized(lock) {
        if (paused && !this.paused) finds.trail.startSegment()
        this.paused = paused
    }

    /**
     * Called when a destination stops. Ends the session when nothing runs anymore, and ends the
     * mission session when no mission relevant destination runs anymore.
     */
    fun onSurveyStopped() {
        val notify: Snapshot?
        val ended: LastSession?
        synchronized(lock) {
            ended = if (sessionStartTimeMs != null && !isAnySurveyActive()) {
                Timber.i("All surveys stopped, ending survey session. Total records: %d", recordCount.get())
                closeSessionLocked()
            } else {
                null
            }

            notify = if (missionSessionActive && !isAnyMissionRelevantSurveyActive()) {
                missionSessionActive = false
                Timber.i("Mission session ended. Most recent Mission ID: %s", missionId)
                Snapshot(missionId, false)
            } else {
                null
            }
        }
        ended?.let(onSessionEnded)
        notify?.let { onMissionIdChanged(it.missionId, it.missionSessionActive) }
    }

    /**
     * Ends the session and the mission session immediately, even if a destination is still
     * finishing an asynchronous stop (gRPC). Used by Stop, so a Start right after it always rolls a
     * fresh Mission ID instead of continuing the old one.
     */
    fun endSession() {
        val notify: Snapshot?
        val ended: LastSession?
        synchronized(lock) {
            ended = if (sessionStartTimeMs != null) closeSessionLocked() else null
            notify = if (missionSessionActive) {
                missionSessionActive = false
                Timber.i("Survey stopped. Most recent Mission ID: %s", missionId)
                Snapshot(missionId, false)
            } else {
                null
            }
        }
        ended?.let(onSessionEnded)
        notify?.let { onMissionIdChanged(it.missionId, it.missionSessionActive) }
    }

    /**
     * Undoes an optimistic [onSurveyStarted] whose start then failed, restoring the Mission ID that
     * was in place before (so a failed start never leaves behind a rolled ID no record carries).
     *
     * @param before The state captured with [snapshot] before the optimistic start.
     */
    fun undoOptimisticStart(before: Snapshot) {
        val notify: Snapshot?
        synchronized(lock) {
            // The start that failed never ran, so it doesn't count toward the session's records
            sawMissionRelevant = before.sawMissionRelevant
            notify = if (!before.missionSessionActive && missionSessionActive) {
                missionSessionActive = false
                missionId = before.missionId
                Snapshot(missionId, false)
            } else {
                null
            }

            if (!isAnySurveyActive()) {
                val hadSession = sessionStartTimeMs != null
                sessionStartTimeMs = null
                resetCounts()
                if (hadSession) onSessionClosed()
            }
        }
        notify?.let { onMissionIdChanged(it.missionId, it.missionSessionActive) }
    }

    /**
     * Records the running session as the last one, then clears it. A failed optimistic start is not
     * a session anyone ran, so [undoOptimisticStart] clears without calling this.
     *
     * A session where only the community databases ever ran (they never start a mission session)
     * reports the records saved for them, the count the Recording screen showed. Any other session
     * reports every record processed, even if it ended with only the community databases left.
     */
    private fun closeSessionLocked(): LastSession {
        val now = clock()
        val total = if (sawMissionRelevant) counters.total() else communityCounters.total()
        val ended = LastSession(now - (sessionStartTimeMs ?: now), total, now, missionId.takeIf { sawMissionRelevant })
        lastSession = ended
        sessionStartTimeMs = null
        resetCounts()
        onSessionClosed()
        return ended
    }

    private fun resetCounts() {
        recordCount.set(0)
        counters.reset()
        communityCounters.reset()
        finds.resetUniqueCounts()
        sawMissionRelevant = false
    }
}

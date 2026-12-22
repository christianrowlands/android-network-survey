package com.craxiom.networksurvey.services.controller

import androidx.annotation.VisibleForTesting
import com.craxiom.messaging.WifiClientRecord
import com.craxiom.messaging.WifiProbeRequestRecord
import com.craxiom.networksurvey.board.v1.ClientObservation
import com.craxiom.networksurvey.board.v1.ProbeObservation
import com.craxiom.networksurvey.data.SsidExclusionManager
import com.craxiom.networksurvey.listeners.IWifiClientLiveListener
import com.craxiom.networksurvey.listeners.IWifiClientSurveyRecordListener
import com.craxiom.networksurvey.logging.WifiClientCsvLogger
import com.craxiom.networksurvey.logging.WifiProbeCsvLogger
import com.craxiom.networksurvey.scout.ScoutManager
import com.craxiom.networksurvey.scout.clients.ScoutClientHost
import com.craxiom.networksurvey.scout.clients.ScoutClientRecords
import com.craxiom.networksurvey.scout.clients.ScoutClientSnapshot
import com.craxiom.networksurvey.scout.clients.ScoutClientSource
import com.craxiom.networksurvey.scout.model.WifiSource
import com.craxiom.networksurvey.scout.wifi.ScoutHeard
import com.craxiom.networksurvey.scout.wifi.ScoutRecordNumbers
import com.craxiom.networksurvey.scout.wifi.ScoutSourceWatcher
import com.craxiom.networksurvey.privacy.PrivacyZoneGate
import com.craxiom.networksurvey.services.NetworkSurveyService
import com.craxiom.networksurvey.services.PrivacyZoneHold
import com.craxiom.networksurvey.services.RecordListeners
import com.craxiom.networksurvey.survey.model.RecordType
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Wi-Fi clients record type: clients and probe requests, which only an NS Scout hears.
 *
 * It owns the record listeners (the survey's sinks: log files, MQTT, gRPC) and the live listeners
 * (the client screens), the two CSV loggers, and the [ScoutClientSource]. The source runs while
 * any listener is registered and the Scout is the Wi-Fi source, the same way a Wi-Fi listener
 * starts Wi-Fi scanning; with the phone as the source nothing runs, so a phone-only user never
 * records or sends Wi-Fi clients. Records are numbered and stamped with the Mission ID here, on
 * the source's thread, and only while a sink takes them: a client screen alone takes no numbers
 * and adds nothing to the survey's record counts. A source that starts during a battery or
 * backpressure pause stays paused.
 *
 * Privacy zones: a client or probe heard inside a zone (by its own capture-time fix, or while the
 * phone is in one, or late with no place to check against the zones) reaches no sink and takes no
 * number. The client screens keep their snapshots.
 */
class WifiClientsController @JvmOverloads constructor(
    private val service: NetworkSurveyService,
    private val wifiController: WifiController,
    private val scoutManager: ScoutManager = ScoutManager.getInstance(service),
    private val clientLogger: WifiClientCsvLogger = WifiClientCsvLogger(service),
    private val probeLogger: WifiProbeCsvLogger = WifiProbeCsvLogger(service),
    private val privacyZoneHold: PrivacyZoneHold = PrivacyZoneHold(PrivacyZoneGate.getInstance(service)),
) : ScoutClientHost {
    private val lock = Any()
    private val sinks = RecordListeners<IWifiClientSurveyRecordListener>(privacyZoneHold::isHolding)
    private val liveListeners = CopyOnWriteArraySet<IWifiClientLiveListener>()
    private val loggingEnabled = AtomicBoolean(false)
    private val source = ScoutClientSource(scoutManager, this, service.primaryLocationListener)
    private val sourceWatcher = ScoutSourceWatcher(scoutManager)
    private val clientNumbers = ScoutRecordNumbers(AtomicInteger(1))
    private val probeNumbers = ScoutRecordNumbers(AtomicInteger(1))
    private val exclusionList by lazy { SsidExclusionManager(service) }

    @Volatile
    private var destroyed = false

    /** True during a battery or backpressure pause; guarded by [lock]. */
    private var paused = false

    /** Runs the delayed stop; guarded by [lock]. */
    private val stopTimer = ScheduledThreadPoolExecutor(1).apply { setRemoveOnCancelPolicy(true) }
    private var pendingStop: ScheduledFuture<*>? = null

    /** Starts following Wi-Fi source changes, so the source starts and stops with the Scout. */
    fun start() {
        sourceWatcher.start { updateSource() }
    }

    fun onDestroy() {
        synchronized(lock) {
            destroyed = true
            pendingStop?.cancel(false)
            stopTimer.shutdownNow()
            sourceWatcher.stop()
            if (source.isRunning) source.stop()
            source.destroy()
            clientLogger.onDestroy()
            probeLogger.onDestroy()
        }
    }

    /** Applies a changed log rollover size to the client and probe CSV files. */
    fun onRolloverPreferenceChanged() {
        if (destroyed) return
        clientLogger.onSharedPreferenceChanged()
        probeLogger.onSharedPreferenceChanged()
    }

    /** Applies the rollover size an organization changed to the client and probe CSV files. */
    fun onMdmPreferenceChanged() {
        if (destroyed) return
        clientLogger.onMdmPreferenceChanged()
        probeLogger.onMdmPreferenceChanged()
    }

    /** @return True while Wi-Fi clients are logged to CSV files. */
    fun isLoggingEnabled(): Boolean = loggingEnabled.get()

    /** @return True while the Scout captures Wi-Fi clients for someone. */
    fun isInUse(): Boolean = source.isRunning

    /**
     * Turns the client and probe CSV files on or off.
     *
     * @return The new logging state, or null when it could not be changed.
     */
    fun toggleLogging(enable: Boolean): Boolean? = synchronized(lock) {
        if (destroyed) return null
        if (enable == loggingEnabled.get()) return enable
        val result = if (enable) {
            if (clientLogger.enableLogging(true) && probeLogger.enableLogging(true)) {
                loggingEnabled.set(true)
                registerListener(clientLogger)
                registerListener(probeLogger)
                true
            } else {
                clientLogger.enableLogging(false)
                probeLogger.enableLogging(false)
                null
            }
        } else {
            // Unregister first: that hands the loggers the open window while they are still open
            unregisterListener(clientLogger)
            unregisterListener(probeLogger)
            clientLogger.enableLogging(false)
            probeLogger.enableLogging(false)
            loggingEnabled.set(false)
            false
        }
        service.updateServiceNotification()
        service.notifyLoggingChangedListeners()
        result
    }

    fun registerListener(listener: IWifiClientSurveyRecordListener) {
        sinks.add(listener)
        updateSource()
    }

    /** Removes [listener], giving it what the open window holds so far first. */
    fun unregisterListener(listener: IWifiClientSurveyRecordListener) {
        if (listener in sinks) source.peekPending({ handOverClients(listener, it) }, { handOverProbes(listener, it) })
        sinks.remove(listener)
        updateSource(stopAtOnce = true)
    }

    /**
     * Gives a leaving [listener] the clients the open window holds so far. Counted only when it is
     * the last sink: while others stay, the window is counted when it closes for them, but after
     * the last one leaves (a Stop) it closes with no sink, so this is its one count.
     */
    @VisibleForTesting
    internal fun handOverClients(listener: IWifiClientSurveyRecordListener, clients: List<ScoutHeard<ClientObservation>>) {
        val records = buildClients(clients, peek = true).takeIf { it.isNotEmpty() } ?: return
        val last = sinks.isOnlySink(listener)
        if (sinks.deliverTo(listener, LISTENER_NAME) { it.onWifiClientRecords(records) } && last) {
            service.onRecordsProcessed(RecordType.WIFI_CLIENTS, records.size)
        }
    }

    /** The probes of the open window for a leaving [listener], counted as [handOverClients] says. */
    @VisibleForTesting
    internal fun handOverProbes(listener: IWifiClientSurveyRecordListener, probes: List<ScoutHeard<ProbeObservation>>) {
        val records = buildProbes(probes, peek = true).takeIf { it.isNotEmpty() } ?: return
        val last = sinks.isOnlySink(listener)
        if (sinks.deliverTo(listener, LISTENER_NAME) { it.onWifiProbeRequestRecords(records) } && last) {
            service.onRecordsProcessed(RecordType.WIFI_CLIENTS, records.size)
        }
    }

    fun registerLiveListener(listener: IWifiClientLiveListener) {
        liveListeners += listener
        updateSource()
    }

    fun unregisterLiveListener(listener: IWifiClientLiveListener) {
        liveListeners -= listener
        updateSource()
    }

    /** @return True while any sink or live screen wants Wi-Fi clients. */
    fun hasListeners(): Boolean = sinks.isNotEmpty() || liveListeners.isNotEmpty()

    /** @return True while a survey sink takes Wi-Fi clients and the Scout is the Wi-Fi source. */
    fun isRecording(): Boolean = sinks.isNotEmpty() && isScoutTheWifiSource()

    /** Battery or backpressure pause: the board is told to stop, what is held goes to the sinks. */
    fun pauseScanning() {
        synchronized(lock) {
            paused = true
            if (source.isRunning) source.pause()
        }
    }

    fun resumeScanning() {
        synchronized(lock) {
            paused = false
            if (source.isRunning) source.resume()
        }
    }

    /** @return True when the Scout is paired and is the Wi-Fi source, so Wi-Fi clients can be recorded. */
    fun isScoutTheWifiSource(): Boolean =
        scoutManager.pairedScout.value != null && scoutManager.wifiSource.value == WifiSource.SCOUT

    private fun updateSource(stopAtOnce: Boolean = false) {
        synchronized(lock) { updateSourceLocked(stopAtOnce) }
    }

    /**
     * Starts the source when it is wanted, and stops it [STOP_GRACE_MS] after it no longer is, so
     * moving from one client screen to the next (the old one leaves before the new one arrives)
     * neither restarts the board's capture nor forgets what the live screens know.
     *
     * When a survey's sink was the last to leave ([stopAtOnce]) the source stops at once: no screen
     * is on its way, and a capture still running after the survey drained the Scout would start the
     * board again for records no survey stores, which the board then holds for the next survey.
     */
    private fun updateSourceLocked(stopAtOnce: Boolean = false) {
        if (destroyed) return
        val wanted = hasListeners() && isScoutTheWifiSource()
        if (wanted) {
            pendingStop?.cancel(false)
            pendingStop = null
            if (!source.isRunning) {
                source.start()
                if (paused) source.pause()
                Timber.i("Wi-Fi clients capture started")
                service.updateLocationListener()
            }
        } else if (source.isRunning && stopAtOnce) {
            pendingStop?.cancel(false)
            stopIfUnwanted()
        } else if (source.isRunning && pendingStop == null) {
            pendingStop = stopTimer.schedule(::stopIfUnwanted, STOP_GRACE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun stopIfUnwanted() {
        synchronized(lock) {
            pendingStop = null
            if (destroyed || !source.isRunning || (hasListeners() && isScoutTheWifiSource())) return
            source.stop()
            Timber.i("Wi-Fi clients capture stopped")
            service.updateLocationListener()
        }
    }

    // ScoutClientHost, called on the Scout Wi-Fi clients thread.

    override fun scanRateMs(): Int = wifiController.scanRateMs

    override fun hasLiveViews(): Boolean = liveListeners.isNotEmpty()

    /**
     * A client screen gets a snapshot at least every [LIVE_SNAPSHOT_INTERVAL_MS], or faster when an
     * open Wi-Fi screen asks for it. (Without a Wi-Fi live view the Wi-Fi interval is unbounded, and a
     * Client details page alone would otherwise get only one snapshot.)
     */
    override fun liveViewIntervalMs(): Int = minOf(wifiController.liveViewIntervalMs, LIVE_SNAPSHOT_INTERVAL_MS)

    override fun surveyStartMs(): Long? = service.surveySessionStartTimeMs

    override fun hasSurveySinks(): Boolean = sinks.hasSinks()

    override fun isExcludedSsid(ssid: String): Boolean = exclusionList.isExcluded(ssid)

    override fun onScoutClients(clients: List<ScoutHeard<ClientObservation>>) {
        if (sinks.isEmpty()) return
        val records = buildClients(clients)
        if (records.isEmpty()) return
        if (sinks.deliver(LISTENER_NAME) { it.onWifiClientRecords(records) }) {
            service.onRecordsProcessed(RecordType.WIFI_CLIENTS, records.size)
        }
    }

    override fun onScoutProbes(probes: List<ScoutHeard<ProbeObservation>>) {
        if (sinks.isEmpty()) return
        val records = buildProbes(probes)
        if (records.isEmpty()) return
        if (sinks.deliver(LISTENER_NAME) { it.onWifiProbeRequestRecords(records) }) {
            service.onRecordsProcessed(RecordType.WIFI_CLIENTS, records.size)
        }
    }

    override fun onScoutClientSnapshot(snapshot: ScoutClientSnapshot) {
        liveListeners.forEach { listener ->
            try {
                listener.onWifiClientSnapshot(snapshot)
            } catch (e: Exception) {
                Timber.e(e, "Unable to notify a live Wi-Fi client view")
            }
        }
    }

    /**
     * Builds the records of the clients heard outside every privacy zone.
     *
     * @param peek True for a leaving sink's early copy of the open window (same numbers as at close).
     */
    private fun buildClients(clients: List<ScoutHeard<ClientObservation>>, peek: Boolean = false): List<WifiClientRecord> {
        val missionId = service.missionIdForRecords
        return clients.filterNot { privacyZoneHold.holdsFix(it.fix, it.late) }
            .mapNotNull { ScoutClientRecords.client(it, service.surveyDeviceId, missionId, clientNumbers.next(it.slot, peek)) }
    }

    /**
     * Builds the records of the probes heard outside every privacy zone.
     *
     * @param peek True for a leaving sink's early copy of the open window (same numbers as at close).
     */
    private fun buildProbes(probes: List<ScoutHeard<ProbeObservation>>, peek: Boolean = false): List<WifiProbeRequestRecord> {
        val missionId = service.missionIdForRecords
        return probes.filterNot { privacyZoneHold.holdsFix(it.fix, it.late) }
            .mapNotNull { ScoutClientRecords.probe(it, service.surveyDeviceId, missionId, probeNumbers.next(it.slot, peek)) }
    }

    private companion object {
        /** Names the sinks in the log when one throws. */
        const val LISTENER_NAME = "Wi-Fi client record listener"

        /** The slowest the client screens are refreshed, the same 5 s as a live Wi-Fi screen. */
        const val LIVE_SNAPSHOT_INTERVAL_MS = 5_000

        /** How long the capture keeps running after the last client screen left. */
        const val STOP_GRACE_MS = 3_000L
    }
}

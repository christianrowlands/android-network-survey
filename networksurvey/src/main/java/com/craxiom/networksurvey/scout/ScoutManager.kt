package com.craxiom.networksurvey.scout

import android.content.Context
import com.craxiom.networksurvey.BuildConfig
import com.craxiom.networksurvey.scout.firmware.FirmwareInstaller
import com.craxiom.networksurvey.scout.firmware.ScoutFirmwareUpdater
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutClock
import com.craxiom.networksurvey.scout.link.ScoutLinkException
import com.craxiom.networksurvey.scout.link.ScoutNearbyScanner
import com.craxiom.networksurvey.scout.link.ScoutSighting
import com.craxiom.networksurvey.scout.link.ScoutTransport
import com.craxiom.networksurvey.scout.model.NearbyScout
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutLinkDetails
import com.craxiom.networksurvey.scout.model.ScoutPairingState
import com.craxiom.networksurvey.scout.model.ScoutRecordListener
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.scout.model.WifiSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.IdentityHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The process-wide owner of the NS Scout: the paired Scout and the Wi-Fi source (both persisted),
 * the link (connected only while something needs it), pairing, and one [state] that every surface
 * shows. Keyed by Scout ID throughout; today one Scout is paired at a time.
 *
 * Who owns the link: [requestLink] keeps the Scout connected for status (a visible Scout screen),
 * [requestCapture] also makes it capture (a survey or a live Wi-Fi screen, and only while the
 * Scout is the Wi-Fi source). Each owner releases with [release]; with no owner left the board is
 * told to Stop and the link closes. Reconnects with backoff run only while an owner remains.
 *
 * Public methods may be called from any thread; the work runs on the dedicated Scout thread,
 * which also decodes the link and calls [ScoutRecordListener]s.
 */
class ScoutManager internal constructor(
    private val store: ScoutStore,
    private val environment: ScoutEnvironment,
    dispatcher: CoroutineDispatcher,
    transportFactory: () -> ScoutTransport,
    private val scannerFactory: (onSightings: (List<ScoutSighting>) -> Unit, onFailed: (Int) -> Unit) -> ScoutNearbyScanner,
    private val clock: ScoutClock = ScoutClock.SYSTEM,
    appVersion: String = BuildConfig.VERSION_NAME,
    /** Parent of the manager's coroutines; tests pass one they can cancel. The app's never ends. */
    parentJob: Job? = null,
) {
    private val scope = CoroutineScope(
        SupervisorJob(parentJob) + dispatcher + CoroutineExceptionHandler { _, error ->
            // A Scout failure must never take the app down; the link reconnects or shows its state.
            Timber.e(error, "Unexpected NS Scout failure")
        },
    )
    private val linkState = ScoutLinkState(clock)
    private val listeners = CopyOnWriteArraySet<ScoutRecordListener>()
    private val statusOwners = IdentityHashMap<Any, Unit>()
    private val captureOwners = IdentityHashMap<Any, ScoutCapture>()
    private val controller: ScoutLinkController = ScoutLinkController(
        scope, transportFactory, appVersion, clock,
        linkState.events(::onLinkEvent, listeners, { mutablePairedScout.value?.scoutId }, { firmwareLinks.onAck(it) }),
        streamPositions = store,
    )
    private val firmwareLinks: ScoutFirmwareLinks = ScoutFirmwareLinks { controller.dropLink() }
    private val finish = ScoutSurveyFinish(scope, controller::setConsuming, controller::flushAcks, controller::skipBacklog, onEnded = { reconcile() })

    /** True while a firmware update holds the Scout: linked, never capturing. */
    private var updatingFirmware = false
    private val nearbyScan = ScoutNearbyScan(scannerFactory) { mutablePairedScout.value }

    /** True once [start] ran: before that nothing runs on the Scout thread and nothing watches Bluetooth. */
    private val started = AtomicBoolean(false)
    private var pairingJob: Job? = null
    private val linger = ScoutLinkLinger(scope)
    private var graceJob: Job? = null

    private val mutableState = MutableStateFlow<ScoutState>(ScoutState.NotPaired)
    private val mutablePairedScout = MutableStateFlow(store.pairedScout())
    private val mutableWifiSource = MutableStateFlow(initialSource())
    private val mutablePairing = MutableStateFlow<ScoutPairingState>(ScoutPairingState.Idle)

    /** The one Scout status for every surface. */
    val state: StateFlow<ScoutState> = mutableState.asStateFlow()

    /** The paired Scout, null when none is. */
    val pairedScout: StateFlow<PairedScout?> = mutablePairedScout.asStateFlow()

    /** Where Wi-Fi comes from. Always [WifiSource.PHONE] without a paired Scout. */
    val wifiSource: StateFlow<WifiSource> = mutableWifiSource.asStateFlow()

    /** Details for the Scout page. */
    val linkDetails: StateFlow<ScoutLinkDetails> get() = linkState.details

    /** Scouts the pairing scan hears, strongest first. */
    val nearbyScouts: StateFlow<List<NearbyScout>> get() = nearbyScan.scouts

    /** True while the pairing scan runs. */
    val nearbyScanActive: StateFlow<Boolean> get() = nearbyScan.active

    /** The "Add a Scout" pairing. */
    val pairing: StateFlow<ScoutPairingState> = mutablePairing.asStateFlow()

    /**
     * Installs firmware on the paired Scout over Bluetooth. While it runs the Scout stays linked,
     * never captures and reads "Updating firmware"; callers refuse to start one while recording.
     */
    val firmwareUpdater = ScoutFirmwareUpdater(
        scope,
        hold = { held ->
            post {
                updatingFirmware = held
                reconcile()
            }
        },
        installerFactory = { pkg -> FirmwareInstaller(firmwareLinks, pkg, appVersion) },
    )

    init {
        if (mutablePairedScout.value != null) start()
    }

    /** True once the manager started working (a Scout is paired or one was asked for). */
    internal val isStarted: Boolean get() = started.get()

    /** Receives the paired Scout's records, raw frames and status on the Scout thread. */
    fun addRecordListener(listener: ScoutRecordListener) {
        listeners.add(listener)
    }

    fun removeRecordListener(listener: ScoutRecordListener) {
        listeners.remove(listener)
    }

    /** Keeps the Scout connected for status while [owner] needs it (a visible Scout screen). */
    fun requestLink(owner: Any) = startAndPost {
        statusOwners[owner] = Unit
        reconcile()
    }

    /**
     * Connect: tries to reach a Scout that turned itself off ([ScoutState.TurnedOff]) again, for
     * the user who turned it back on. A no-op otherwise.
     */
    fun reconnect() = postIfStarted {
        if (!linkState.turnedOff) return@postIfStarted
        linkState.clearTurnedOff()
        reconcile()
    }

    /**
     * Makes the Scout capture [capture] while [owner] needs it (a survey or a live Wi-Fi screen).
     * Captures from several owners are merged. Calling again replaces this owner's capture.
     */
    fun requestCapture(owner: Any, capture: ScoutCapture) = startAndPost {
        if (captureOwners.isEmpty()) {
            linkState.startCapture()
            finish.onCaptureStart()
            // A new survey or Wi-Fi screen wants it: try a Scout that turned itself off, as the user
            // may have turned it back on; once it reads Connecting for a while it says it may be off
            linkState.clearTurnedOff()
        }
        captureOwners[owner] = capture
        reconcile()
    }

    /** Ends what [owner] asked for. The board is told to Stop when no capture owner is left. */
    fun release(owner: Any) = postIfStarted {
        statusOwners.remove(owner)
        captureOwners.remove(owner)
        finish.setConsumer(owner, consuming = false)
        reconcile()
    }

    /** Says whether [owner] has a survey that stores its records; only then are they acknowledged. */
    fun setConsuming(owner: Any, consuming: Boolean) = postIfStarted {
        // A late report from an owner that already let go must not count
        finish.setConsumer(owner, consuming && captureOwners.containsKey(owner))
        reconcile()
    }

    /**
     * Before a survey closes, with acked delivery: Stops the board and waits while it sends what
     * it still stores ([ScoutSurveyFinish]). @return Completes when the survey may close.
     */
    fun finishSurvey(): CompletableFuture<Unit> {
        val done = CompletableFuture<Unit>()
        if (!started.get()) return done.also { it.complete(Unit) }
        post {
            val drain = finish.consuming && scoutCaptureWanted() && !finish.active &&
                linkState.phase == ScoutLinkPhase.READY && linkState.ackedDelivery
            if (drain) finish.begin(done).also { reconcile() } else done.complete(Unit)
        }
        return done
    }

    /** Skip: the stopping survey stops waiting, and what the Scout still stores is discarded. */
    fun skipFinishing() = postIfStarted { finish.skip() }

    /** Discard: with no survey running, frees what the Scout holds for the next one ([ScoutState.Connected.holdsRecords]). */
    fun discardHeldRecords() = postIfStarted {
        if (finish.consuming || finish.active) return@postIfStarted
        scope.launch {
            controller.skipBacklog()
            linkState.onDiscarded()
            publish()
        }
    }

    /**
     * Chooses where Wi-Fi comes from. [WifiSource.SCOUT] needs a paired Scout. Callers keep the
     * source locked while recording (the Wi-Fi controller rejects a switch).
     */
    fun setWifiSource(source: WifiSource) = postIfStarted {
        if (source == WifiSource.SCOUT && mutablePairedScout.value == null) return@postIfStarted
        store.setWifiSource(source)
        mutableWifiSource.value = source
        reconcile()
    }

    /**
     * Forgets the paired Scout: stops it, closes the link and makes the phone the Wi-Fi source.
     * Android keeps its bond (`removeBond` is hidden); the UI points to Bluetooth settings.
     */
    fun removePairedScout() = postIfStarted { forgetPairedScout() }

    /**
     * Erases every pairing on the paired Scout (ForgetBonds, for giving it away) and then forgets it
     * here, as [removePairedScout] does. Needs the link up. [onResult] gets true once the Scout
     * confirmed, on the Scout thread.
     */
    fun erasePairingsOnScout(onResult: (Boolean) -> Unit) = post {
        if (mutablePairedScout.value == null || linkState.phase != ScoutLinkPhase.READY) {
            onResult(false)
            return@post
        }
        scope.launch {
            val erased = controller.forgetBonds()
            if (erased) forgetPairedScout()
            onResult(erased)
        }
    }

    private fun forgetPairedScout() {
        val scout = mutablePairedScout.value ?: return
        firmwareUpdater.reset()
        finish.cancel()
        controller.disconnect()
        store.remove(scout.scoutId)
        controller.forgetStream(scout.scoutId)
        store.setWifiSource(WifiSource.PHONE)
        mutablePairedScout.value = null
        mutableWifiSource.value = WifiSource.PHONE
        mutablePairing.value = ScoutPairingState.Idle
        linkState.forgetScout()
        reconcile()
    }

    /** Starts the pairing scan (it needs BLUETOOTH_SCAN and Bluetooth on); [stopNearbyScan] ends it. */
    fun startNearbyScan() = startAndPost { nearbyScan.start() }
    fun stopNearbyScan() = postIfStarted { nearbyScan.stop() }

    /**
     * Pairs with [nearby] (Android shows its prompt) and makes it the paired Scout and the Wi-Fi
     * source, replacing any other. The result arrives in [pairing].
     */
    fun pair(nearby: NearbyScout) = startAndPost {
        if (pairingJob?.isActive == true) return@startAndPost
        nearbyScan.stop()
        mutablePairing.value = ScoutPairingState.Pairing(nearby.name)
        pairingJob = scope.launch {
            try {
                val info = controller.pair(nearby.address)
                val scout = PairedScout.from(nearby.address, info.info, clock.wallMs())
                firmwareUpdater.reset()
                store.replacePairedScout(scout)
                store.setWifiSource(WifiSource.SCOUT)
                mutablePairedScout.value = scout
                mutableWifiSource.value = WifiSource.SCOUT
                linkState.clearIssue()
                mutablePairing.value = ScoutPairingState.Paired(scout)
            } catch (e: ScoutLinkException) {
                mutablePairing.value = ScoutPairingState.Failed(nearby.name, e.failure)
            } finally {
                pairingJob = null
                reconcile()
            }
        }
    }

    /** Clears a shown pairing result. */
    fun clearPairingResult() = postIfStarted {
        if (pairingJob == null) mutablePairing.value = ScoutPairingState.Idle
    }

    /** Re-reads the permission and Bluetooth state, for example after the permission was granted. */
    fun refreshEnvironment() = postIfStarted { reconcile() }

    /**
     * Starts the Bluetooth receiver and the first reconcile when first needed (a paired Scout, the
     * pairing scan, a pairing, a link or a capture), so a phone that never pairs a Scout has neither.
     */
    private fun start() {
        if (!started.compareAndSet(false, true)) return
        environment.watchBluetooth { post { reconcile() } }
        post { reconcile() }
    }

    private fun startAndPost(block: () -> Unit) = start().also { post(block) }

    /** Runs [block] once started; before that there is no Scout, no owner and nothing to change. */
    private fun postIfStarted(block: () -> Unit) {
        if (started.get()) post(block)
    }

    private fun post(block: () -> Unit) {
        scope.launch { block() }
    }

    private fun initialSource(): WifiSource =
        if (store.pairedScout() == null) WifiSource.PHONE else store.wifiSource()

    private fun scoutCaptureWanted(): Boolean =
        captureOwners.isNotEmpty() && mutableWifiSource.value == WifiSource.SCOUT

    /** Connects or disconnects and sets the capture to match what is wanted now, then republishes. */
    private fun reconcile() {
        if (pairingJob == null) {
            val scout = mutablePairedScout.value
            // A Scout that turned itself off stopped advertising. While a survey or Wi-Fi screen wants
            // it, the attempts go on with the backoff, as for one out of range, so it comes back by
            // itself once turned on; otherwise only Connect or a new survey tries again
            val reachable = scout != null && environment.isBluetoothOn() && environment.hasConnectPermission() &&
                linkState.issue == null && (!linkState.turnedOff || scoutCaptureWanted())
            val owned = statusOwners.isNotEmpty() || scoutCaptureWanted() || updatingFirmware
            val capture = scoutCaptureWanted() && !updatingFirmware && !finish.holdsBoardStopped
            controller.setCapture(if (capture) captureOwners.values.reduce(ScoutCapture::merge) else null)
            when {
                reachable && owned -> linger.cancel().also { controller.connect(scout!!.address) }
                // The last owner just left: keep the link a moment for the next screen (UX review 8)
                reachable && linkState.phase != ScoutLinkPhase.IDLE -> linger.letGoLater { if (pairingJob == null) controller.disconnect().also { publish() } }
                else -> linger.cancel().also { controller.disconnect() }
            }
        }
        publish()
    }

    private fun onLinkEvent(event: ScoutLinkState.Event) {
        when (event) {
            is ScoutLinkState.Event.Ready -> mutablePairedScout.value?.let { scout ->
                val updated = scout.updatedWith(event.info.info)
                if (updated != scout) {
                    store.update(updated)
                    mutablePairedScout.value = updated
                }
            }

            is ScoutLinkState.Event.Stream -> finish.onUpdate(event.update)
            ScoutLinkState.Event.Changed -> Unit

            // It already stopped its survey and its advertising: let go at once, before the drop that
            // follows starts a reconnect. What it still held is gone, so a stopping survey closes now.
            ScoutLinkState.Event.TurnedOff -> {
                linger.cancel()
                controller.disconnect(stopBoard = false)
                finish.cancel()
                reconcile()
                return
            }
        }
        publish()
    }

    private fun publish() {
        val inputs = linkState.inputs(
            scout = mutablePairedScout.value,
            source = mutableWifiSource.value,
            hasPermission = environment.hasConnectPermission(),
            bluetoothOn = environment.isBluetoothOn(),
            capturing = controller.capturing,
        ).copy(
            updatingFirmware = updatingFirmware,
            finishing = finish.active,
            finishRemainingBytes = finish.remainingBytes,
            surveyConsuming = finish.consuming,
        )
        mutableState.value = ScoutStateMapper.map(inputs)
        firmwareLinks.update(controller.activeSession, linkState.phase == ScoutLinkPhase.READY, FirmwareLinkBlock.of(inputs))
        graceJob?.cancel()
        graceJob = ScoutStateMapper.nextChangeAtMs(inputs)?.let { end ->
            scope.launch {
                delay(end - inputs.nowMs)
                publish()
            }
        }
    }

    companion object {
        @Volatile
        private var instance: ScoutManager? = null

        /** @return The process-wide manager, created on first use with its own Scout thread. */
        @JvmStatic
        fun getInstance(context: Context): ScoutManager = instance ?: synchronized(this) {
            instance ?: createScoutManager(context.applicationContext).also { instance = it }
        }

        /**
         * Makes [manager] the process-wide manager if none was created yet, for the debug-only fake
         * Scout (`ScoutDebugActivity`). @return False when a manager already exists.
         */
        internal fun installIfAbsent(manager: ScoutManager): Boolean = synchronized(this) {
            if (instance != null) return false
            instance = manager
            true
        }
    }
}

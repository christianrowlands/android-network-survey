package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.scout.link.ScoutNearbyScanner
import com.craxiom.networksurvey.scout.link.ScoutSighting
import com.craxiom.networksurvey.scout.model.NearbyScout
import com.craxiom.networksurvey.scout.model.PairedScout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The "Add a Scout" pairing scan for [ScoutManager]: the Scouts it hears, strongest first, and
 * whether it runs. The scanner is created on first use. Used on the Scout thread.
 *
 * @param pairedScout The paired Scout, so its row reads as paired.
 */
internal class ScoutNearbyScan(
    scannerFactory: (onSightings: (List<ScoutSighting>) -> Unit, onFailed: (Int) -> Unit) -> ScoutNearbyScanner,
    private val pairedScout: () -> PairedScout?,
) {
    private val mutableNearby = MutableStateFlow<List<NearbyScout>>(emptyList())
    private val mutableActive = MutableStateFlow(false)
    private val scanner by lazy { scannerFactory(::onSightings) { mutableActive.value = false } }

    /** Scouts the pairing scan hears, strongest first. */
    val scouts: StateFlow<List<NearbyScout>> = mutableNearby.asStateFlow()

    /** True while the pairing scan runs. */
    val active: StateFlow<Boolean> = mutableActive.asStateFlow()

    /** Starts the scan (it needs BLUETOOTH_SCAN and Bluetooth on). */
    fun start() {
        mutableActive.value = scanner.start()
    }

    fun stop() {
        scanner.stop()
        mutableActive.value = false
    }

    /**
     * Publishes what the scan heard. A paired Scout advertising no bond only changes its row:
     * anyone can send that advertisement, so Pairing lost comes from the link's own key failures.
     */
    private fun onSightings(heard: List<ScoutSighting>) {
        val paired = pairedScout()
        mutableNearby.value = heard.map { NearbyScout.from(it, paired) }
    }
}

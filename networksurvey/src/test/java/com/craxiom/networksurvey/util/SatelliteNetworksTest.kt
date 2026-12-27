package com.craxiom.networksurvey.util

import android.content.Context
import android.os.PersistableBundle
import android.telephony.AccessNetworkConstants
import android.telephony.CarrierConfigManager
import android.telephony.NetworkRegistrationInfo
import android.telephony.ServiceState
import android.telephony.TelephonyManager
import com.craxiom.networksurvey.util.TelephonyStateUtils.RegistrationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the app says "satellite", and which cells it treats as one. */
@RunWith(RobolectricTestRunner::class)
class SatelliteNetworksTest {

    private fun row(
        nonTerrestrial: Boolean,
        registered: Boolean = true,
        plmn: String? = "310830",
        transport: Int = AccessNetworkConstants.TRANSPORT_TYPE_WWAN,
    ) = RegistrationRow(
        NetworkRegistrationInfo.DOMAIN_PS, transport, registered, TelephonyManager.NETWORK_TYPE_LTE, plmn, nonTerrestrial,
    )

    /** [nonTerrestrial] is null for an Android version without the satellite flag. */
    private fun serviceState(nonTerrestrial: Boolean?, registered: Boolean): ServiceState {
        val info = mock(NetworkRegistrationInfo::class.java)
        `when`(info.domain).thenReturn(NetworkRegistrationInfo.DOMAIN_PS)
        `when`(info.transportType).thenReturn(AccessNetworkConstants.TRANSPORT_TYPE_WWAN)
        `when`(info.accessNetworkTechnology).thenReturn(TelephonyManager.NETWORK_TYPE_LTE)
        `when`(info.isNetworkRegistered).thenReturn(registered)
        nonTerrestrial?.let { `when`(info.isNonTerrestrialNetwork).thenReturn(it) }
        val state = mock(ServiceState::class.java)
        `when`(state.networkRegistrationInfoList).thenReturn(listOf(info))
        return state
    }

    /** A phone whose SIM carrier publishes [config]. */
    private fun carrierCodes(config: PersistableBundle): Set<String>? {
        val configManager = mock(CarrierConfigManager::class.java)
        `when`(configManager.getConfigForSubId(anyInt(), anyString(), anyString())).thenReturn(config)
        val context = mock(Context::class.java)
        `when`(context.getSystemService(CarrierConfigManager::class.java)).thenReturn(configManager)
        return SatelliteNetworks.readCarrierCodes(context, mock(TelephonyManager::class.java))
    }

    private fun config(applied: Boolean, vararg plmns: String) = PersistableBundle().apply {
        putBoolean(CarrierConfigManager.KEY_CARRIER_CONFIG_APPLIED_BOOL, applied)
        putPersistableBundle(
            CarrierConfigManager.KEY_CARRIER_SUPPORTED_SATELLITE_SERVICES_PER_PROVIDER_BUNDLE,
            PersistableBundle().apply { plmns.forEach { putIntArray(it, intArrayOf(3)) } },
        )
    }

    @Test
    fun connected_needsTheFlagAndServiceOnTheSameCellularRow() {
        assertTrue(SatelliteNetworks.isConnected(listOf(row(nonTerrestrial = true))))
        assertFalse(SatelliteNetworks.isConnected(listOf(row(nonTerrestrial = false))))
        assertFalse(SatelliteNetworks.isConnected(listOf(row(nonTerrestrial = true, registered = false), row(nonTerrestrial = false))))
        assertFalse(SatelliteNetworks.isConnected(listOf(row(nonTerrestrial = true, transport = AccessNetworkConstants.TRANSPORT_TYPE_WLAN))))
        assertFalse(SatelliteNetworks.isConnected(null as List<RegistrationRow>?))
    }

    @Test
    fun connected_readsTheServiceState() {
        assertTrue(SatelliteNetworks.isConnected(serviceState(nonTerrestrial = true, registered = true)))
        // What Android 17 reports after the phone loses the satellite
        assertFalse(SatelliteNetworks.isConnected(serviceState(nonTerrestrial = true, registered = false)))
        assertFalse(SatelliteNetworks.isConnected(serviceState(nonTerrestrial = false, registered = true)))
    }

    // Android 14 has no satellite flag, and asking for it would crash, so this needs that level
    @Test
    @Config(sdk = [34])
    fun connected_isNeverClaimedBelowAndroid15() {
        assertFalse(SatelliteNetworks.isConnected(serviceState(nonTerrestrial = null, registered = true)))
    }

    @Test
    fun networkCodes_joinTheCarriersListAndWhatAndroidFlags() {
        val rows = listOf(
            row(nonTerrestrial = true, registered = false, plmn = "50501"),
            row(nonTerrestrial = false, plmn = "310260"),
            row(nonTerrestrial = true, plmn = null),
        )

        assertEquals(setOf("310830", "50501"), SatelliteNetworks.networkCodes(rows, setOf("310830")))
        assertEquals(emptySet<String>(), SatelliteNetworks.networkCodes(null, emptySet()))
    }

    @Test
    fun aCell_isMatchedByItsNetworkCode() {
        val codes = setOf("310830")

        assertTrue(SatelliteNetworks.isSatelliteNetwork("310-830", codes))
        assertFalse(SatelliteNetworks.isSatelliteNetwork("310-260", codes))
        assertFalse(SatelliteNetworks.isSatelliteNetwork("", codes))
        assertFalse(SatelliteNetworks.isSatelliteNetwork("310-830", emptySet()))
    }

    @Test
    fun carrierCodes_areTheNetworksTheCarrierLists() {
        assertEquals(setOf("310830", "312190"), carrierCodes(config(applied = true, "310830", "312190")))
        assertEquals(emptySet<String>(), carrierCodes(config(applied = true)))
    }

    @Test
    fun carrierCodes_areUnknownUntilTheCarriersSettingsLoad() {
        assertNull(carrierCodes(config(applied = false, "310830")))
    }
}

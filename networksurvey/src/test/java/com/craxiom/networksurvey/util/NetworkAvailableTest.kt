package com.craxiom.networksurvey.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner

/** [NsUtils.isNetworkAvailable], which decides whether an upload may start. */
@RunWith(RobolectricTestRunner::class)
class NetworkAvailableTest {

    private fun availableOver(transport: Int): Boolean {
        val network = mock(Network::class.java)
        val capabilities = mock(NetworkCapabilities::class.java)
        `when`(capabilities.hasTransport(transport)).thenReturn(true)
        val connectivity = mock(ConnectivityManager::class.java)
        `when`(connectivity.activeNetwork).thenReturn(network)
        `when`(connectivity.getNetworkCapabilities(network)).thenReturn(capabilities)
        val context = mock(Context::class.java)
        `when`(context.getSystemService(Context.CONNECTIVITY_SERVICE)).thenReturn(connectivity)
        return NsUtils.isNetworkAvailable(context)
    }

    @Test
    fun aSatelliteConnection_countsAsANetwork() {
        assertEquals(true, availableOver(NetworkCapabilities.TRANSPORT_SATELLITE))
    }

    @Test
    fun theOtherTransports_areUnchanged() {
        assertEquals(true, availableOver(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertEquals(true, availableOver(NetworkCapabilities.TRANSPORT_WIFI))
        assertEquals(false, availableOver(NetworkCapabilities.TRANSPORT_BLUETOOTH))
    }
}

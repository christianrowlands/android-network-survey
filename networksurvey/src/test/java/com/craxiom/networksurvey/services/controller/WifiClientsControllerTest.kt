package com.craxiom.networksurvey.services.controller

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.craxiom.messaging.WifiClientRecord
import com.craxiom.messaging.WifiProbeRequestRecord
import com.craxiom.networksurvey.data.SsidExclusionManager
import com.craxiom.networksurvey.listeners.IWifiClientLiveListener
import com.craxiom.networksurvey.listeners.IWifiClientSurveyRecordListener
import com.craxiom.networksurvey.privacy.PrivacyZoneRulesTest.Companion.north
import com.craxiom.networksurvey.privacy.PrivacyZoneTestGate
import com.craxiom.networksurvey.privacy.PrivacyZoneTestGate.Companion.HOME
import com.craxiom.networksurvey.scout.ScoutManager
import com.craxiom.networksurvey.scout.clients.ScoutClientTestData
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutLinkDetails
import com.craxiom.networksurvey.scout.model.WifiSource
import com.craxiom.networksurvey.scout.wifi.PhoneFix
import com.craxiom.networksurvey.scout.wifi.ScoutHeard
import com.craxiom.networksurvey.services.NetworkSurveyService
import com.craxiom.networksurvey.services.PrivacyZoneHold
import com.craxiom.networksurvey.survey.model.RecordType
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

/**
 * What the controller does with a closed window: nothing without a sink (no record numbers, no
 * counts), and a source that starts during a pause stays paused until the resume. It also reads
 * the user's SSID exclusion list for the pipeline. A survey's sink that leaves last stops the
 * capture at once; a client screen that leaves last keeps it a moment for the next screen.
 */
@RunWith(RobolectricTestRunner::class)
class WifiClientsControllerTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val service = mock<NetworkSurveyService>()
    private val manager = mock<ScoutManager>()
    private val zones = PrivacyZoneTestGate()
    private val wifiSource = MutableStateFlow(WifiSource.PHONE)
    private val clientRecords = ArrayList<WifiClientRecord>()
    private val probeRecords = ArrayList<WifiProbeRequestRecord>()
    private val sink = object : IWifiClientSurveyRecordListener {
        override fun onWifiClientRecords(clientRecords: List<WifiClientRecord>) {
            this@WifiClientsControllerTest.clientRecords += clientRecords
        }

        override fun onWifiProbeRequestRecords(probeRecords: List<WifiProbeRequestRecord>) {
            this@WifiClientsControllerTest.probeRecords += probeRecords
        }
    }
    private lateinit var controller: WifiClientsController

    @Before
    fun setUp() {
        whenever(service.getSharedPreferences(anyOrNull(), any()))
            .thenAnswer { app.getSharedPreferences(it.getArgument<String>(0), it.getArgument(1)) }
        whenever(service.surveyDeviceId).thenReturn("8C2E1F7A")
        whenever(service.missionIdForRecords).thenReturn("")
        whenever(manager.pairedScout).thenReturn(MutableStateFlow(SCOUT))
        whenever(manager.wifiSource).thenReturn(wifiSource)
        whenever(manager.linkDetails).thenReturn(MutableStateFlow(ScoutLinkDetails()))
        controller = WifiClientsController(service, mock<WifiController>(), manager, privacyZoneHold = PrivacyZoneHold(zones.gate))
    }

    @After
    fun tearDown() {
        controller.onDestroy()
    }

    private fun screen() = IWifiClientLiveListener { }

    private fun <O> heard(observation: O, fix: PhoneFix? = null) = ScoutHeard(observation, "NS-ABCD", HEARD, fix, false)

    /** A fix [meters] north of the privacy zone's center. */
    private fun fixAt(meters: Double): PhoneFix {
        val (lat, lon) = north(HOME, meters)
        return PhoneFix(HEARD, lat, lon, null, 10f, null)
    }

    @Test
    fun `a survey of other types never has the Scout's records acknowledged for it`() {
        whenever(service.surveySessionStartTimeMs).thenReturn(HEARD)
        wifiSource.value = WifiSource.SCOUT

        controller.registerLiveListener(screen())
        verify(manager).setConsuming(any(), eq(false))
        verify(manager, never()).setConsuming(any(), eq(true))

        // The survey now takes Wi-Fi clients: the next tick says so
        controller.registerListener(sink)
        verify(manager, timeout(TICK_TIMEOUT_MS)).setConsuming(any(), eq(true))
    }

    @Test
    fun `a late client with no place is held while a zone is in force`() {
        controller.registerListener(sink)
        zones.leave()

        controller.onScoutClients(listOf(ScoutHeard(ScoutClientTestData.client(1, -60, HEARD), "NS-ABCD", HEARD, null, true)))

        assertTrue(clientRecords.isEmpty())
        verify(service, never()).onRecordsProcessed(any(), any())
    }

    @Test
    fun `clients and probes heard inside a privacy zone reach no sink and are not counted`() {
        controller.registerListener(sink)
        zones.leave()

        controller.onScoutClients(listOf(heard(ScoutClientTestData.client(1, -60, HEARD), fixAt(50.0))))
        controller.onScoutProbes(listOf(heard(ScoutClientTestData.probe(1, "eduroam", -60, HEARD), fixAt(50.0))))
        assertTrue(clientRecords.isEmpty())
        assertTrue(probeRecords.isEmpty())

        // The phone in the zone holds even a client with no fix of its own
        zones.enter()
        controller.onScoutClients(listOf(heard(ScoutClientTestData.client(2, -60, HEARD))))
        assertTrue(clientRecords.isEmpty())
        verify(service, never()).onRecordsProcessed(any(), any())

        zones.leave()
        controller.onScoutClients(listOf(heard(ScoutClientTestData.client(3, -60, HEARD), fixAt(5_000.0))))
        assertEquals(1, clientRecords.size)
    }

    @Test
    fun `a window with no sink takes no record numbers and adds nothing to the counts`() {
        controller.onScoutClients(listOf(heard(ScoutClientTestData.client(1, -60, HEARD))))
        controller.onScoutProbes(listOf(heard(ScoutClientTestData.probe(1, "eduroam", -60, HEARD))))

        verify(service, never()).onRecordsProcessed(any(), any())

        controller.registerListener(sink)
        controller.onScoutClients(listOf(heard(ScoutClientTestData.client(1, -60, HEARD))))
        controller.onScoutProbes(listOf(heard(ScoutClientTestData.probe(1, "eduroam", -60, HEARD))))

        // The numbers start at 1 as if the windows before the sink never happened
        assertEquals(1, clientRecords.single().data.recordNumber)
        assertEquals(1, probeRecords.single().data.recordNumber)
        verify(service, times(2)).onRecordsProcessed(eq(RecordType.WIFI_CLIENTS), eq(1))
    }

    @Test
    fun `a source that starts during a pause stays paused until the resume`() {
        wifiSource.value = WifiSource.SCOUT
        controller.pauseScanning()
        controller.registerListener(sink)

        // Started and let go at once: the board is not left capturing
        verify(manager).requestCapture(any(), any())
        verify(manager).release(any())

        controller.resumeScanning()
        verify(manager, times(2)).requestCapture(any(), any())
        verify(manager).release(any())
    }

    @Test
    fun `a pause and resume with no source running asks the board for nothing`() {
        controller.pauseScanning()
        controller.resumeScanning()
        verify(manager, never()).requestCapture(any(), any())

        // After the resume a new source runs normally
        wifiSource.value = WifiSource.SCOUT
        controller.registerListener(sink)
        verify(manager).requestCapture(any(), any())
        verify(manager, never()).release(any())
    }

    @Test
    fun `the last survey sink to leave stops the capture at once`() {
        wifiSource.value = WifiSource.SCOUT
        controller.registerListener(sink)
        verify(manager).requestCapture(any(), any())

        // No grace: a capture left running after the survey's drain would restart the board
        controller.unregisterListener(sink)
        verify(manager).release(any())
        assertFalse(controller.isInUse())
    }

    @Test
    fun `a survey sink that leaves while a client screen is open keeps the capture`() {
        wifiSource.value = WifiSource.SCOUT
        controller.registerLiveListener(screen())
        controller.registerListener(sink)

        controller.unregisterListener(sink)
        verify(manager, never()).release(any())
        assertTrue(controller.isInUse())
    }

    @Test
    fun `moving from one client screen to the next keeps the capture running`() {
        wifiSource.value = WifiSource.SCOUT
        val first = screen()
        controller.registerLiveListener(first)
        controller.unregisterLiveListener(first)
        controller.registerLiveListener(screen())

        verify(manager).requestCapture(any(), any())
        verify(manager, never()).release(any())
        assertTrue(controller.isInUse())
    }

    @Test
    fun `a survey sink that leaves last cuts short the grace a client screen started`() {
        wifiSource.value = WifiSource.SCOUT
        val live = screen()
        controller.registerLiveListener(live)
        controller.registerListener(sink)
        controller.unregisterLiveListener(live)
        verify(manager, never()).release(any())

        controller.unregisterListener(sink)
        verify(manager).release(any())
        assertFalse(controller.isInUse())
    }

    @Test
    fun `at Stop the last sink to leave counts the open window's clients and probes once`() {
        val other = mock<IWifiClientSurveyRecordListener>()
        controller.registerListener(sink)
        controller.registerListener(other)
        zones.leave()
        val clients = listOf(heard(ScoutClientTestData.client(1, -60, HEARD)), heard(ScoutClientTestData.client(2, -60, HEARD)))
        val probes = listOf(heard(ScoutClientTestData.probe(1, "eduroam", -60, HEARD)))

        // A sink that leaves while another stays: the window is counted when it closes for the other
        controller.handOverClients(other, clients)
        controller.handOverProbes(other, probes)
        controller.unregisterListener(other)
        verify(service, never()).onRecordsProcessed(any(), any())

        // The last one: the window then closes with no sink, so this is its count
        controller.handOverClients(sink, clients)
        controller.handOverProbes(sink, probes)
        controller.unregisterListener(sink)
        assertEquals(2, clientRecords.size)
        assertEquals(1, probeRecords.size)
        verify(service).onRecordsProcessed(RecordType.WIFI_CLIENTS, 2)
        verify(service).onRecordsProcessed(RecordType.WIFI_CLIENTS, 1)

        // The drain after the Stop finds no sink and counts nothing more
        controller.onScoutClients(clients)
        controller.onScoutProbes(probes)
        verify(service, times(2)).onRecordsProcessed(any(), any())
    }

    @Test
    fun `the pipeline reads the user's exclusion list`() {
        SsidExclusionManager(app).addExcludedSsid("HOME-5G")

        assertTrue(controller.isExcludedSsid("HOME-5G"))
        assertFalse(controller.isExcludedSsid("eduroam"))
    }

    private companion object {
        const val TICK_TIMEOUT_MS = 5_000L
        const val HEARD = 1_792_000_030_000L

        val SCOUT = PairedScout("NS-02000000A1B2", "02:00:00:00:A1:B2", "A1B2", 0, "", "0.1.0", 1, emptyList(), 0L)
    }
}

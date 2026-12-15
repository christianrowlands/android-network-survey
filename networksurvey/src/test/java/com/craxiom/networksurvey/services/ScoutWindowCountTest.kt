package com.craxiom.networksurvey.services

import android.content.Context
import android.content.RestrictionsManager
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.craxiom.networksurvey.GpsListener
import com.craxiom.networksurvey.listeners.IWifiSurveyRecordListener
import com.craxiom.networksurvey.privacy.PrivacyZoneTestGate
import com.craxiom.networksurvey.scout.wifi.ScoutBeacon
import com.craxiom.networksurvey.scout.wifi.ScoutHeard
import com.craxiom.networksurvey.scout.wifi.ScoutRecordSlot
import com.craxiom.networksurvey.scout.wifi.ScoutWifiTestData
import com.craxiom.networksurvey.survey.model.RecordType
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The NS Scout's open access point window when sinks leave: the last sink to leave (a Stop) counts
 * it once, while the survey's session is still open; a sink that leaves while others stay counts
 * nothing, since the window is counted when it closes for them; and a window that closes after the
 * last sink left counts nothing more.
 */
@RunWith(RobolectricTestRunner::class)
class ScoutWindowCountTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val zones = PrivacyZoneTestGate()
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val service = mock<NetworkSurveyService>()
    private val logFiles = mock<IWifiSurveyRecordListener>()
    private val nsAnalytics = mock<IWifiSurveyRecordListener>()
    private lateinit var processor: SurveyRecordProcessor

    @Before
    fun setUp() {
        whenever(service.missionIdForRecords).thenReturn("")
        shadowOf(context.getSystemService(Context.RESTRICTIONS_SERVICE) as RestrictionsManager).setApplicationRestrictions(Bundle())
        processor = SurveyRecordProcessor(GpsListener(zones.gate), "device", context, executor, zones.gate)
        processor.setNetworkSurveyService(service)
        zones.leave()
        processor.registerWifiSurveyRecordListener(nsAnalytics)
        processor.registerWifiSurveyRecordListener(logFiles)
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    private fun window(count: Int): List<ScoutBeacon> = (1..count).map {
        ScoutHeard(ScoutWifiTestData.ap(it, -60, HEARD), "NS-ABCD", HEARD, ScoutWifiTestData.fix(HEARD), false, ScoutRecordSlot(HEARD, it))
    }

    /** As the service does: the leaving sink takes the open window, then it is removed. */
    private fun leave(listener: IWifiSurveyRecordListener, window: List<ScoutBeacon>) {
        processor.deliverScoutBeaconsTo(listener, window)
        processor.unregisterWifiSurveyRecordListener(listener)
    }

    private fun settle() = executor.submit {}.get(1, TimeUnit.SECONDS)

    @Test
    fun `at Stop the last sink to leave counts the open window once`() {
        val open = window(3)

        leave(nsAnalytics, open)
        verify(service, never()).onRecordsProcessed(any(), any())

        leave(logFiles, open)
        verify(service).onRecordsProcessed(RecordType.WIFI, 3)

        // The source's drain then closes the window with no sink left
        processor.onScoutBeacons(open)
        settle()
        verify(service, times(1)).onRecordsProcessed(eq(RecordType.WIFI), any())
    }

    @Test
    fun `a sink that leaves while another stays counts nothing, and the close counts the window once`() {
        val open = window(2)

        leave(nsAnalytics, open)
        processor.onScoutBeacons(open)
        settle()

        verify(service, times(1)).onRecordsProcessed(RecordType.WIFI, 2)
    }

    private companion object {
        const val HEARD = 1_792_000_030_000L
    }
}

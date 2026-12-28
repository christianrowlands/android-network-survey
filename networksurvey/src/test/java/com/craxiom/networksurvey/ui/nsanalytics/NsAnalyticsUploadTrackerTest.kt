package com.craxiom.networksurvey.ui.nsanalytics

import androidx.work.Data
import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

/**
 * Tests which upload the NS Analytics screen follows when one sends records and another waits for
 * its turn. WorkManager calls both running, and lists them in no particular order.
 */
class NsAnalyticsUploadTrackerTest {

    private val waiting = work(WorkInfo.State.RUNNING)
    private val sending = work(WorkInfo.State.RUNNING, progress = 0)
    private val scheduled = work(WorkInfo.State.ENQUEUED)

    @Test
    fun theUploadThatSends_isFollowed_whateverTheOrder() {
        assertEquals(sending, NsAnalyticsUploadTracker.findRunningUpload(listOf(scheduled, waiting, sending)))
        assertEquals(sending, NsAnalyticsUploadTracker.findRunningUpload(listOf(sending, waiting, scheduled)))
    }

    @Test
    fun anUploadWithoutProgressYet_isFollowed_whenItIsTheOnlyOneRunning() {
        assertEquals(waiting, NsAnalyticsUploadTracker.findRunningUpload(listOf(scheduled, waiting)))
    }

    @Test
    fun nothingRunning_followsNothing() {
        assertNull(NsAnalyticsUploadTracker.findRunningUpload(listOf(scheduled, work(WorkInfo.State.SUCCEEDED, progress = 100))))
    }

    private fun work(state: WorkInfo.State, progress: Int? = null) = WorkInfo(
        id = UUID.randomUUID(),
        state = state,
        tags = emptySet(),
        progress = Data.Builder().apply { progress?.let { putInt("progress", it) } }.build(),
    )
}

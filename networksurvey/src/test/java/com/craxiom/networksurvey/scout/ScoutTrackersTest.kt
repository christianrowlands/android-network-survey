package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.ApObservation
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.Record
import com.craxiom.networksurvey.board.v1.RecordBatch
import com.craxiom.networksurvey.scout.link.ReceivedRecordBatch
import com.craxiom.networksurvey.scout.model.NearbyScout
import com.craxiom.networksurvey.scout.model.NearbyScoutStatus
import com.craxiom.networksurvey.scout.model.ScoutBattery
import com.craxiom.networksurvey.scout.model.ScoutDistance
import com.craxiom.networksurvey.scout.model.ScoutId
import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.scout.link.ScoutAdvertisement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drop accounting, catch-up detection, battery, IDs and the nearby row states. */
class ScoutTrackersTest {

    private fun status(records: Int, raw: Int = 0, rx: Int = 0, uptimeMs: Long = 10_000) = BoardStatus.newBuilder()
        .setDroppedRecords(records).setDroppedRawFrames(raw).setDroppedRxFrames(rx).setUptimeMs(uptimeMs).build()

    private fun batch(boardTimeMs: Long, receivedAtMs: Long, records: Int = 2, synced: Boolean = true): ReceivedRecordBatch {
        val builder = RecordBatch.newBuilder().setTimeSynced(synced)
        repeat(records) { builder.addRecords(Record.newBuilder().setAp(ApObservation.newBuilder().setBoardTimeMs(boardTimeMs))) }
        return ReceivedRecordBatch(0, 0, builder.build(), receivedAtMs)
    }

    @Test
    fun drops_countOnlyTheIncreaseSinceTheBaseline() {
        val tracker = ScoutDropTracker()
        assertFalse(tracker.onStatus(status(records = 3, rx = 17)))
        assertFalse(tracker.current.dataMissed)

        assertFalse(tracker.onStatus(status(records = 3, rx = 17, uptimeMs = 11_000)))
        assertTrue(tracker.onStatus(status(records = 5, rx = 20, uptimeMs = 12_000)))
        assertEquals(ScoutDrops(records = 2, rxFrames = 3), tracker.current)
        assertTrue(tracker.current.dataMissed)
    }

    @Test
    fun drops_rxFramesAloneAreNotDataMissed() {
        val tracker = ScoutDropTracker()
        tracker.onStatus(status(records = 0, rx = 0))
        tracker.onStatus(status(records = 0, rx = 500, uptimeMs = 11_000))
        assertFalse(tracker.current.dataMissed)
    }

    @Test
    fun drops_aBoardRestartCountsFromZero() {
        val tracker = ScoutDropTracker()
        tracker.onStatus(status(records = 10, uptimeMs = 60_000))
        tracker.onStatus(status(records = 4, uptimeMs = 2_000))
        assertEquals(4L, tracker.current.records)

        tracker.reset()
        tracker.onNotification(missed = 3, nowMs = 1_000)
        assertEquals(ScoutDrops(missedNotifications = 3, linkLossSignificant = true), tracker.current)
        assertTrue(tracker.current.dataMissed)
    }

    @Test
    fun drops_oneLostNotificationInAMinuteIsCountedButNotDataMissed() {
        // The hardware run: 1 lost in 194 notifications, no board drops
        val tracker = ScoutDropTracker()
        repeat(100) { tracker.onNotification(missed = 0, nowMs = it * 300L) }
        tracker.onNotification(missed = 1, nowMs = 30_000)
        repeat(93) { tracker.onNotification(missed = 0, nowMs = 30_300L + it * 300L) }
        assertEquals(1L, tracker.current.missedNotifications)
        assertFalse(tracker.current.dataMissed)
    }

    @Test
    fun drops_lossesAboveOnePercentOfTheLastMinuteAreDataMissed() {
        val tracker = ScoutDropTracker()
        repeat(600) { tracker.onNotification(missed = 0, nowMs = it * 100L) }
        // Two lost against about 600 expected in the minute: well under 1 percent
        tracker.onNotification(missed = 1, nowMs = 60_000)
        tracker.onNotification(missed = 1, nowMs = 60_100)
        assertFalse(tracker.current.dataMissed)
        // Eight lost against about 608: above 1 percent
        tracker.onNotification(missed = 6, nowMs = 60_200)
        assertTrue(tracker.current.dataMissed)
        // It stays set for the capture, like the board's own drops
        repeat(1_000) { tracker.onNotification(missed = 0, nowMs = 60_300L + it * 100L) }
        assertTrue(tracker.current.dataMissed)
    }

    @Test
    fun drops_lossesOlderThanTheWindowDoNotAddUp() {
        val tracker = ScoutDropTracker()
        tracker.onNotification(missed = 1, nowMs = 0)
        tracker.onNotification(missed = 1, nowMs = ScoutDropTracker.LOSS_WINDOW_MS + 1)
        assertEquals(2L, tracker.current.missedNotifications)
        assertFalse(tracker.current.dataMissed)
    }

    @Test
    fun drops_withAckedDelivery_countUnnumberedDropsAndRseqLossesOnly() {
        val tracker = ScoutDropTracker().apply { ackedDelivery = true }
        fun acked(records: Int, unnumbered: Int, uptimeMs: Long) =
            status(records, uptimeMs = uptimeMs).toBuilder().setDroppedUnnumberedRecords(unnumbered).build()
        tracker.onStatus(acked(records = 5, unnumbered = 2, uptimeMs = 10_000))

        // 40 overwritten, of which the phone had 30: the 10 it never got come from rseq gaps
        assertTrue(tracker.onStatus(acked(records = 45, unnumbered = 3, uptimeMs = 11_000)))
        assertTrue(tracker.onRecordsLost(10))
        assertFalse(tracker.onRecordsLost(0))
        assertEquals(11L, tracker.current.records)
        assertTrue(tracker.current.dataMissed)
    }

    @Test
    fun drops_withAckedDelivery_frameGapsAreNotPassedIn() {
        // The acked session hands over batches with no missed notifications, so nothing is flagged
        val tracker = ScoutDropTracker().apply { ackedDelivery = true }
        repeat(10) { tracker.onNotification(missed = 0, nowMs = it * 100L) }
        assertFalse(tracker.current.dataMissed)
    }

    @Test
    fun drops_aNewStreamDuringTheCaptureIsARestart() {
        val tracker = ScoutDropTracker()
        assertFalse(tracker.onStream(0x5EED1234))
        assertFalse(tracker.onStream(0x5EED1234))
        assertFalse(tracker.current.dataMissed)

        assertTrue(tracker.onStream(0x0BADF00D))
        assertTrue(tracker.current.boardRestarted)
        assertTrue(tracker.current.dataMissed)

        // A new capture on a board that was restarted between surveys is not a loss
        tracker.reset()
        assertFalse(tracker.onStream(0x12345678))
        assertFalse(tracker.current.dataMissed)
    }

    @Test
    fun catchUp_withAckedDelivery_followsTheBacklogNotTheTimes() {
        val tracker = ScoutCatchUpTracker()
        assertTrue(tracker.onStream(backlogRemaining = 399, backlogBytes = null))
        // A live batch with old-looking times does not end it, and backlog records are counted
        tracker.onBatch(batch(boardTimeMs = 1_000, receivedAtMs = 120_000, records = 3))
        val backlog = batch(boardTimeMs = 1_000, receivedAtMs = 2_000, records = 12)
        tracker.onBatch(ReceivedRecordBatch(0, 0, backlog.batch.toBuilder().setBacklog(true).build(), 2_000))
        assertFalse(tracker.onStream(backlogRemaining = 387, backlogBytes = 30_720))
        assertEquals(ScoutCatchUpTracker.Snapshot(12, 0, 30_720), tracker.snapshot)

        assertTrue(tracker.onStream(backlogRemaining = 0, backlogBytes = 0))
        assertNull(tracker.snapshot)
    }

    @Test
    fun catchUp_lateBatchesStartItAndALiveOneEndsIt() {
        val tracker = ScoutCatchUpTracker()
        assertFalse(tracker.onBatch(batch(boardTimeMs = 1_000, receivedAtMs = 2_000)))
        assertNull(tracker.snapshot)

        tracker.onRingFill(60)
        assertTrue(tracker.onBatch(batch(boardTimeMs = 10_000, receivedAtMs = 120_000, records = 12)))
        tracker.onBatch(batch(boardTimeMs = 20_000, receivedAtMs = 121_000, records = 5))
        assertEquals(ScoutCatchUpTracker.Snapshot(backlogRecords = 17, ringFillPercent = 60), tracker.snapshot)

        assertTrue(tracker.onBatch(batch(boardTimeMs = 121_500, receivedAtMs = 122_000)))
        assertNull(tracker.snapshot)
    }

    @Test
    fun catchUp_ignoresBatchesWithBootTimes() {
        val tracker = ScoutCatchUpTracker()
        assertFalse(tracker.onBatch(batch(boardTimeMs = 15_000, receivedAtMs = 1_800_000_000_000, synced = false)))
        assertNull(tracker.snapshot)
    }

    @Test
    fun battery_followsTheLiPoCurve() {
        assertEquals(0, ScoutBattery.percent(3200))
        assertEquals(0, ScoutBattery.percent(3300))
        assertEquals(50, ScoutBattery.percent(3800))
        assertEquals(65, ScoutBattery.percent(3900))
        assertEquals(86, ScoutBattery.percent(4050))
        assertEquals(100, ScoutBattery.percent(4200))
        assertEquals(100, ScoutBattery.percent(4400))
        assertNull(ScoutBattery.percent(BoardStatus.getDefaultInstance()))
    }

    @Test
    fun battery_prefersTheFuelGauge() {
        // The gauge read 33% while the voltage curve said 55% (T-Display C5 drive test).
        val both = BoardStatus.newBuilder().setBatteryMv(3833).setBatteryPercent(33).build()
        assertEquals(33, ScoutBattery.percent(both))
        assertEquals(55, ScoutBattery.percent(BoardStatus.newBuilder().setBatteryMv(3833).build()))
        assertEquals(0, ScoutBattery.percent(BoardStatus.newBuilder().setBatteryPercent(0).build()))
        assertEquals(100, ScoutBattery.percent(BoardStatus.newBuilder().setBatteryPercent(120).build()))
    }

    @Test
    fun scoutId_isNsPlusTheIdentityAddress() {
        val bytes = byteArrayOf(0x02, 0x00, 0x5E, 0x00, 0xAB.toByte(), 0xCD.toByte())
        assertEquals(ScoutId("NS-02005E00ABCD"), ScoutId.fromBtAddress(bytes))
        assertEquals(ScoutId("NS-02005E00ABCD"), ScoutId.fromAddress("02:00:5e:00:ab:cd"))
        assertEquals("ABCD", ScoutId.shortIdFromAddress("02:00:5E:00:AB:CD"))
        assertNull(ScoutId.fromBtAddress(ByteArray(5)))
        assertNull(ScoutId.fromAddress("not an address"))
    }

    @Test
    fun nearby_rowStatesFollowTheAdvertisementFlags() {
        fun nearby(pairable: Boolean, hasBond: Boolean, major: Int = 1, pairedHere: Boolean = false, rssi: Int = -50) =
            NearbyScout(
                "02:00:5E:00:AB:CD", "ABCD", rssi,
                ScoutAdvertisement(major, pairable, hasBond, BoardModel.BOARD_MODEL_ESP32_C5_DEVKITC_1),
                pairedHere,
            )

        assertEquals(NearbyScoutStatus.READY_TO_PAIR, nearby(pairable = true, hasBond = false).status)
        assertEquals(NearbyScoutStatus.READY_TO_PAIR, nearby(pairable = true, hasBond = true).status)
        assertEquals(NearbyScoutStatus.PAIRED_WITH_ANOTHER_PHONE, nearby(pairable = false, hasBond = true).status)
        assertFalse(nearby(pairable = false, hasBond = true).status.canPair)
        assertEquals(NearbyScoutStatus.NEEDS_FIRMWARE_UPDATE, nearby(pairable = true, hasBond = false, major = 0).status)
        assertEquals(NearbyScoutStatus.APP_UPDATE_NEEDED, nearby(pairable = true, hasBond = false, major = 2).status)
        assertEquals(NearbyScoutStatus.PAIRED_HERE, nearby(pairable = false, hasBond = true, pairedHere = true).status)
        assertEquals(NearbyScoutStatus.WAS_RESET, nearby(pairable = true, hasBond = false, pairedHere = true).status)
        assertEquals("NS-ABCD", nearby(pairable = true, hasBond = false).name)
    }

    @Test
    fun distance_wordsFromRssi() {
        assertEquals(ScoutDistance.VERY_CLOSE, ScoutDistance.of(-60))
        assertEquals(ScoutDistance.NEARBY, ScoutDistance.of(-61))
        assertEquals(ScoutDistance.NEARBY, ScoutDistance.of(-75))
        assertEquals(ScoutDistance.WEAK_SIGNAL, ScoutDistance.of(-76))
    }
}

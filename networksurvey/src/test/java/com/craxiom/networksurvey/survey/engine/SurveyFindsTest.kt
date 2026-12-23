package com.craxiom.networksurvey.survey.engine

import com.craxiom.messaging.BluetoothRecord
import com.craxiom.messaging.BluetoothRecordData
import com.craxiom.messaging.GnssRecord
import com.craxiom.messaging.GnssRecordData
import com.craxiom.messaging.LteRecord
import com.craxiom.messaging.LteRecordData
import com.craxiom.messaging.WifiBeaconRecord
import com.craxiom.messaging.WifiBeaconRecordData
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.logging.db.dao.SurveyedPointDao
import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity
import com.craxiom.networksurvey.model.CellularProtocol
import com.craxiom.networksurvey.model.CellularRecordWrapper
import com.craxiom.networksurvey.model.WifiRecordWrapper
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.util.SignalBuckets
import com.google.protobuf.BoolValue
import com.google.protobuf.FloatValue
import com.google.protobuf.Int32Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

/** The unique counts and the in-memory trail of a survey. */
class SurveyFindsTest {
    private val finds = SurveyFinds(maxNetworks = 3)

    @Test
    fun `a network or cell heard again counts once`() {
        repeat(5) {
            finds.onWifi(listOf(wifi("aa:bb:cc:00:00:01"), wifi("AA:BB:CC:00:00:02")))
            finds.onCellular(listOf(lte(eci = 100), lte(eci = 101)))
        }

        assertEquals(mapOf(RecordType.WIFI to 2L, RecordType.CELLULAR to 2L), finds.uniqueCounts())
    }

    @Test
    fun `cells without an identity and broken addresses are not counted`() {
        finds.onCellular(listOf(lte(eci = 0)))
        finds.onWifi(listOf(wifi(""), wifi("not a mac")))

        assertEquals(mapOf(RecordType.WIFI to 0L, RecordType.CELLULAR to 0L), finds.uniqueCounts())
    }

    @Test
    fun `the number of networks kept is bounded`() {
        finds.onWifi((1..9).map { wifi("aa:bb:cc:00:00:0$it") })

        assertEquals(3L, finds.uniqueCounts()[RecordType.WIFI])
    }

    @Test
    fun `a new session starts the counts over and keeps the trail`() {
        finds.onWifi(listOf(wifi("aa:bb:cc:00:00:01")))
        finds.resetUniqueCounts()

        assertEquals(0L, finds.uniqueCounts()[RecordType.WIFI])
        assertEquals(1, points().size)
    }

    @Test
    fun `a record a Scout held back counts as a network, but not as a place on the trail`() {
        finds.onWifi(listOf(wifi("aa:bb:cc:00:00:01", late = true)))

        assertEquals(1L, finds.uniqueCounts()[RecordType.WIFI])
        assertEquals(0, points().size)
    }

    @Test
    fun `the trail adds a point only after moving, colored by the serving cell`() {
        finds.onCellular(listOf(lte(eci = 100, latitude = 35.0)))
        finds.onCellular(listOf(lte(eci = 100, latitude = 35.00001)))
        finds.onCellular(listOf(lte(eci = 100, latitude = 35.01)))

        assertEquals(listOf(35.0, 35.01), points().map { it.latitude })
        assertTrue(points().none { it.signalBucket == SignalBuckets.UNKNOWN })
    }

    @Test
    fun `a survey without cellular still leaves a trail, with no signal color`() {
        finds.onGnss(GnssRecord.newBuilder().setData(
            GnssRecordData.newBuilder().setLatitude(35.0).setLongitude(-80.0).setAccuracy(5)
        ).build())

        assertEquals(SignalBuckets.UNKNOWN, points().single().signalBucket)
    }

    @Test
    fun `the oldest points are dropped past the limit`() {
        val trail = SurveyTrail(maxPoints = 2)
        listOf(35.0, 35.1, 35.2).forEach { trail.onCellular(listOf(lte(eci = 1, latitude = it))) }

        assertEquals(listOf(35.1, 35.2), trail.points().map { it.latitude })
    }

    @Test
    fun `each kind of record adds its own points with its own signal`() {
        finds.onCellular(listOf(lte(eci = 1)))
        finds.onWifi(listOf(wifi("aa:bb:cc:00:00:01", rssi = -85f), wifi("aa:bb:cc:00:00:02", rssi = -65f), wifi("aa:bb:cc:00:00:03")))
        finds.onBluetooth(listOf(bluetooth(rssi = -95f)))

        assertEquals(
            listOf(
                SurveyedPointEntity.OBSERVED_CELLULAR to SignalBuckets.FAIR,
                SurveyedPointEntity.OBSERVED_WIFI to SignalBuckets.GOOD,
                SurveyedPointEntity.OBSERVED_BLUETOOTH to SignalBuckets.VERY_WEAK
            ), points().map { it.kind to it.signalBucket }
        )
    }

    @Test
    fun `Bluetooth devices that arrive one at a time leave the strongest`() {
        listOf(-95f, -55f, null, -75f).forEach { finds.onBluetooth(listOf(bluetooth(it))) }

        assertEquals(SignalBuckets.STRONG, points().single().signalBucket)
    }

    @Test
    fun `a missing signal strength is never strong`() {
        finds.onBluetooth(listOf(bluetooth(null), bluetooth(-95f)))
        assertEquals(SignalBuckets.VERY_WEAK, points().single().signalBucket)

        finds.trail.startSegment()
        finds.onBluetooth(listOf(bluetooth(null)))
        assertEquals(SignalBuckets.UNKNOWN, points().last().signalBucket)
    }

    @Test
    fun `a poor position does not make the last point stronger`() {
        finds.onBluetooth(listOf(bluetooth(-95f)))
        finds.onBluetooth(listOf(bluetooth(-55f, latitude = 35.02, accuracy = 400)))
        finds.onBluetooth(listOf(bluetooth(-55f, accuracy = 0)))

        assertEquals(SignalBuckets.VERY_WEAK, points().single().signalBucket)
    }

    @Test
    fun `a stronger cell does not change a place that has a signal`() {
        finds.onCellular(listOf(lte(eci = 1, rsrp = -112f)))
        finds.onCellular(listOf(lte(eci = 1, rsrp = -70f)))

        assertEquals(SignalBuckets.WEAK, points().single().signalBucket)
    }

    @Test
    fun `a second SIM without service does not hide the signal of the first`() {
        finds.onCellular(listOf(lte(eci = 1, serving = false)))
        assertEquals(SignalBuckets.UNKNOWN, points().single().signalBucket)
        finds.onCellular(listOf(lte(eci = 1)))

        assertNotEquals(SignalBuckets.UNKNOWN, points().single().signalBucket)
    }

    @Test
    fun `a point knows until when its place was heard`() {
        var now = 1_000L
        val trail = SurveyTrail(clock = { now })
        trail.onCellular(listOf(lte(eci = 1)))
        now = 60_000
        trail.onCellular(listOf(lte(eci = 1)))
        now = 90_000
        trail.onCellular(listOf(lte(eci = 1, serving = false)))

        assertEquals(1_000L to 60_000L, trail.points().single().let { it.timeMs to it.lastHeardMs })
    }

    @Test
    fun `a new segment starts with a point in place`() {
        finds.onCellular(listOf(lte(eci = 1)))
        finds.trail.startSegment()
        finds.onCellular(listOf(lte(eci = 1)))

        val (before, after) = points()
        assertNotEquals(before.segment, after.segment)
    }

    @Test
    fun `clearing the survey points clears the trail, which then starts again in place`() {
        finds.onCellular(listOf(lte(eci = 1)))
        SurveyedPointStore.clearAll(mock<SurveyedPointDao>())
        assertTrue(points().isEmpty())

        finds.onCellular(listOf(lte(eci = 1)))
        assertNotEquals(0, points().size)
    }

    private fun points() = finds.trail.points()

    private fun wifi(bssid: String, late: Boolean = false, rssi: Float? = null) = WifiRecordWrapper(
        WifiBeaconRecord.newBuilder().setData(
            WifiBeaconRecordData.newBuilder().setBssid(bssid).setLatitude(35.0).setLongitude(-80.0).setAccuracy(5)
                .apply { rssi?.let { signalStrength = FloatValue.of(it) } }
        ).build(), "", false, null, late
    )

    private fun bluetooth(rssi: Float?, latitude: Double = 35.0, accuracy: Int = 5): BluetoothRecord = BluetoothRecord.newBuilder().setData(
        BluetoothRecordData.newBuilder().setLatitude(latitude).setLongitude(-80.0).setAccuracy(accuracy)
            .apply { rssi?.let { signalStrength = FloatValue.of(it) } }
    ).build()

    private fun lte(eci: Int, latitude: Double = 35.0, rsrp: Float = -95f, serving: Boolean = true) = CellularRecordWrapper(
        CellularProtocol.LTE,
        LteRecord.newBuilder().setData(
            LteRecordData.newBuilder().setMcc(Int32Value.of(310)).setMnc(Int32Value.of(260))
                .setTac(Int32Value.of(1)).setEci(Int32Value.of(eci)).setRsrp(FloatValue.of(rsrp))
                .setServingCell(BoolValue.of(serving)).setLatitude(latitude).setLongitude(-80.0).setAccuracy(5)
        ).build()
    )
}

package com.craxiom.networksurvey.survey.engine

import com.craxiom.messaging.GnssRecord
import com.craxiom.messaging.GnssRecordData
import com.craxiom.messaging.LteRecord
import com.craxiom.messaging.LteRecordData
import com.craxiom.messaging.WifiBeaconRecord
import com.craxiom.messaging.WifiBeaconRecordData
import com.craxiom.networksurvey.logging.db.SurveyedPointStore
import com.craxiom.networksurvey.logging.db.dao.SurveyedPointDao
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

        assertEquals(listOf(35.1, 35.2), trail.pointsIn(-90.0, -180.0, 90.0, 180.0, 10).map { it.latitude })
    }

    @Test
    fun `only points inside the box are returned`() {
        finds.onCellular(listOf(lte(eci = 1, latitude = 35.0)))

        assertTrue(finds.trail.pointsIn(36.0, -81.0, 37.0, -79.0, 10).isEmpty())
    }

    @Test
    fun `clearing the survey points clears the trail, which then starts again in place`() {
        finds.onCellular(listOf(lte(eci = 1)))
        SurveyedPointStore.clearAll(mock<SurveyedPointDao>())
        assertTrue(points().isEmpty())

        finds.onCellular(listOf(lte(eci = 1)))
        assertNotEquals(0, points().size)
    }

    private fun points() = finds.trail.pointsIn(-90.0, -180.0, 90.0, 180.0, 100)

    private fun wifi(bssid: String, late: Boolean = false) = WifiRecordWrapper(
        WifiBeaconRecord.newBuilder().setData(
            WifiBeaconRecordData.newBuilder().setBssid(bssid).setLatitude(35.0).setLongitude(-80.0).setAccuracy(5)
        ).build(), "", false, null, late
    )

    private fun lte(eci: Int, latitude: Double = 35.0) = CellularRecordWrapper(
        CellularProtocol.LTE,
        LteRecord.newBuilder().setData(
            LteRecordData.newBuilder().setMcc(Int32Value.of(310)).setMnc(Int32Value.of(260))
                .setTac(Int32Value.of(1)).setEci(Int32Value.of(eci)).setRsrp(FloatValue.of(-95f))
                .setServingCell(BoolValue.of(true)).setLatitude(latitude).setLongitude(-80.0).setAccuracy(5)
        ).build()
    )
}

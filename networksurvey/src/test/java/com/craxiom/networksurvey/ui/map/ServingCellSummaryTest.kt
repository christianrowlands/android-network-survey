package com.craxiom.networksurvey.ui.map

import com.craxiom.networksurvey.model.CellularProtocol
import com.craxiom.networksurvey.model.TowerKey
import com.craxiom.networksurvey.ui.cellular.model.BaseStationSector
import com.craxiom.networksurvey.ui.cellular.model.CellRef
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.model.ServingCellInfo
import com.craxiom.networksurvey.util.CalculationUtils
import com.craxiom.networksurvey.util.SignalBuckets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Map's serving-cell card says, worked out from the serving cell's record. */
class ServingCellSummaryTest {

    @Test
    fun lte_givesTheOperatorBandSignalAndEnb() {
        val summary = ServingCellSummary.from(ServingCellInfo(CellRecords.lte(), 1), 410.0, emptySet())!!

        assertEquals(CellularProtocol.LTE, summary.protocol)
        assertEquals("Mint", summary.operator)
        assertEquals("310-260", summary.plmn)
        assertEquals(66, summary.lteBand)
        assertEquals(-79, summary.signalDbm)
        assertEquals(SignalBuckets.STRONG, summary.signalBucket)
        assertEquals(CellRef(CellularProtocol.LTE, "310-260", 25_600_103), summary.cell)
        assertEquals(
            BaseStationSector(
                isNr = false,
                baseStation = CalculationUtils.getEnodebIdFromCellId(25_600_103).toLong(),
                sector = CalculationUtils.getSectorIdFromCellId(25_600_103).toLong(),
            ),
            summary.cell?.split(GnbIdLengths.NONE),
        )
        assertEquals(410.0, summary.distanceMeters!!, 0.0)
        assertTrue(summary.metrics.any { it.label == "EARFCN" && it.value == "66536" })
    }

    @Test
    fun nr_givesItsBandDesignatorAndNci() {
        val summary = ServingCellSummary.from(ServingCellInfo(CellRecords.nr(), 2), null, emptySet())!!

        assertEquals("n71", summary.nrBands)
        assertNull(summary.lteBand)
        assertEquals(CellRef(CellularProtocol.NR, "310-260", 1L shl 35), summary.cell)
        // Split only on a network with a gNB ID length; the NCI is the fallback either way
        assertNull(summary.cell?.split(GnbIdLengths.NONE))
        assertEquals(
            BaseStationSector(isNr = true, baseStation = 8_388_608, sector = 0),
            summary.cell?.split(GnbIdLengths.NONE.with("310", "260", 24)),
        )
        assertEquals(CellMetric("NCI", (1L shl 35).toString()), summary.identity)
        assertEquals(-98, summary.signalDbm)
    }

    @Test
    fun withoutAnEarfcnOrDistance_thoseAreLeftOut() {
        val summary = ServingCellSummary.from(ServingCellInfo(CellRecords.lte(earfcn = null), 1), null, emptySet())!!

        assertNull(summary.lteBand)
        assertNull(summary.distanceMeters)
        assertFalse(summary.metrics.any { it.label == "EARFCN" })
    }

    @Test
    fun aBlankOperator_isLeftForTheCardToReplace() {
        val summary = ServingCellSummary.from(ServingCellInfo(CellRecords.lte(provider = " "), 1), null, emptySet())!!

        assertNull(summary.operator)
        assertEquals("310-260", summary.plmn)
    }

    @Test
    fun theCell_isNewWhenItsTowerWasFoundNew() {
        val record = CellRecords.lte()
        val newTowers = setOf(TowerKey.from(record)!!)

        assertTrue(ServingCellSummary.from(ServingCellInfo(record, 1), null, newTowers)!!.isNew)
        assertFalse(ServingCellSummary.from(ServingCellInfo(CellRecords.lte(eci = 99), 1), null, newTowers)!!.isNew)
    }

    @Test
    fun noServingCell_meansNoCard() {
        assertNull(ServingCellSummary.from(null, null, emptySet()))
        assertNull(ServingCellSummary.from(ServingCellInfo(null, 1), null, emptySet()))
    }

    @Test
    fun aSatelliteCell_isMarkedAndHasNoDistance() {
        val record = CellRecords.lte(plmn = "310-830", satellite = true)
        val summary = ServingCellSummary.from(ServingCellInfo(record, 1), 410.0, emptySet())!!

        assertTrue(summary.isSatellite)
        assertNull(summary.distanceMeters)
        // Everything the user can read about the cell is still there
        assertEquals(-79, summary.signalDbm)
        assertEquals(CellRef(CellularProtocol.LTE, "310-830", 25_600_103), summary.cell)
    }
}

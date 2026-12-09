package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.model.CellularProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The per-network gNB ID lengths and how a cell ID is split with them. Robolectric for org.json. */
@RunWith(RobolectricTestRunner::class)
class GnbIdLengthsTest {

    @Test
    fun aNetwork_matchesAtAnyMncWidth() {
        val lengths = GnbIdLengths.NONE.with("234", "15", 22)

        assertEquals(22, lengths.bitsFor("234", "015"))
        assertEquals(22, lengths.bitsFor("234-15"))
        assertNull(lengths.bitsFor("234", "10"))
        assertNull(lengths.bitsFor(null))
    }

    @Test
    fun settingANetworkAgain_replacesItsLength() {
        val lengths = GnbIdLengths.NONE.with("234", "15", 22).with("234", "015", 24)

        assertEquals(listOf(GnbIdLengths.Entry("234", "015", 24)), lengths.entries)
    }

    @Test
    fun entries_areOrderedByMccThenMnc() {
        val lengths = GnbIdLengths.NONE.with("310", "260", 24).with("234", "30", 22).with("234", "15", 22)

        assertEquals(listOf("234-15", "234-30", "310-260"), lengths.entries.map { "${it.mcc}-${it.mnc}" })
    }

    @Test
    fun theJson_roundTrips() {
        val lengths = GnbIdLengths.NONE.with("234", "15", 22).with("310", "260", 24)

        assertEquals(lengths, GnbIdLengths.fromJson(lengths.toJson()))
    }

    @Test
    fun badStoredEntries_areSkipped_andTheRestKept() {
        val lengths = GnbIdLengths.fromJson("""{"234-15":22,"310-260":40,"nonsense":24,"-5":24,"311-":24,"262-1":"x"}""")

        assertEquals(listOf(GnbIdLengths.Entry("234", "15", 22)), lengths.entries)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aLengthOutOfRange_isRefused() {
        GnbIdLengths.NONE.with("234", "15", 21)
    }

    @Test
    fun anNrCell_isSplitOnlyWithALengthForItsNetwork() {
        val cell = CellRef(CellularProtocol.NR, "234-15", 68_719_476_000L)

        assertNull(cell.split(GnbIdLengths.NONE))
        assertEquals(
            BaseStationSector(isNr = true, baseStation = 4_194_303, sector = 15_648),
            cell.split(GnbIdLengths.NONE.with("234", "15", 22)),
        )
        assertEquals(
            BaseStationSector(isNr = true, baseStation = 268_435_453, sector = 32),
            cell.split(GnbIdLengths.NONE.with("234", "15", 28)),
        )
    }

    @Test
    fun anNrCell_withoutANetworkOrAValidNci_isNotSplit() {
        val lengths = GnbIdLengths.NONE.with("234", "15", 22)

        assertNull(CellRef(CellularProtocol.NR, null, 68_719_476_000L).split(lengths))
        assertNull(CellRef(CellularProtocol.NR, "234-15", 0).split(lengths))
        assertNull(CellRef(CellularProtocol.NR, "234-15", Long.MAX_VALUE).split(lengths))
    }

    @Test
    fun anLteCell_isAlwaysSplit_andOtherTechnologiesNever() {
        val lengths = GnbIdLengths.NONE

        assertEquals(
            BaseStationSector(isNr = false, baseStation = 129_595, sector = 3),
            CellRef(CellularProtocol.LTE, null, 129_595L * 256 + 3).split(lengths),
        )
        assertNull(CellRef(CellularProtocol.LTE, null, Int.MAX_VALUE.toLong()).split(lengths))
        assertNull(CellRef(CellularProtocol.GSM, "234-15", 4_321).split(lengths))
    }

    @Test
    fun everyAllowedLength_isOffered() {
        assertEquals((22..32).toList(), GnbIdLengthOption.ALL.map { it.gnbBitCount })
        assertTrue(GnbIdLengthOption.ALL.all { it.gnbBitCount + it.sectorBitCount == GnbIdLengthOption.NCI_BITS })
    }
}

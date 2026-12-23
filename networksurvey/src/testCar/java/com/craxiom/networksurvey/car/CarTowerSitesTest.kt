package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.data.api.Tower
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which cells count as a tower worth showing to a driver, and where it is placed. */
@RunWith(RobolectricTestRunner::class)
class CarTowerSitesTest {

    @Test
    fun `sectors of one base station are one tower in their middle`() {
        val towers = sites(cell(sector = 1, lat = 35.000, samples = 25), cell(sector = 2, lat = 35.002, samples = 25))

        assertEquals(1, towers.size)
        assertEquals(35.001, towers.single().latitude, 1e-6)
        assertEquals(2, towers.single().cellCount)
    }

    @Test
    fun `a single cell is not a tower however often it was heard`() {
        assertTrue(sites(cell(sector = 1, samples = 500)).isEmpty())
    }

    @Test
    fun `cells heard only a few times are not a tower`() {
        assertTrue(sites(cell(sector = 1, samples = 2), cell(sector = 2, samples = 3)).isEmpty())
    }

    @Test
    fun `LTE and 5G of one operator at one place are one tower`() {
        val lengths = GnbIdLengths.NONE.with("310", "260", 24)
        val nr = (1L..2L).map { cell(radio = "NR", cid = (77L shl 12) + it, samples = 20) }
        val towers = CarTowerSites.from(nr + cell(sector = 1, samples = 20) + cell(sector = 2, samples = 20), lengths)

        assertEquals(setOf("LTE", "NR"), towers.single().technologies)
    }

    @Test
    fun `operators at one place stay separate`() {
        val cells = listOf("260", "410").flatMap { mnc -> listOf(1, 2).map { cell(mnc = mnc, sector = it, samples = 20) } }

        assertEquals(setOf("310-260", "310-410"), sites(*cells.toTypedArray()).map { it.plmn }.toSet())
    }

    private fun sites(vararg cells: Tower) = CarTowerSites.from(cells.toList(), GnbIdLengths.NONE)

    private fun cell(
        mnc: String = "260", radio: String = "LTE", sector: Int = 1, cid: Long = (1000L shl 8) + sector,
        lat: Double = 35.0, lon: Double = -80.0, samples: Int,
    ) = Tower(
        lat = lat, lon = lon, mcc = "310", mnc = mnc, area = 1, cid = cid, unit = 0, averageSignal = 0, range = 1000,
        samples = samples, changeable = 1, createdAt = 0, updatedAt = 0, radio = radio, source = "OpenCelliD"
    )
}

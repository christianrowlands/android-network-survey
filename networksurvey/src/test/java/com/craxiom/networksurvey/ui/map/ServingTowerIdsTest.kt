package com.craxiom.networksurvey.ui.map

import com.craxiom.networksurvey.ui.cellular.model.ServingCellInfo
import com.craxiom.networksurvey.ui.cellular.model.servingTowerIds
import com.craxiom.networksurvey.util.CellularUtils
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which towers the map highlights as serving, with and without a SIM on a satellite. */
class ServingTowerIdsTest {

    private val tower = ServingCellInfo(CellRecords.lte(eci = 1000), 1)
    private val satellite = ServingCellInfo(CellRecords.lte(eci = 2000, satellite = true), 2)
    private val towerId = CellularUtils.getTowerId(tower)

    @Test
    fun `the selected SIM decides, or every SIM when none is selected`() {
        val other = ServingCellInfo(CellRecords.lte(eci = 3000), 2)
        val cells = mapOf(1 to tower, 2 to other)
        assertEquals(setOf(towerId), servingTowerIds(cells, 1))
        assertEquals(setOf(towerId, CellularUtils.getTowerId(other)), servingTowerIds(cells, null))
        assertEquals(2, servingTowerIds(cells, 7).size)
    }

    @Test
    fun `a satellite cell highlights no tower`() {
        val cells = mapOf(1 to tower, 2 to satellite)
        assertEquals(emptySet<String>(), servingTowerIds(cells, 2))
        assertEquals(setOf(towerId), servingTowerIds(cells, null))
    }
}

package com.craxiom.networksurvey.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which tower a tap means, and which towers get their operator's name. */
class CarTowerPickTest {

    @Test
    fun `the nearest marker in the target wins`() {
        val markers = listOf(CarMarker("far", 130f, 100f), CarMarker("near", 90f, 105f), CarMarker("outside", 100f, 139f))

        assertEquals("near", CarTowerPick.tapped(100f, 100f, 76f, markers))
    }

    @Test
    fun `a tap with no marker center in the target opens nothing`() {
        assertNull(CarTowerPick.tapped(100f, 100f, 76f, listOf(CarMarker("beside", 139f, 100f), CarMarker("below", 100f, 139f))))
        assertNull(CarTowerPick.tapped(100f, 100f, 76f, emptyList()))
    }

    @Test
    fun `the nearest tower in view of each operator is named, three at most`() {
        val names = mapOf("310-260" to "T-Mobile", "310-240" to "T-Mobile", "310-410" to "AT&T", "311-480" to "Verizon", "313-100" to "FirstNet")
        val towers = listOf(
            tower("hidden", "310-260"), tower("unknown", "999-99"), tower("t", "310-260"), tower("t2", "310-240"),
            tower("a", "310-410"), tower("v", "311-480"), tower("f", "313-100"),
        )

        assertEquals(
            mapOf("t" to "T-Mobile", "a" to "AT&T", "v" to "Verizon"),
            CarTowerPick.names(towers, { names[it.plmn] }) { it.id != "hidden" }
        )
    }

    private fun tower(id: String, plmn: String) = CarTower(
        id, plmn.substringBefore('-'), plmn.substringAfter('-'), 35.0, -80.0, setOf("LTE"), cellCount = 3, samples = 50
    )
}

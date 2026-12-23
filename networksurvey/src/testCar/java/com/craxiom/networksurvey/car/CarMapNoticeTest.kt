package com.craxiom.networksurvey.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The card on the map names the first thing that keeps it empty. */
class CarMapNoticeTest {
    private fun notice(
        allowed: Boolean = true, turnedOn: Boolean = true, hasPosition: Boolean = true, mapMissing: Boolean = false, towersFailed: Boolean = false,
    ) = CarMapNotice.of(allowed, turnedOn, hasPosition, mapMissing, towersFailed)

    @Test
    fun `nothing is said while all is well`() = assertNull(notice())

    @Test
    fun `each problem has its own card`() {
        assertEquals(CarMapNotice.LOCATION_NOT_ALLOWED, notice(allowed = false))
        assertEquals(CarMapNotice.LOCATION_OFF, notice(turnedOn = false))
        assertEquals(CarMapNotice.NO_POSITION, notice(hasPosition = false))
        assertEquals(CarMapNotice.NO_MAP, notice(mapMissing = true))
        assertEquals(CarMapNotice.NO_TOWERS, notice(towersFailed = true))
    }

    @Test
    fun `the cause is said before what follows from it`() {
        assertEquals(CarMapNotice.LOCATION_NOT_ALLOWED, notice(false, false, false, true, true))
        assertEquals(CarMapNotice.LOCATION_OFF, notice(true, false, false, true, true))
        assertEquals(CarMapNotice.NO_MAP, notice(mapMissing = true, towersFailed = true))
    }
}

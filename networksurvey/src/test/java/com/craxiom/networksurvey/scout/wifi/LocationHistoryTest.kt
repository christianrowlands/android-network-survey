package com.craxiom.networksurvey.scout.wifi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The phone fix nearest a capture time, none past the gap, and fixes kept at least 1 s apart. */
class LocationHistoryTest {

    private fun fix(timeMs: Long) = PhoneFix(timeMs, 1.0, 2.0, null, null, null)

    @Test
    fun `finds the fix nearest in time, before or after`() {
        val history = LocationHistory()
        listOf(1_000L, 2_000L, 4_000L).forEach { history.append(fix(it)) }

        assertEquals(1_000L, history.nearest(0)?.timeMs)
        assertEquals(2_000L, history.nearest(2_900)?.timeMs)
        assertEquals(4_000L, history.nearest(3_100)?.timeMs)
        assertEquals(4_000L, history.nearest(9_000)?.timeMs)
    }

    @Test
    fun `out of order fixes are kept in time order`() {
        val history = LocationHistory()
        listOf(1_000L, 3_000L, 2_000L).forEach { history.append(fix(it)) }

        assertEquals(2_000L, history.nearest(2_100)?.timeMs)
        assertEquals(3_000L, history.nearest(Long.MAX_VALUE)?.timeMs)
    }

    @Test
    fun `no fix is used past the gap`() {
        val history = LocationHistory()
        history.append(fix(1_000))

        assertEquals(1_000L, history.nearestWithin(31_000, 30_000)?.timeMs)
        assertNull(history.nearestWithin(31_001, 30_000))
        assertNull(LocationHistory().nearestWithin(0, 30_000))
    }

    @Test
    fun `the default history keeps 7200 fixes, two hours at one a second`() {
        val history = LocationHistory()
        for (second in 0L..LocationHistory.DEFAULT_CAPACITY) history.append(fix(second * 1_000))

        // Fixes are kept at least 1 s apart, so 7200 of them cover at least 7199 s, as on iOS
        assertEquals(7_199, LocationHistory.WINDOW_S)
        assertEquals(0L, history.nearestWithin(0, 1_000)?.timeMs)
        assertEquals(7_200_000L, history.nearest(Long.MAX_VALUE)?.timeMs)
    }

    @Test
    fun `old fixes are trimmed past the capacity`() {
        val history = LocationHistory(capacity = 8)
        for (second in 1L..20L) history.append(fix(second * 1_000))

        assertEquals(20_000L, history.nearest(Long.MAX_VALUE)?.timeMs)
        assertEquals(true, history.size <= 9)
    }

    @Test
    fun `fixes closer than a second to a kept one are skipped, so a full history still spans the window`() {
        val history = LocationHistory()
        // Ten fixes a second for three hours: far more often than the history's spacing
        for (tenth in 0L..(3 * 3_600 * 10)) history.append(fix(tenth * 100))

        val newest = history.nearest(Long.MAX_VALUE)!!.timeMs
        val oldest = history.nearest(Long.MIN_VALUE)!!.timeMs
        assertEquals(true, history.size <= LocationHistory.DEFAULT_CAPACITY + LocationHistory.DEFAULT_CAPACITY / 8)
        assertEquals(true, (newest - oldest) / 1_000 >= LocationHistory.WINDOW_S)
    }

    @Test
    fun `a late fix is skipped when it lands within a second of a kept neighbor`() {
        val history = LocationHistory()
        listOf(1_000L, 3_000L).forEach { history.append(fix(it)) }

        history.append(fix(2_500))
        history.append(fix(1_400))
        assertEquals(2, history.size)

        history.append(fix(2_000))
        assertEquals(3, history.size)
        // The same time again is skipped too
        history.append(fix(3_000))
        assertEquals(3, history.size)
    }
}

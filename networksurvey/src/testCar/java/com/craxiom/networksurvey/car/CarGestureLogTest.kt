package com.craxiom.networksurvey.car

import org.junit.Assert.assertEquals
import org.junit.Test

/** The log shows the order of the callbacks in one gesture, without a line for each of them. */
class CarGestureLogTest {
    private var now = 10_000L
    private val lines = ArrayList<String>()
    private val log = CarGestureLog({ now }, lines::add)

    @Test
    fun `each callback is logged once a gesture`() {
        repeat(100) {
            log.on("scroll")
            log.on("scale")
            now += 16
        }
        assertEquals(listOf("gesture: scroll", "gesture: scale"), lines)

        now += 1_000
        log.on("scale")
        assertEquals("gesture: scale", lines.last())
        assertEquals(3, lines.size)
    }
}

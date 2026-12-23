package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.car.CarTowerRetry.Failure
import org.junit.Assert.assertEquals
import org.junit.Test

/** Checks how long the car waits after a failed tower request. */
class CarTowerRetryTest {
    private val retry = CarTowerRetry()

    @Test
    fun `no signal is tried again soon, and at least once a minute`() {
        assertEquals(listOf(10_000L, 20_000L, 40_000L, 60_000L, 60_000L), List(5) { retry.delayAfter(Failure.NO_CONNECTION) })
    }

    @Test
    fun `a refusal from the server waits a minute, then longer up to 15 minutes`() {
        assertEquals(
            listOf(60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L), List(6) { retry.delayAfter(Failure.SERVER) }
        )
    }

    @Test
    fun `a different failure or a success starts over`() {
        retry.delayAfter(Failure.SERVER)
        assertEquals(10_000L, retry.delayAfter(Failure.NO_CONNECTION))
        assertEquals(60_000L, retry.delayAfter(Failure.SERVER))
        retry.reset()
        assertEquals(60_000L, retry.delayAfter(Failure.SERVER))
    }
}

package com.craxiom.networksurvey.car

import android.location.Location
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Which positions the car is drawn at, with the accuracies a phone reported on a real drive. */
@RunWith(RobolectricTestRunner::class)
class CarPositionGateTest {
    private var nowNanos = 1_000 * SECOND
    private val gate = CarPositionGate { nowNanos }

    @Test
    fun `the guesses before the first GPS fix are left out`() {
        for (accuracy in listOf(93f, 100f, 153f, 700f, 1000f)) assertFalse("$accuracy m", fix(accuracy))
        assertFalse(gate.known)

        assertTrue(fix(10f))
        assertTrue(gate.known)
    }

    @Test
    fun `a less exact position keeps the car moving once it was found`() {
        fix(20f)
        for (accuracy in listOf(62f, 74f, 100f)) assertTrue("$accuracy m", fix(accuracy))
        assertFalse(fix(101f))
        assertTrue("one rough guess does not lose the car", gate.known)
    }

    @Test
    fun `without a good position for a while the car is lost, and has to be found again`() {
        fix(10f)
        repeat(15) { fix(700f) }
        assertTrue(gate.known)
        fix(700f)
        assertFalse(gate.known)

        assertFalse(fix(93f))
        assertTrue(fix(50f))
        assertTrue(gate.known)
    }

    @Test
    fun `the car is lost when the positions stop coming`() {
        fix(10f)
        nowNanos += CarPositionGate.LOST_AFTER_NANOS + SECOND
        assertFalse(gate.known)
    }

    @Test
    fun `a position without an accuracy, or an old one, is not a good one`() {
        assertFalse(gate.accepts(Location("test").apply { elapsedRealtimeNanos = nowNanos }))
        assertFalse(fix(0f))
        assertFalse(fix(5f, ageNanos = 60 * SECOND))
        assertFalse(gate.known)
    }

    /** One fix, a second after the last one. */
    private fun fix(accuracy: Float, ageNanos: Long = 0): Boolean {
        nowNanos += SECOND
        return gate.accepts(Location("test").apply {
            this.accuracy = accuracy
            elapsedRealtimeNanos = nowNanos - ageNanos
        })
    }

    private companion object {
        const val SECOND = 1_000_000_000L
    }
}

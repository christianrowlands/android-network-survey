package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.car.CarTestRoad.Companion.meters
import com.craxiom.networksurvey.car.CarTestRoad.Companion.metersOf
import com.craxiom.networksurvey.car.CarTestRoad.Companion.x
import com.craxiom.networksurvey.car.CarTestRoad.Companion.y
import com.craxiom.networksurvey.util.SignalBuckets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.geojson.LineString
import org.robolectric.RobolectricTestRunner
import java.util.Random
import kotlin.math.sqrt

/** The trail reads as one clean line: a road driven twice is drawn once, with a color per stretch. */
@RunWith(RobolectricTestRunner::class)
class CarTrailTest {
    private val road = CarTestRoad()

    @Test
    fun `a road is one line in one color`() {
        road.driveTo(1_000.0, 0.0)

        assertEquals(1_000.0, metersOf(road.stretches().single().vertices), 15.0)
    }

    @Test
    fun `two passes a lane or more apart are one line in the newest color`() {
        for (offset in listOf(5.0, 8.0, 10.0, 12.0, 15.0, 18.0)) for (back in listOf(true, false)) {
            val stretches = twoPasses(offset, back)

            assertEquals("offset $offset back $back", 1_567.0, stretches.meters(), 40.0)
            assertEquals(setOf(SignalBuckets.STRONG), stretches.map { it.bucket }.toSet())
        }
    }

    @Test
    fun `two passes with real position errors are close to one line`() {
        for (seed in 1L..20L) for (offset in listOf(5.0, 10.0, 15.0)) {
            val random = Random(seed)
            val old = twoPasses(offset, back = true, wander(random), wander(random)).filter { it.bucket != SignalBuckets.STRONG }

            assertTrue("offset $offset seed $seed: ${old.meters()} m", old.meters() < 450)
            assertTrue("offset $offset seed $seed: ${old.size} pieces", old.size <= 3)
        }
    }

    @Test
    fun `a U-turn leaves one line in the newest color`() {
        road.bucket = SignalBuckets.WEAK
        road.driveTo(1_000.0, 0.0)
        road.driveTo(1_000.0, 9.0, speed = 4.0)
        road.bucket = SignalBuckets.STRONG
        road.driveTo(0.0, 9.0)

        val stretches = road.stretches()
        assertEquals(1_000.0, stretches.meters(), 90.0)
        assertTrue(stretches.filter { it.bucket == SignalBuckets.STRONG }.meters() > 900)
    }

    @Test
    fun `a crossing at a right angle keeps both roads whole`() {
        road.driveTo(600.0, 0.0)
        road.driveTo(600.0, 300.0)
        road.driveTo(300.0, 300.0)
        road.driveTo(300.0, -300.0)

        val drawn = road.stretches()
        assertEquals(1, drawn.size)
        assertEquals(1_800.0, drawn.meters(), 60.0)
    }

    @Test
    fun `a short road between two that were driven again stays`() {
        road.driveTo(400.0, 0.0)
        road.driveTo(400.0, 90.0)
        road.driveTo(0.0, 90.0)
        road.stop()
        road.placeAt(-300.0, 45.0)
        road.stand(1)
        road.placeAt(0.0, 0.0)
        road.start()
        road.driveTo(700.0, 0.0)
        road.stop()
        road.placeAt(700.0, 90.0)
        road.stand(1)
        road.start()
        road.driveTo(-100.0, 90.0)

        assertTrue(road.stretches().flatMap { it.vertices }.any { it.x in 395.0..405.0 && it.y in 35.0..55.0 })
    }

    @Test
    fun `a dead zone has no reading`() {
        road.driveTo(500.0, 0.0)
        road.bucket = SignalBuckets.UNKNOWN
        road.driveTo(1_000.0, 0.0)
        road.bucket = null
        road.driveTo(1_500.0, 0.0)
        road.bucket = SignalBuckets.GOOD
        road.driveTo(2_000.0, 0.0)

        val stretches = road.stretches()
        assertEquals(listOf(SignalBuckets.GOOD, SignalBuckets.UNKNOWN, SignalBuckets.GOOD), stretches.map { it.bucket })
        assertEquals(1_000.0, metersOf(stretches[1].vertices), 130.0)
        assertEquals(stretches[0].vertices.last(), stretches[1].vertices.first())
    }

    @Test
    fun `a newer pass without a reading keeps the color there was`() {
        road.bucket = SignalBuckets.FAIR
        road.driveTo(1_000.0, 0.0)
        road.driveTo(1_000.0, 200.0)
        road.stop()
        road.stand(1)
        road.start()
        road.bucket = SignalBuckets.UNKNOWN
        road.placeAt(1_000.0, 8.0)
        road.driveTo(0.0, 8.0)

        val again = road.stretches().filter { stretch -> stretch.vertices.all { it.y < 10 && it.x in 60.0..940.0 } }
        assertTrue(again.none { it.bucket == SignalBuckets.UNKNOWN })
        assertTrue(road.stretches().filter { it.bucket == SignalBuckets.UNKNOWN }.meters() < 60)
    }

    @Test
    fun `a stop at a light does not turn the road after it gray`() {
        road.driveTo(500.0, 0.0)
        // Too near for new points, so the last one is heard again
        road.bucket = null
        road.stand(120)
        val last = road.readings.removeLast()
        road.readings += last.copy(lastHeardMs = road.nowMs)
        road.driveTo(530.0, 0.0)
        road.bucket = SignalBuckets.GOOD
        road.driveTo(1_000.0, 0.0)

        assertEquals(listOf(SignalBuckets.GOOD), road.stretches().map { it.bucket })
    }

    @Test
    fun `a survey with nothing to color by is one plain line`() {
        road.driveTo(500.0, 0.0)

        assertEquals(listOf(CarLineStyle.SURVEYED), CarTrail.stretches(road.lines(), null).map { it.bucket })
    }

    @Test
    fun `a stronger signal is a thicker line, and only a missing one is dashed`() {
        val line = listOf(CarTestRoad.vertex(0.0, 0.0), CarTestRoad.vertex(20.0, 0.0))
        val (unread, weak, strong, plain) = CarTrail.features(
            listOf(SignalBuckets.UNKNOWN, SignalBuckets.WEAK, SignalBuckets.STRONG, CarLineStyle.SURVEYED).map { CarStretch(it, line) }
        )

        assertEquals(2, (weak.geometry() as LineString).coordinates().size)
        assertTrue(weak.getNumberProperty(CarTrail.PROP_WIDTH).toFloat() < strong.getNumberProperty(CarTrail.PROP_WIDTH).toFloat())
        assertTrue(unread.getBooleanProperty(CarTrail.PROP_UNREAD))
        listOf(weak, strong, plain).forEach { assertFalse(it.getBooleanProperty(CarTrail.PROP_UNREAD)) }
        assertNotEquals(plain.getStringProperty(CarTrail.PROP_COLOR), unread.getStringProperty(CarTrail.PROP_COLOR))
    }

    /** 1.5 km with a weak signal, then again from a little farther with a strong one, sampled at other places. */
    private fun twoPasses(
        offset: Double, back: Boolean, firstError: () -> Double = { 0.0 }, secondError: () -> Double = { 0.0 },
    ): List<CarStretch> {
        val road = CarTestRoad()
        road.bucket = SignalBuckets.WEAK
        road.driveTo(1_500.0, 0.0, error = firstError)
        road.stop()
        road.placeAt(750.0, 3_000.0)
        road.stand(60)
        road.bucket = SignalBuckets.STRONG
        road.start()
        road.placeAt(if (back) 1_567.0 else -67.0, offset)
        road.driveTo(if (back) 0.0 else 1_500.0, offset, speed = 11.0, error = secondError)
        return road.stretches()
    }

    /** The error of a phone's position in a car: 4 m, and much the same from one second to the next. */
    private fun wander(random: Random): () -> Double {
        // The two axes take turns
        val errors = doubleArrayOf(random.nextGaussian() * ERROR, random.nextGaussian() * ERROR)
        var axis = 0
        return {
            axis = 1 - axis
            errors[axis] = STEADY * errors[axis] + random.nextGaussian() * ERROR * sqrt(1 - STEADY * STEADY)
            errors[axis]
        }
    }

    private companion object {
        const val ERROR = 4.0
        const val STEADY = 0.95
    }
}

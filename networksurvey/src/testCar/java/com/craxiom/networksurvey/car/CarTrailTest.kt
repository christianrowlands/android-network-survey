package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.util.SignalBuckets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.robolectric.RobolectricTestRunner

/** The trail reads as one clean line, with a color per stretch. */
@RunWith(RobolectricTestRunner::class)
class CarTrailTest {

    @Test
    fun `points along a road are one line`() {
        val features = CarTrail.features(drive(0..3))

        assertEquals(4, (features.single().geometry() as LineString).coordinates().size)
    }

    @Test
    fun `a road driven twice is drawn once`() {
        assertEquals(1, CarTrail.features(drive(0..3) + drive(0..3, startMs = 3_600_000)).size)
    }

    @Test
    fun `the same place from two sources is one dot`() {
        val here = point(0, 0)
        val features = CarTrail.features(listOf(here, here.copy(signalBucket = SignalBuckets.UNKNOWN)))

        assertEquals(Point::class, features.single().geometry()!!::class)
    }

    @Test
    fun `separate drives are not joined`() {
        val features = CarTrail.features(listOf(point(0, 0), point(1, 1_000), point(2, 900_000), point(3, 901_000)))

        assertEquals(2, features.size)
        assertEquals(setOf(2), features.map { (it.geometry() as LineString).coordinates().size }.toSet())
    }

    @Test
    fun `a change in signal changes the color without leaving a gap`() {
        val (first, second) = CarTrail.features(drive(0..3, bucket = 5) + drive(4..8, bucket = 1, startMs = 4_000))

        assertNotEquals(first.getStringProperty(CarTrail.PROP_COLOR), second.getStringProperty(CarTrail.PROP_COLOR))
        assertEquals((first.geometry() as LineString).coordinates().last(), (second.geometry() as LineString).coordinates().first())
    }

    private fun drive(steps: IntRange, bucket: Int = 4, startMs: Long = 0) =
        steps.mapIndexed { index, step -> point(step, startMs + index * 1_000L, bucket) }

    /** A point every 111 m north, so each is its own color cell. */
    private fun point(step: Int, timeMs: Long, bucket: Int = 4) =
        SurveyTrail.Point(35.0005 + step * 0.001, -80.0, bucket, timeMs)
}

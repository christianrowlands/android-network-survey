package com.craxiom.networksurvey.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map follows the car until the driver moves it, and only the position button starts it again. */
class CarFollowTest {
    private val follow = CarFollow()
    private val visible = CarArea(400f, 0f, 1200f, 600f)

    private fun carAt(x: Float, y: Float) = follow.needsRefit(x, y, visible, EDGE)

    @Test
    fun `a drag stops following`() {
        assertTrue(follow.follows)
        follow.onDrag()
        assertFalse(follow.follows)
    }

    @Test
    fun `a pinch stops following and keeps its zoom`() {
        follow.onPinch(-2.0)

        assertFalse(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM - 2, follow.zoom, 1e-9)
    }

    @Test
    fun `the zoom buttons do not stop following`() {
        follow.onZoomButton(1.0)
        assertTrue(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM + 1, follow.zoom, 1e-9)

        repeat(30) { follow.onZoomButton(1.0) }
        assertEquals(CarFollow.MAX_ZOOM, follow.zoom, 1e-9)
    }

    @Test
    fun `the zoom buttons do not start following either`() {
        follow.onDrag()
        follow.onZoomButton(1.0)

        assertFalse(follow.follows)
    }

    @Test
    fun `the position button follows again at street level`() {
        follow.onPinch(-3.0)
        follow.recenter()

        assertTrue(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM, follow.zoom, 1e-9)
    }

    @Test
    fun `a frame is fitted again only when the car nears the edge`() {
        follow.openFrame()

        assertFalse(follow.follows)
        assertFalse(carAt(800f, 300f))
        assertTrue("under the panel", carAt(300f, 300f))
        assertTrue("near the right edge", carAt(1200f - EDGE / 2, 300f))
        assertTrue("near the bottom", carAt(800f, 600f - EDGE / 2))
    }

    @Test
    fun `a frame the driver moved is left alone until the position button`() {
        val touches = listOf<CarFollow.() -> Unit>({ onDrag() }, { onPinch(1.0) }, { onZoomButton(1.0) })
        for (touch in touches) {
            follow.openFrame()
            follow.touch()
            assertFalse(follow.fitsFrame)
            assertFalse(carAt(0f, 0f))

            follow.recenter()
            assertTrue(follow.fitsFrame)
            assertFalse(follow.follows)
        }
    }

    @Test
    fun `closing a frame follows again at the zoom from before it`() {
        follow.onZoomButton(-1.5)
        follow.openFrame()
        follow.onPinch(4.0)

        assertTrue(follow.closeFrame())
        assertTrue(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM - 1.5, follow.zoom, 1e-9)
    }

    @Test
    fun `coming back from the color list changes nothing`() {
        follow.onZoomButton(1.0)
        assertFalse(follow.closeFrame())
        assertTrue(follow.follows)

        follow.onDrag()
        assertFalse(follow.closeFrame())
        assertFalse(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM + 1, follow.zoom, 1e-9)
    }

    @Test
    fun `the home screen starting between two towers loses nothing`() {
        follow.onZoomButton(-1.0)
        follow.openFrame()
        follow.closeFrame() // popToRoot starts the home screen
        follow.openFrame() // and the next tower is pushed right after
        follow.onDrag()
        follow.closeFrame()

        assertTrue(follow.follows)
        assertEquals(CarFollow.STREET_ZOOM - 1, follow.zoom, 1e-9)
    }

    private companion object {
        const val EDGE = 24f
    }
}

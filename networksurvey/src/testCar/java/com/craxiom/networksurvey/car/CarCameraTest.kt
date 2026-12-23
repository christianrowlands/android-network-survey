package com.craxiom.networksurvey.car

import android.location.Location
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.mockito.kotlin.any
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner

/** What the driver's fingers and the car's position do to the map itself. */
@RunWith(RobolectricTestRunner::class)
class CarCameraTest {
    private val here = CameraPosition.Builder().target(LatLng(35.0, -80.0)).zoom(CarFollow.STREET_ZOOM).build()
    private val map = mock<MapLibreMap> { on { cameraPosition } doReturn here }
    private val camera = CarCamera()
    private var latitude = 35.0

    @Before
    fun setUp() {
        camera.attach(map, 800, 480, 1f)
        drive(seconds = 3)
        clearInvocations(map)
    }

    @Test
    fun `the map glides along with the car`() {
        drive(seconds = 1)

        verify(map).easeCamera(any(), any<Int>(), eq(false))
    }

    @Test
    fun `after a drag the map stays put for ten minutes, until the position button`() {
        camera.scrollBy(40f, 10f)
        verify(map).scrollBy(-40f, -10f)

        drive(seconds = 600)
        verifyStill()

        camera.recenter()
        verify(map).moveCamera(any())
        drive(seconds = 1)
        verify(map).easeCamera(any(), any<Int>(), eq(false))
    }

    @Test
    fun `after a pinch the map stays put too`() {
        camera.pinch(1.5f)
        clearInvocations(map)

        drive(seconds = 600)
        verifyStill()
    }

    @Test
    fun `the zoom buttons keep following`() {
        camera.zoomBy(1.0)
        drive(seconds = 1)

        verify(map).easeCamera(any(), any<Int>(), eq(false))
    }

    @Test
    fun `a dragged map is where the driver left it when its surface comes back`() {
        camera.scrollBy(40f, 10f)
        camera.detach()
        val next = mock<MapLibreMap> { on { cameraPosition } doReturn here }
        camera.attach(next, 800, 480, 1f)
        verify(next, atLeastOnce()).moveCamera(any())
        clearInvocations(next)

        latitude += 0.01
        camera.onPosition(location(), moving = true)
        verify(next, never()).moveCamera(any())
        verify(next, never()).easeCamera(any(), any<Int>(), any<Boolean>())
    }

    private fun verifyStill() {
        verify(map, never()).moveCamera(any())
        verify(map, never()).easeCamera(any(), any<Int>(), any<Boolean>())
    }

    private fun drive(seconds: Int) = repeat(seconds) {
        latitude += 0.0001
        camera.onPosition(location(), moving = true)
    }

    private fun location() = Location("test").also {
        it.latitude = latitude
        it.longitude = -80.0
    }
}

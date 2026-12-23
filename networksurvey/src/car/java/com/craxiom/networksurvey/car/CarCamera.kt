package com.craxiom.networksurvey.car

import android.location.Location
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.ln

/**
 * Moves the map as [CarFollow] decides. Outlives the maps it moves, since the car can replace its
 * surface at any time.
 */
class CarCamera {
    private val follow = CarFollow()
    private var map: MapLibreMap? = null
    private var area: CarArea? = null
    private var width = 0
    private var height = 0

    /** The car display's pixels per dp. */
    private var scale = 1f
    private var location: Location? = null
    private var bearing = 0f
    private var framed: List<CarTower> = emptyList()

    /** False while a new map still shows the world, before it was first moved to the car. */
    private var onCar = false

    /** Where the driver had left the map when its surface went away. */
    private var leftAt: CameraPosition? = null

    /** Takes over a new [map] of [width] by [height] pixels. */
    fun attach(map: MapLibreMap, width: Int, height: Int, scale: Float) {
        this.map = map
        this.width = width
        this.height = height
        this.scale = scale
        val left = leftAt.takeUnless { follow.follows || follow.fitsFrame }
        leftAt = null
        when {
            left != null -> {
                onCar = true
                map.moveCamera(CameraUpdateFactory.newCameraPosition(left))
            }

            location != null -> moveToCar()
            else -> map.moveCamera(CameraUpdateFactory.newLatLngZoom(WORLD_CENTER, WORLD_ZOOM))
        }
        fitFrame()
    }

    fun detach() {
        if (onCar) leftAt = map?.cameraPosition
        map = null
        onCar = false
    }

    /** The part of the map no panel covers, or null while the car has not said. */
    fun onVisibleArea(visible: CarArea?) {
        area = visible
        if (follow.follows) moveToCar() else fitFrame()
    }

    /** Moves with the car, turning the map with the road while it is [moving]. */
    fun onPosition(location: Location, moving: Boolean) {
        this.location = location
        if (moving) bearing = location.bearing
        val arriving = !onCar
        if (arriving || follow.follows) moveToCar(glide = moving && onCar)
        if (arriving || carNearsEdge()) fitFrame()
    }

    fun scrollBy(x: Float, y: Float) {
        // Moving the world map aside before the first position must not keep the car from showing
        if (onCar) follow.onDrag()
        map?.scrollBy(-x, -y)
    }

    fun pinch(factor: Float) {
        // The host reports a factor, and one zoom level doubles the scale
        if (factor > 0f) zoom(ln(factor.toDouble()) / ln(2.0), follow::onPinch)
    }

    fun zoomBy(levels: Double) = zoom(levels, follow::onZoomButton)

    fun recenter() {
        follow.recenter()
        if (follow.framed) fitFrame() else moveToCar()
    }

    /** Fits the car and [towers] on the map together, until [closeFrame]. */
    fun frame(towers: List<CarTower>) {
        framed = towers
        follow.openFrame()
        fitFrame()
    }

    /** Goes back to the car when a frame is open, and does nothing otherwise. */
    fun closeFrame() {
        if (follow.closeFrame()) moveToCar()
    }

    private fun zoom(levels: Double, rule: (Double) -> Unit) {
        if (onCar) rule(levels)
        val update = if (onCar && !follow.framed) CameraUpdateFactory.zoomTo(follow.zoom) else CameraUpdateFactory.zoomBy(levels)
        map?.moveCamera(update)
    }

    private fun carNearsEdge(): Boolean {
        val visible = area ?: return false
        val car = map?.projection?.toScreenLocation(location?.toLatLng() ?: return false) ?: return false
        return follow.needsRefit(car.x, car.y, visible, FRAME_EDGE_DP * scale)
    }

    private fun fitFrame() {
        if (!follow.fitsFrame) return
        val readyMap = map ?: return
        val padding = padding() ?: return
        val points = framed.map { LatLng(it.latitude, it.longitude) } + listOfNotNull(location?.toLatLng())
        if (points.isEmpty()) return
        val box = if (points.size > 1) LatLngBounds.Builder().includes(points).build() else null
        val margin = FRAME_MARGIN_DP * scale
        val fitted = box?.let {
            readyMap.getCameraForLatLngBounds(it, IntArray(padding.size) { side -> (padding[side] + margin).toInt() }, 0.0, 0.0)?.zoom
        }
        readyMap.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(box?.center ?: points.first())
                    .zoom((fitted ?: CarFollow.STREET_ZOOM).coerceAtMost(CarFollow.STREET_ZOOM))
                    .bearing(0.0).tilt(0.0).padding(padding).build()
            )
        )
    }

    private fun moveToCar(glide: Boolean = false) {
        val readyMap = map ?: return
        val target = location?.toLatLng() ?: return
        onCar = true
        val position = CameraPosition.Builder(readyMap.cameraPosition)
            .target(target)
            .zoom(follow.zoom)
            .bearing(bearing.toDouble())
            .tilt(FOLLOW_TILT)
        // More on top, so the car sits low and the road ahead gets the room
        padding()?.let {
            it[1] += (area?.height ?: 0f) * FOLLOW_LOWER
            position.padding(it)
        }
        val update = CameraUpdateFactory.newCameraPosition(position.build())
        // One fix a second: gliding between them keeps the map from jumping
        if (glide) readyMap.easeCamera(update, GLIDE_MS, false) else readyMap.moveCamera(update)
    }

    /** The part of the map the car's panels cover: left, top, right, bottom. */
    private fun padding(): DoubleArray? = area?.let {
        doubleArrayOf(
            it.left.toDouble(), it.top.toDouble(),
            (width - it.right).coerceAtLeast(0f).toDouble(), (height - it.bottom).coerceAtLeast(0f).toDouble()
        )
    }

    private fun Location.toLatLng() = LatLng(latitude, longitude)

    private companion object {
        /** What the map shows until the first position: street level there would be open ocean. */
        val WORLD_CENTER = LatLng(25.0, 0.0)
        const val WORLD_ZOOM = 1.0
        const val FOLLOW_TILT = 48.0
        const val FOLLOW_LOWER = 0.25
        const val FRAME_MARGIN_DP = 56

        /** Well inside [FRAME_MARGIN_DP], so a fitted frame holds for a while before the next fit. */
        const val FRAME_EDGE_DP = 24
        const val GLIDE_MS = 1_000
    }
}

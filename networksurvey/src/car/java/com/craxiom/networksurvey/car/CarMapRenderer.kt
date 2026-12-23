package com.craxiom.networksurvey.car

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.location.Location
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.craxiom.networksurvey.R
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import java.util.concurrent.atomic.AtomicLong

/**
 * Draws a MapLibre [MapView] on the car's surface through a [Presentation] on a [VirtualDisplay].
 * Every car surface gets its own map, which is destroyed with the surface. All calls are on the
 * main thread.
 *
 * @param dark whether the car currently asks for a dark map
 */
class CarMapRenderer(private val context: Context, private val dark: () -> Boolean) : SurfaceCallback {
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var map: MapLibreMap? = null
    private var layers: CarMapLayers? = null
    private var visibleArea: Rect? = null
    private var scale = 1f
    private var attribution: TextView? = null
    private var following = true
    private var framed: CarTower? = null
    private var trail: List<Feature> = emptyList()
    private var bearing = 0f
    private var lastLocation: Location? = null
    private var styleAskedMs = 0L

    /** False while a new map still shows the world, before it was first moved to the car. */
    private var onCar = false

    /** Called when a new map is ready, so the owner can draw its content again. */
    var onMapReady: () -> Unit = {}
    private val frameCount = AtomicLong()

    /** Frames drawn since the process started. */
    val frames: Long get() = frameCount.get()

    /** The area the map shows, or null until it is ready. */
    val bounds: LatLngBounds? get() = map?.takeIf { layers != null }?.projection?.visibleRegion?.latLngBounds

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        release()
        val surface = surfaceContainer.surface
        if (surface == null || surfaceContainer.width <= 0 || surfaceContainer.height <= 0) {
            CarLog.event("surface: not usable, $surfaceContainer")
            return
        }
        CarLog.event(
            "surface: #${CarLog.nextSurface()} ${surfaceContainer.width}x${surfaceContainer.height} " +
                    "dpi=${surfaceContainer.dpi}"
        )
        try {
            showMap(surfaceContainer)
        } catch (e: Exception) {
            CarLog.failure("surface: could not show the map", e)
            release()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        CarLog.event("surface: destroyed after $frames frames")
        release()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        applyPadding()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        following = false
        framed = null
        map?.scrollBy(-distanceX, -distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        // The host reports a factor, and one zoom level doubles the scale
        if (scaleFactor > 0f) zoomBy(Math.log(scaleFactor.toDouble()) / Math.log(2.0))
    }

    fun zoomBy(levels: Double) {
        map?.moveCamera(CameraUpdateFactory.zoomBy(levels))
    }

    /** Follows the car again at street level. */
    fun recenter() {
        following = true
        framed = null
        lastLocation?.let { moveTo(it, FOLLOW_ZOOM) }
    }

    /** Fits the car and [tower] on the map together, until [recenter]. */
    fun frame(tower: CarTower) {
        following = false
        framed = tower
        applyFrame()
    }

    /** True when the roads around [tower] are on the map, so [roadNear] finding none means there is none. */
    fun showsRoadsAround(tower: CarTower): Boolean {
        val source = map?.style?.getSourceAs<VectorSource>(CarMapTheme.TILES) ?: return false
        return bounds?.contains(LatLng(tower.latitude, tower.longitude)) == true &&
                source.querySourceFeatures(arrayOf(ROAD_LAYER), null).isNotEmpty()
    }

    /** Where Navigate should go for [tower]: a point on a road near it, or null when the map shows none. */
    fun roadNear(tower: CarTower): RoadPoint? {
        val source = map?.style?.getSourceAs<VectorSource>(CarMapTheme.TILES)
        val roads = source?.querySourceFeatures(arrayOf(ROAD_LAYER), null).orEmpty()
        return CarRoads.nearest(tower.latitude, tower.longitude, roads)
    }

    /** Reloads the style for the car's light or dark mode. */
    fun applyStyle() {
        val currentMap = map ?: return
        layers = null
        styleAskedMs = SystemClock.elapsedRealtime()
        val theme = CarMapTheme.of(dark())
        currentMap.setStyle(theme.styleUri) { style ->
            if (map !== currentMap) return@setStyle
            theme.applyTo(style)
            layers = CarMapLayers(context, style, theme, scale, scale * MAP_SCALE)
            attribution?.setTextColor(if (theme == CarMapTheme.DARK) ATTRIBUTION_DARK else ATTRIBUTION_LIGHT)
            CarLog.event("map: style ready, theme=$theme")
            // A new style starts empty, so put everything back at once
            lastLocation?.let(::showPosition)
            layers?.showTrail(trail)
            onMapReady()
        }
    }

    /**
     * Loads the style again when it has not arrived, such as on a drive that starts with no signal. A
     * failure drops the style's callback, so without this the map would stay blank or without layers.
     */
    fun retryStyle() {
        if (map == null || layers != null || SystemClock.elapsedRealtime() - styleAskedMs < STYLE_RETRY_MS) return
        CarLog.event("map: no style yet, asking again")
        applyStyle()
    }

    /** Draws the car, turning the map with the road once it moves fast enough to trust the bearing. */
    fun showPosition(location: Location) {
        lastLocation = location
        val moving = location.hasBearing() && location.speed > MOVING_METERS_PER_SECOND
        if (moving) bearing = location.bearing
        layers?.showPosition(location, moving) ?: return
        if (following) moveTo(location, if (onCar) null else FOLLOW_ZOOM, glide = moving && onCar)
    }

    fun showTrail(dots: List<Feature>) {
        trail = dots
        layers?.showTrail(dots)
    }

    fun showTowers(nearestFirst: List<CarTower>, selected: CarTower?, location: Location?) {
        layers?.showTowers(nearestFirst, selected, location)
    }

    fun showSelectedLine(tower: CarTower?, location: Location?) {
        layers?.showSelectedLine(tower, location)
    }

    /** Tears down the map, then the display under it. Safe to call twice. */
    fun release() {
        map = null
        onCar = false
        layers = null
        mapView?.run {
            onPause()
            onStop()
            onDestroy()
        }
        mapView = null
        attribution = null
        presentation?.dismiss()
        presentation = null
        virtualDisplay?.release()
        virtualDisplay = null
    }

    private fun showMap(container: SurfaceContainer) {
        val display = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            DISPLAY_NAME, container.width, container.height, container.dpi, container.surface, 0
        )
        virtualDisplay = display
        scale = container.dpi / BASE_DPI
        val newPresentation = Presentation(context, display.display)
        presentation = newPresentation

        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(newPresentation.context)
            .compassEnabled(false)
            // The car needs the OpenStreetMap credit as text: its "i" button cannot be tapped there
            .logoEnabled(false)
            .attributionEnabled(false)
            .pixelRatio(container.dpi / BASE_DPI * MAP_SCALE)
        val view = MapView(newPresentation.context, options)
        mapView = view
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { _, _, _ -> frameCount.incrementAndGet() }
        )
        view.addOnDidFailLoadingMapListener { CarLog.event("map: failed to load, $it") }
        view.onCreate(null)
        view.setMaximumFps(MAX_FPS)
        newPresentation.setContentView(FrameLayout(newPresentation.context).apply {
            addView(view)
            addView(attributionView(newPresentation.context))
        })
        newPresentation.show()
        view.onStart()
        view.onResume()
        view.getMapAsync { readyMap ->
            if (mapView !== view) return@getMapAsync
            map = readyMap
            lastLocation?.let { moveTo(it, FOLLOW_ZOOM) } ?: readyMap.moveCamera(CameraUpdateFactory.newLatLngZoom(WORLD_CENTER, WORLD_ZOOM))
            applyPadding()
            applyStyle()
        }
    }

    private fun applyFrame() {
        val tower = framed ?: return
        val readyMap = map ?: return
        val area = padding() ?: return
        val target = LatLng(tower.latitude, tower.longitude)
        val bounds = lastLocation?.let {
            LatLngBounds.Builder().include(target).include(LatLng(it.latitude, it.longitude)).build()
        }
        val margin = FRAME_MARGIN_DP * scale
        val fitted = bounds?.let { box ->
            readyMap.getCameraForLatLngBounds(box, IntArray(area.size) { (area[it] + margin).toInt() }, 0.0, 0.0)?.zoom
        }
        readyMap.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(bounds?.center ?: target).zoom((fitted ?: FOLLOW_ZOOM).coerceAtMost(FOLLOW_ZOOM))
                    .bearing(0.0).tilt(0.0).padding(area).build()
            )
        )
    }

    private fun moveTo(location: Location, zoom: Double?, glide: Boolean = false) {
        val readyMap = map ?: return
        if (zoom != null) onCar = true
        val position = CameraPosition.Builder(readyMap.cameraPosition)
            .target(LatLng(location.latitude, location.longitude))
            .bearing(bearing.toDouble())
            .tilt(FOLLOW_TILT)
        zoom?.let(position::zoom)
        followPadding()?.let(position::padding)
        val update = CameraUpdateFactory.newCameraPosition(position.build())
        // One fix a second: gliding between them keeps the map from jumping
        if (glide) readyMap.easeCamera(update, GLIDE_MS, false) else readyMap.moveCamera(update)
    }

    /** The part of the map the car's panels cover: left, top, right, bottom. */
    private fun padding(): DoubleArray? {
        val area = visibleArea ?: return null
        val view = mapView?.takeIf { it.width > 0 && it.height > 0 } ?: return null
        return doubleArrayOf(
            area.left.toDouble(), area.top.toDouble(),
            (view.width - area.right).coerceAtLeast(0).toDouble(), (view.height - area.bottom).coerceAtLeast(0).toDouble()
        )
    }

    /** [padding] with more on top, so the car sits low and the road ahead gets the room. */
    private fun followPadding(): DoubleArray? = padding()?.also {
        it[1] += (visibleArea?.height() ?: 0) * FOLLOW_LOWER
    }

    private fun applyPadding() {
        if (following) lastLocation?.let { moveTo(it, if (onCar) null else FOLLOW_ZOOM) } else applyFrame()
        val area = padding() ?: return
        attribution?.let { text ->
            (text.layoutParams as FrameLayout.LayoutParams).setMargins(0, 0, area[2].toInt(), area[3].toInt())
            text.requestLayout()
        }
    }

    private fun attributionView(viewContext: Context) = TextView(viewContext).apply {
        text = context.getString(R.string.car_map_credit)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, ATTRIBUTION_DP)
        val inset = (ATTRIBUTION_INSET_DP * scale).toInt()
        setPadding(inset, inset, inset, inset)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
        )
        attribution = this
    }

    private companion object {
        const val DISPLAY_NAME = "NetworkSurveyCarMap"
        const val FOLLOW_ZOOM = 14.8

        /** What the map shows until the first position: street level there would be open ocean. */
        val WORLD_CENTER = LatLng(25.0, 0.0)
        const val WORLD_ZOOM = 1.0
        const val FOLLOW_TILT = 48.0
        const val FOLLOW_LOWER = 0.25
        const val FRAME_MARGIN_DP = 56
        const val MOVING_METERS_PER_SECOND = 2.5f
        const val GLIDE_MS = 1_000
        const val STYLE_RETRY_MS = 15_000L

        /** Smooth enough for the glide, and a quarter of the work of a 120 Hz phone screen. */
        const val MAX_FPS = 30
        const val ROAD_LAYER = "transportation"
        const val BASE_DPI = 160f

        /** Map text and roads are drawn larger than on a phone, to read from the driver's seat. */
        const val MAP_SCALE = 1.35f
        const val ATTRIBUTION_DP = 9f
        const val ATTRIBUTION_INSET_DP = 5
        val ATTRIBUTION_LIGHT = Color.rgb(0x5B, 0x63, 0x72)
        val ATTRIBUTION_DARK = Color.rgb(0x8A, 0x93, 0xA0)
    }
}

package com.craxiom.networksurvey.car

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.location.Location
import android.os.SystemClock
import android.widget.FrameLayout
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import java.util.concurrent.atomic.AtomicLong

/**
 * Draws a MapLibre [MapView] on the car's surface through a [Presentation] on a [VirtualDisplay].
 * Every car surface gets its own map, which is destroyed with the surface. [CarCamera] moves it and
 * [CarMapOverlay] writes over it. All calls are on the main thread.
 *
 * @param dark whether the car currently asks for a dark map
 */
class CarMapRenderer(private val context: Context, private val dark: () -> Boolean) : SurfaceCallback {
    private val camera = CarCamera()
    private val gestures = CarGestureLog(SystemClock::elapsedRealtime, CarLog::event)
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var mapView: MapView? = null
    private var overlay: CarMapOverlay? = null
    private var map: MapLibreMap? = null
    private var layers: CarMapLayers? = null
    private var styleTheme: CarMapTheme? = null
    private var visibleArea: CarArea? = null
    private var stableArea: CarArea? = null
    private var width = 0
    private var height = 0
    private var scale = 1f
    private var trail: List<Feature> = emptyList()
    private var notice: CarMapNotice? = null
    private var lastLocation: Location? = null
    private var styleAskedMs = 0L

    /** When the map first asked for the style it still lacks, or null. */
    private var styleMissingSinceMs: Long? = null

    /** Called when a new map is ready, so the owner can draw its content again. */
    var onMapReady: () -> Unit = {}

    /** Called with the ID of the tower whose marker was tapped. */
    var onTowerTapped: (String) -> Unit = {}
    private val frameCount = AtomicLong()

    /** True while the car shows what the app draws, as far as it has said. */
    var hasSurface = false
        private set

    /** Frames drawn since the process started. */
    val frames: Long get() = frameCount.get()

    /** The area the map shows, or null until it is ready. */
    val bounds: LatLngBounds? get() = map?.takeIf { layers != null }?.projection?.visibleRegion?.latLngBounds

    /** True when the map has been without its style for longer than a usual start or theme change. */
    val mapMissing: Boolean get() = styleMissingSinceMs?.let { SystemClock.elapsedRealtime() - it > STYLE_USUAL_MS } == true

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        hasSurface = true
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
        hasSurface = false
        release()
    }

    /** The app left the screen. When it comes back, the car has to give it a surface again. */
    fun onHidden() {
        hasSurface = false
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea.toArea()
        camera.onVisibleArea(this.visibleArea)
        placeOverlay()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = stableArea.toArea()
        placeOverlay()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        gestures.on("scroll")
        camera.scrollBy(distanceX, distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        gestures.on("scale")
        camera.pinch(scaleFactor)
    }

    override fun onFling(velocityX: Float, velocityY: Float) = gestures.on("fling")

    override fun onClick(x: Float, y: Float) {
        gestures.on("click")
        towerAt(x, y)?.let(onTowerTapped)
    }

    /** The + and - buttons, which keep the map following the car. */
    fun zoomBy(levels: Double) = camera.zoomBy(levels)

    /** Follows the car again, or fits the framed towers again. */
    fun recenter() = camera.recenter()

    /** Fits the car and [towers] on the map together, until [closeFrame]. */
    fun frame(towers: List<CarTower>) = camera.frame(towers)

    /** Follows the car again after a [frame]. Leaves the map alone when there was none. */
    fun closeFrame() = camera.closeFrame()

    /** True when [tower] is on the part of the map no panel covers. */
    fun shows(tower: CarTower): Boolean {
        val place = map?.projection?.toScreenLocation(LatLng(tower.latitude, tower.longitude)) ?: return false
        return (visibleArea ?: wholeMap()).contains(place.x, place.y)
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

    /** Loads the other style if the map should now be light instead of dark, or the reverse. */
    fun onThemeChanged() {
        if (CarMapTheme.of(dark()) != styleTheme) applyStyle()
    }

    /** Loads the style, light or dark. */
    fun applyStyle() {
        val currentMap = map ?: return
        layers = null
        styleAskedMs = SystemClock.elapsedRealtime()
        if (styleMissingSinceMs == null) styleMissingSinceMs = styleAskedMs
        val theme = CarMapTheme.of(dark())
        styleTheme = theme
        overlay?.applyTheme(theme)
        currentMap.setStyle(theme.styleUri) { style ->
            if (map !== currentMap) return@setStyle
            styleMissingSinceMs = null
            theme.applyTo(style)
            layers = CarMapLayers(context, style, theme, scale, scale * MAP_SCALE)
            CarLog.event("map: style ready, theme=$theme")
            // A new style starts empty, so put everything back at once
            lastLocation?.let { layers?.showPosition(it, it.isMoving) }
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
        layers?.showPosition(location, location.isMoving)
        camera.onPosition(location, location.isMoving)
    }

    fun showTrail(dots: List<Feature>) {
        trail = dots
        layers?.showTrail(dots)
    }

    /** Says on the map why it is empty, or takes that away. */
    fun showNotice(notice: CarMapNotice?) {
        if (this.notice == notice) return
        this.notice = notice
        overlay?.showNotice(notice)
    }

    fun showTowers(marks: CarTowerMarks, location: Location?) {
        layers?.showTowers(marks, location)
    }

    fun showSelectedLine(tower: CarTower?, location: Location?) {
        layers?.showSelectedLine(tower, location)
    }

    /** Tears down the map, then the display under it. Safe to call twice. */
    fun release() {
        camera.detach()
        map = null
        layers = null
        styleMissingSinceMs = null
        mapView?.run {
            onPause()
            onStop()
            onDestroy()
        }
        mapView = null
        overlay = null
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
        width = container.width
        height = container.height
        scale = container.dpi / BASE_DPI
        val newPresentation = Presentation(context, display.display)
        presentation = newPresentation

        MapLibre.getInstance(context)
        val options = MapLibreMapOptions.createFromAttributes(newPresentation.context)
            .compassEnabled(false)
            // The car needs the OpenStreetMap credit as text: its "i" button cannot be tapped there
            .logoEnabled(false)
            .attributionEnabled(false)
            .pixelRatio(scale * MAP_SCALE)
        val view = MapView(newPresentation.context, options)
        mapView = view
        view.addOnDidFinishRenderingFrameListener(
            MapView.OnDidFinishRenderingFrameListener { _, _, _ -> frameCount.incrementAndGet() }
        )
        view.addOnDidFailLoadingMapListener { CarLog.event("map: failed to load, $it") }
        view.onCreate(null)
        view.setMaximumFps(MAX_FPS)
        val newOverlay = CarMapOverlay(newPresentation.context, scale)
        overlay = newOverlay
        newOverlay.applyTheme(CarMapTheme.of(dark()))
        newOverlay.showNotice(notice)
        placeOverlay()
        newPresentation.setContentView(FrameLayout(newPresentation.context).apply {
            addView(view)
            addView(newOverlay)
        })
        newPresentation.show()
        view.onStart()
        view.onResume()
        view.getMapAsync { readyMap ->
            if (mapView !== view) return@getMapAsync
            map = readyMap
            camera.attach(readyMap, width, height, scale)
            applyStyle()
        }
    }

    /** The stable area keeps the card and the credit still while the car's buttons come and go. */
    private fun placeOverlay() {
        overlay?.place(stableArea ?: visibleArea ?: wholeMap(), height)
    }

    private fun wholeMap() = CarArea(0f, 0f, width.toFloat(), height.toFloat())

    /** The tower whose marker was tapped. Only markers that are really drawn count. */
    private fun towerAt(x: Float, y: Float): String? {
        val readyMap = map?.takeIf { layers != null } ?: return null
        if (overlay?.covers(x, y) == true) return null
        val target = CarTowerPick.TARGET_DP * scale
        val touched = RectF(x - target / 2, y - target / 2, x + target / 2, y + target / 2)
        val markers = readyMap.queryRenderedFeatures(touched, *CarTowerLayer.TAPPABLE).mapNotNull { marker ->
            val center = marker.geometry() as? Point ?: return@mapNotNull null
            val place = readyMap.projection.toScreenLocation(LatLng(center.latitude(), center.longitude()))
            CarMarker(marker.getStringProperty(CarTowerLayer.PROP_ID), place.x, place.y)
        }
        return CarTowerPick.tapped(x, y, target, markers)
    }

    /** An empty area means the car does not know it yet. */
    private fun Rect.toArea(): CarArea? =
        if (isEmpty) null else CarArea(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    private val Location.isMoving: Boolean get() = hasBearing() && speed > MOVING_METERS_PER_SECOND

    private companion object {
        const val DISPLAY_NAME = "NetworkSurveyCarMap"
        const val MOVING_METERS_PER_SECOND = 2.5f
        const val STYLE_RETRY_MS = 15_000L
        const val STYLE_USUAL_MS = 5_000L

        /** Smooth enough for the glide, and a quarter of the work of a 120 Hz phone screen. */
        const val MAX_FPS = 30
        const val ROAD_LAYER = "transportation"
        const val BASE_DPI = 160f

        /** Map text and roads are drawn larger than on a phone, to read from the driver's seat. */
        const val MAP_SCALE = 1.35f
    }
}

package com.craxiom.networksurvey.car

import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import com.craxiom.networksurvey.util.PlmnColorMapper
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleBlur
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPadding
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The towers as beacons: each glows in its operator's color, and the one that matters most (the
 * selected one, or else the nearest) is larger with signal rings lying on the ground around it.
 * Nothing moves: Google does not allow animation on a car screen.
 *
 * @param addUnderLabels adds a layer below the map's street names
 * @param addImage registers a marker image drawn for the car display
 */
class CarTowerLayer(
    private val context: Context,
    private val style: Style,
    theme: CarMapTheme,
    private val scale: Float,
    addUnderLabels: (Layer) -> Unit,
    private val addImage: (String, Bitmap) -> Unit,
) {
    private val towers = GeoJsonSource(TOWERS)
    private val main = GeoJsonSource(MAIN)
    private val line = GeoJsonSource(LINE)
    private val lineLayer = LineLayer(LINE, LINE)

    init {
        listOf(towers, main, line).forEach(style::addSource)
        addUnderLabels(glow(TOWERS, GLOW_RADIUS, theme))
        addUnderLabels(glow(MAIN, MAIN_GLOW_RADIUS, theme))
        RINGS.forEach { (radius, opacity) ->
            addUnderLabels(CircleLayer("$MAIN-ring-${radius.toInt()}", MAIN).withProperties(
                circleOpacity(0f), circleRadius(radius), circleStrokeWidth(RING_WIDTH),
                circleStrokeColor(toColor(get(PROP_COLOR))), circleStrokeOpacity(opacity),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP)
            ))
        }
        style.addLayer(lineLayer.withProperties(lineWidth(LINE_WIDTH), lineCap(Property.LINE_CAP_ROUND), lineDasharray(arrayOf(0.2f, 2f))))
        // Nearest first: a farther marker gives way instead of piling up on a nearer one
        style.addLayer(SymbolLayer(TOWERS, TOWERS).withProperties(iconImage(get(PROP_IMAGE)), symbolSortKey(get(PROP_ORDER)), iconPadding(0f)))
        style.addLayer(SymbolLayer(MAIN, MAIN).withProperties(iconImage(get(PROP_IMAGE)), iconAllowOverlap(true), iconIgnorePlacement(false)))
    }

    /** Shows [nearestFirst], with [selected] joined to the car by a dotted line. */
    fun show(nearestFirst: List<CarTower>, selected: CarTower?, location: Location?) {
        val mainTower = selected ?: nearestFirst.firstOrNull()
        towers.setGeoJson(FeatureCollection.fromFeatures(nearestFirst.mapIndexedNotNull { order, tower ->
            if (tower.id == mainTower?.id) null else feature(tower, TOWER_DP).apply { addNumberProperty(PROP_ORDER, order) }
        }))
        main.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(mainTower?.let { feature(it, MAIN_DP) })))
        showLine(selected, location)
    }

    fun showLine(tower: CarTower?, location: Location?) {
        val path = if (tower == null || location == null) null else LineString.fromLngLats(
            listOf(Point.fromLngLat(location.longitude, location.latitude), Point.fromLngLat(tower.longitude, tower.latitude))
        )
        tower?.let { lineLayer.setProperties(lineColor(PlmnColorMapper.getColorArgb(it.mcc, it.mnc))) }
        line.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(path?.let { Feature.fromGeometry(it) })))
    }

    private fun glow(source: String, radius: Float, theme: CarMapTheme) = CircleLayer("$source-glow", source).withProperties(
        circleColor(toColor(get(PROP_COLOR))), circleRadius(radius), circleBlur(1f), circleOpacity(theme.glow)
    )

    private fun feature(tower: CarTower, sizeDp: Int): Feature {
        val image = "tower-${tower.plmn}-$sizeDp"
        if (style.getImage(image) == null) addImage(image, CarMapIcons.tower(context, tower, (sizeDp * scale).toInt()))
        return Feature.fromGeometry(Point.fromLngLat(tower.longitude, tower.latitude)).apply {
            addStringProperty(PROP_IMAGE, image)
            addStringProperty(PROP_COLOR, CarTrail.hex(PlmnColorMapper.getColorArgb(tower.mcc, tower.mnc)))
        }
    }

    private companion object {
        const val TOWERS = "car-towers"
        const val MAIN = "car-main-tower"
        const val LINE = "car-selected-line"
        const val PROP_IMAGE = "image"
        const val PROP_COLOR = "color"
        const val PROP_ORDER = "order"
        const val TOWER_DP = 32
        const val MAIN_DP = 50
        const val GLOW_RADIUS = 26f
        const val MAIN_GLOW_RADIUS = 58f
        const val RING_WIDTH = 1.8f
        const val LINE_WIDTH = 4f

        /** Radius and opacity of each signal ring, fading outward. */
        val RINGS = listOf(28f to 0.8f, 42f to 0.5f, 56f to 0.25f)
    }
}

package com.craxiom.networksurvey.car

import android.graphics.Color
import com.craxiom.networksurvey.ui.common.NsMapStyles
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionBase
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionColor
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionHeight
import org.maplibre.android.style.layers.PropertyFactory.fillExtrusionOpacity
import org.maplibre.android.style.layers.PropertyFactory.fillOutlineColor
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textTransform
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer

/**
 * The car map's colors. A driver glances at this map, so the basemap is quiet (few colors, no
 * rail, plain buildings) and leaves the contrast to the towers and the survey trail. The light and
 * dark styles share their layer names, so one set of rules recolors both.
 */
enum class CarMapTheme(
    val styleUri: String,
    private val land: String,
    private val green: String,
    private val water: String,
    private val minorRoad: String,
    private val majorRoad: String,
    private val motorway: String,
    private val roadEdge: String,
    private val motorwayEdge: String,
    private val label: String,
    private val labelHalo: String,
    private val building: String,
    private val buildingOpacity: Float,
    /** The outline that lifts the trail off the basemap. */
    val outline: Int,
    /** How strongly the trail and the towers glow: less in daylight, where it would look like a stain. */
    val glow: Float,
) {
    LIGHT(
        styleUri = "https://tiles.openfreemap.org/styles/positron",
        land = "#DDE4EC", green = "#C6E5C9", water = "#8FC8F4",
        minorRoad = "#FFFFFF", majorRoad = "#FFFFFF", motorway = "#FFCB5E",
        roadEdge = "#AEBBCB", motorwayEdge = "#D99A2B",
        label = "#3B4454", labelHalo = "#FFFFFF", building = "#E9EEF4", buildingOpacity = 0.55f,
        outline = Color.WHITE, glow = 0.45f,
    ),
    DARK(
        styleUri = NsMapStyles.OPENFREEMAP_FIORD,
        land = "#080C13", green = "#0B1915", water = "#0A2A4D",
        minorRoad = "#263449", majorRoad = "#3A4D69", motorway = "#4F6B92",
        roadEdge = "#121A25", motorwayEdge = "#22314A",
        label = "#9FB0C8", labelHalo = "#080C13", building = "#162130", buildingOpacity = 0.75f,
        outline = Color.rgb(0x05, 0x08, 0x0D), glow = 0.6f,
    );

    /** Recolors the basemap and raises its buildings. */
    fun applyTo(style: Style) {
        style.layers.forEach(::recolor)
        val buildings = FillExtrusionLayer(BUILDINGS, TILES).withSourceLayer("building").withProperties(
            fillExtrusionColor(building), fillExtrusionOpacity(buildingOpacity),
            fillExtrusionHeight(get("render_height")), fillExtrusionBase(get("render_min_height"))
        )
        buildings.minZoom = BUILDING_ZOOM
        val firstLabel = style.layers.firstOrNull { it is SymbolLayer }?.id
        if (firstLabel != null) style.addLayerBelow(buildings, firstLabel) else style.addLayer(buildings)
    }

    private fun recolor(layer: Layer) {
        val id = layer.id
        when {
            HIDDEN.any(id::startsWith) -> layer.setProperties(visibility(Property.NONE))
            layer is BackgroundLayer -> layer.setProperties(backgroundColor(land))
            layer is FillLayer -> fill(id)?.let { layer.setProperties(fillColor(it), fillOutlineColor(it)) }
            layer is LineLayer -> line(id)?.let { layer.setProperties(lineColor(it)) }
            layer is SymbolLayer -> {
                layer.setProperties(textColor(label), textHaloColor(labelHalo), textHaloWidth(LABEL_HALO_WIDTH), textTransform(Property.TEXT_TRANSFORM_NONE))
                if (id in STREET_NAMES) layer.minZoom = STREET_NAME_ZOOM
            }
        }
    }

    private fun fill(id: String): String? = when {
        id.startsWith("water") -> water
        id.startsWith("park") || id.startsWith("landcover_wood") -> green
        else -> null
    }

    private fun line(id: String): String? = when {
        id.startsWith("waterway") -> water
        id.contains("motorway") -> if (id.contains("casing")) motorwayEdge else motorway
        id.contains("major") -> if (id.contains("casing")) roadEdge else majorRoad
        id == "highway_minor" -> minorRoad
        else -> null
    }

    companion object {
        /** The map follows the car at a zoom where the basemap would still leave out street names. */
        private const val STREET_NAME_ZOOM = 12.5f
        private val STREET_NAMES = listOf("highway-name-minor", "highway-name-major", "highway_name_other")
        private const val LABEL_HALO_WIDTH = 1.6f

        /** Detail that is noise at a glance. */
        private val HIDDEN = listOf("building", "railway", "highway_path", "highway-name-path", "landuse_residential", "park_outline")

        /** The basemap's own tiles, which also hold its roads and buildings. */
        const val TILES = "openmaptiles"
        private const val BUILDINGS = "car-buildings"
        private const val BUILDING_ZOOM = 13.5f

        fun of(dark: Boolean): CarMapTheme = if (dark) DARK else LIGHT
    }
}

package com.craxiom.networksurvey.car

import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.util.DisplayMetrics
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.geojson.Feature

/**
 * Everything the app draws over the basemap, bottom to top: the survey trail, the towers, and the
 * car's position.
 *
 * @param scale the car display's pixels per dp
 * @param imageRatio the map's own pixel ratio, so marker sizes do not change with it
 */
class CarMapLayers(
    context: Context,
    private val style: Style,
    theme: CarMapTheme,
    scale: Float,
    private val imageRatio: Float,
) {
    private val firstLabel = style.layers.firstOrNull { it is SymbolLayer }?.id
    private val trail = CarTrailLayer(style, theme, ::addUnderLabels)
    private val towers = CarTowerLayer(context, style, theme, scale, ::addUnderLabels, ::addImage)
    private val position = CarPositionLayer(style, scale, ::addImage)

    fun showTrail(features: List<Feature>) = trail.show(features)

    fun showTowers(nearestFirst: List<CarTower>, selected: CarTower?, location: Location?) =
        towers.show(nearestFirst, selected, location)

    fun showSelectedLine(tower: CarTower?, location: Location?) = towers.showLine(tower, location)

    fun showPosition(location: Location, moving: Boolean) = position.show(location, moving)

    private fun addUnderLabels(layer: Layer) {
        if (firstLabel != null) style.addLayerBelow(layer, firstLabel) else style.addLayer(layer)
    }

    /** MapLibre sizes an image by its density, so this one says it was drawn for the car display. */
    private fun addImage(name: String, bitmap: Bitmap) {
        bitmap.density = (DisplayMetrics.DENSITY_DEFAULT * imageRatio).toInt()
        style.addImage(name, bitmap)
    }
}

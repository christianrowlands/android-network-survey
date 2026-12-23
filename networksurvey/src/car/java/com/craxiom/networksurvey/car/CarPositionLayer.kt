package com.craxiom.networksurvey.car

import android.graphics.Bitmap
import android.location.Location
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point

/** The car: an arrow with a beam on the road ahead while it moves, or a glowing dot. */
class CarPositionLayer(style: Style, scale: Float, addImage: (String, Bitmap) -> Unit) {
    private val source = GeoJsonSource(POSITION)
    private val beam = SymbolLayer(BEAM, POSITION)
    private val marker = SymbolLayer(POSITION, POSITION)

    init {
        val markerSize = (MARKER_DP * scale).toInt()
        addImage(IMAGE_DOT, CarMapIcons.position(markerSize, moving = false))
        addImage(IMAGE_ARROW, CarMapIcons.position(markerSize, moving = true))
        addImage(BEAM, CarMapIcons.beam((BEAM_DP * scale).toInt()))
        style.addSource(source)
        style.addLayer(
            beam.withProperties(
                iconImage(BEAM), iconAllowOverlap(true), iconIgnorePlacement(true), visibility(Property.NONE),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP)
            )
        )
        style.addLayer(
            marker.withProperties(
                iconImage(IMAGE_DOT), iconAllowOverlap(true), iconIgnorePlacement(true),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT)
            )
        )
    }

    fun show(location: Location, moving: Boolean) {
        source.setGeoJson(Point.fromLngLat(location.longitude, location.latitude))
        val turn = iconRotate(if (moving) location.bearing else 0f)
        beam.setProperties(visibility(if (moving) Property.VISIBLE else Property.NONE), turn)
        marker.setProperties(iconImage(if (moving) IMAGE_ARROW else IMAGE_DOT), turn)
    }

    private companion object {
        const val POSITION = "car-position"
        const val BEAM = "car-beam"
        const val IMAGE_DOT = "car-position-dot"
        const val IMAGE_ARROW = "car-position-arrow"
        const val MARKER_DP = 56
        const val BEAM_DP = 170
    }
}

package com.craxiom.networksurvey.car

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.geometryType
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineBlur
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection

/** The survey trail as a lit tube: a soft glow, an outline, the signal color, and a bright center. */
class CarTrailLayer(style: Style, theme: CarMapTheme, add: (Layer) -> Unit) {
    private val source = GeoJsonSource(TRAIL)

    init {
        style.addSource(source)
        add(line("$TRAIL-glow", GLOW_WIDTH).withProperties(
            lineColor(toColor(get(CarTrail.PROP_COLOR))), lineBlur(byZoom(GLOW_WIDTH * 0.7f)), lineOpacity(theme.glow),
            // Round ends would overlap where the color changes and show as bright beads
            lineCap(Property.LINE_CAP_BUTT)
        ))
        add(line("$TRAIL-outline", BODY_WIDTH + 2 * EDGE).withProperties(lineColor(theme.outline)))
        add(line(TRAIL, BODY_WIDTH).withProperties(lineColor(toColor(get(CarTrail.PROP_COLOR)))))
        add(line("$TRAIL-core", CORE_WIDTH).withProperties(lineColor(toColor(get(CarTrail.PROP_CORE))), lineOpacity(CORE_OPACITY)))
        add(CircleLayer("$TRAIL-spots", TRAIL).withFilter(eq(geometryType(), literal("Point"))).withProperties(
            circleColor(toColor(get(CarTrail.PROP_COLOR))), circleRadius(byZoom(BODY_WIDTH / 2)),
            circleStrokeColor(theme.outline), circleStrokeWidth(EDGE)
        ))
    }

    fun show(features: List<Feature>) = source.setGeoJson(FeatureCollection.fromFeatures(features))

    private fun line(id: String, width: Float) = LineLayer(id, TRAIL).withProperties(
        lineWidth(byZoom(width)), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)
    )

    private fun byZoom(size: Float) = interpolate(
        exponential(1.4f), zoom(), stop(11, size * 0.5f), stop(14, size * 0.9f), stop(17, size * 1.8f)
    )

    private companion object {
        const val TRAIL = "car-trail"
        const val GLOW_WIDTH = 26f
        const val BODY_WIDTH = 6.5f
        const val EDGE = 1.2f
        const val CORE_WIDTH = 2.2f
        const val CORE_OPACITY = 0.85f
    }
}

package com.craxiom.networksurvey.car

import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.product
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.sum
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.toNumber
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.lineBlur
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection

/**
 * The survey line: a soft glow, an outline and the signal color, thicker where the signal is
 * stronger. At night it also has a bright center. A stretch without a reading is a plain dashed line.
 */
class CarTrailLayer(style: Style, theme: CarMapTheme, add: (Layer) -> Unit) {
    private val source = GeoJsonSource(TRAIL)

    init {
        style.addSource(source)
        val color = toColor(get(CarTrail.PROP_COLOR))
        add(line("$TRAIL-unread", WIDTH).withFilter(isUnread(true)).withProperties(
            lineColor(color), lineCap(Property.LINE_CAP_BUTT), lineDasharray(arrayOf(CarLineStyle.DASH, CarLineStyle.DASH_GAP))
        ))
        add(signal("$TRAIL-glow", product(WIDTH, literal(GLOW_TIMES))).withProperties(
            lineColor(color), lineBlur(byZoom(product(WIDTH, literal(GLOW_TIMES * 0.7f)))), lineOpacity(theme.glow),
            // Round ends would overlap where the color changes and show as bright beads
            lineCap(Property.LINE_CAP_BUTT)
        ))
        add(signal("$TRAIL-outline", sum(WIDTH, literal(2 * CarLineStyle.OUTLINE_DP))).withProperties(lineColor(CarLineStyle.outline(theme))))
        add(signal(TRAIL, WIDTH).withProperties(lineColor(color)))
        // In daylight a white center would wash out the color
        if (theme == CarMapTheme.DARK) add(signal("$TRAIL-core", product(WIDTH, literal(CORE_PART))).withProperties(
            lineColor(toColor(get(CarTrail.PROP_CORE))), lineOpacity(CORE_OPACITY)
        ))
    }

    fun show(features: List<Feature>) = source.setGeoJson(FeatureCollection.fromFeatures(features))

    private fun signal(id: String, width: Expression) = line(id, width).withFilter(isUnread(false))

    private fun isUnread(unread: Boolean) = eq(get(CarTrail.PROP_UNREAD), literal(unread))

    private fun line(id: String, width: Expression) = LineLayer(id, TRAIL).withProperties(
        lineWidth(byZoom(width)), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)
    )

    private fun byZoom(size: Expression) = interpolate(
        exponential(1.4f), zoom(),
        stop(11, product(size, literal(0.5f))), stop(14, product(size, literal(0.9f))), stop(17, product(size, literal(1.8f)))
    )

    private companion object {
        const val TRAIL = "car-trail"

        /** The width of each stretch, in [CarLineStyle.widthDp]. */
        val WIDTH: Expression = toNumber(get(CarTrail.PROP_WIDTH))
        const val GLOW_TIMES = 4f
        const val CORE_PART = 0.34f
        const val CORE_OPACITY = 0.85f
    }
}

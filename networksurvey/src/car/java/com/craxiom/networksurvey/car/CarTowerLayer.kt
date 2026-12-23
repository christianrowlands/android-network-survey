package com.craxiom.networksurvey.car

import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import com.craxiom.networksurvey.ui.common.NsMapStyles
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
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.utils.ColorUtils
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The towers to draw.
 *
 * @property towers   Nearest first, or in list order when [numbered].
 * @property numbered True while the tower list is open: each marker then has its row's number.
 * @property names    The operator names to write on the map, by tower ID.
 */
data class CarTowerMarks(
    val towers: List<CarTower> = emptyList(),
    val selected: CarTower? = null,
    val numbered: Boolean = false,
    val names: Map<String, String> = emptyMap(),
)

/**
 * The towers as round markers in their operator's color. The selected one is larger and glows, with
 * signal rings lying on the ground around it. Nothing moves: Google does not allow animation on a
 * car screen.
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
    private val selected = GeoJsonSource(SELECTED)
    private val numbered = GeoJsonSource(NUMBERED)
    private val line = GeoJsonSource(LINE)
    private val lineLayer = LineLayer(LINE, LINE)

    init {
        listOf(towers, selected, numbered, line).forEach(style::addSource)
        addUnderLabels(CircleLayer("$SELECTED-glow", SELECTED).withProperties(
            circleColor(toColor(get(PROP_COLOR))), circleRadius(GLOW_RADIUS), circleBlur(1f), circleOpacity(theme.glow)
        ))
        RINGS.forEach { (radius, opacity) ->
            addUnderLabels(CircleLayer("$SELECTED-ring-${radius.toInt()}", SELECTED).withProperties(
                circleOpacity(0f), circleRadius(radius), circleStrokeWidth(RING_WIDTH),
                circleStrokeColor(toColor(get(PROP_COLOR))), circleStrokeOpacity(opacity),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP)
            ))
        }
        style.addLayer(lineLayer.withProperties(lineWidth(LINE_WIDTH), lineCap(Property.LINE_CAP_ROUND), lineDasharray(arrayOf(0.2f, 2f))))
        // Nearest first: a farther marker gives way instead of piling up on a nearer one
        style.addLayer(SymbolLayer(TOWERS, TOWERS).withProperties(
            iconImage(get(PROP_IMAGE)), symbolSortKey(get(PROP_ORDER)), iconPadding(0f),
            textField(get(PROP_NAME)), textOptional(true), textFont(NsMapStyles.TEXT_FONT_BOLD), textSize(NAME_SIZE),
            textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(NAME_OFFSET_EMS),
            textColor(theme.label), textHaloColor(theme.labelHalo), textHaloWidth(NAME_HALO_WIDTH)
        ))
        style.addLayer(SymbolLayer(SELECTED, SELECTED).withProperties(iconImage(get(PROP_IMAGE)), iconAllowOverlap(true), iconIgnorePlacement(false)))
        // Every row of the list has its marker, so these overlap, and a higher order is drawn on top
        style.addLayer(SymbolLayer(NUMBERED, NUMBERED).withProperties(
            iconImage(get(PROP_IMAGE)), iconAllowOverlap(true), iconIgnorePlacement(true), symbolSortKey(get(PROP_ORDER))
        ))
    }

    /** Shows [marks], with the selected tower joined to the car by a dotted line. */
    fun show(marks: CarTowerMarks, location: Location?) {
        val plain = if (marks.numbered) emptyList() else marks.towers.filter { it.id != marks.selected?.id }
        val listed = if (marks.numbered) marks.towers else emptyList()
        towers.show(plain.mapIndexed { order, tower ->
            feature(tower, towerImage(tower, TOWER_DP)).apply {
                addNumberProperty(PROP_ORDER, order)
                addStringProperty(PROP_NAME, marks.names[tower.id].orEmpty())
            }
        })
        selected.show(listOfNotNull(marks.selected?.let { feature(it, towerImage(it, SELECTED_DP)) }))
        numbered.show(listed.mapIndexed { index, tower ->
            feature(tower, numberedImage(tower, index + 1)).apply { addNumberProperty(PROP_ORDER, listed.size - index) }
        })
        showLine(marks.selected, location)
    }

    fun showLine(tower: CarTower?, location: Location?) {
        val path = if (tower == null || location == null) null else LineString.fromLngLats(
            listOf(Point.fromLngLat(location.longitude, location.latitude), Point.fromLngLat(tower.longitude, tower.latitude))
        )
        tower?.let { lineLayer.setProperties(lineColor(PlmnColorMapper.getColorArgb(it.mcc, it.mnc))) }
        line.show(listOfNotNull(path?.let { Feature.fromGeometry(it) }))
    }

    private fun GeoJsonSource.show(features: List<Feature>) = setGeoJson(FeatureCollection.fromFeatures(features))

    private fun towerImage(tower: CarTower, sizeDp: Int) = image("tower-${tower.plmn}-$sizeDp") {
        CarMapIcons.tower(context, tower, (sizeDp * scale).toInt())
    }

    private fun numberedImage(tower: CarTower, number: Int) = image("number-$number-${tower.plmn}") {
        CarMapIcons.numbered(tower, number, (CarMapIcons.NUMBERED_DP * scale).toInt())
    }

    /** @return [name], drawn only the first time it is used. */
    private fun image(name: String, draw: () -> Bitmap): String {
        if (style.getImage(name) == null) addImage(name, draw())
        return name
    }

    private fun feature(tower: CarTower, image: String): Feature =
        Feature.fromGeometry(Point.fromLngLat(tower.longitude, tower.latitude)).apply {
            addStringProperty(PROP_ID, tower.id)
            addStringProperty(PROP_IMAGE, image)
            addStringProperty(PROP_COLOR, ColorUtils.colorToRgbaString(PlmnColorMapper.getColorArgb(tower.mcc, tower.mnc)))
        }

    companion object {
        private const val TOWERS = "car-towers"
        private const val SELECTED = "car-selected-tower"
        private const val NUMBERED = "car-numbered-towers"
        private const val LINE = "car-selected-line"

        /** The layers whose markers a driver can tap, and the property that says which tower one is. */
        val TAPPABLE = arrayOf(TOWERS, SELECTED, NUMBERED)
        const val PROP_ID = "id"
        private const val PROP_IMAGE = "image"
        private const val PROP_COLOR = "color"
        private const val PROP_ORDER = "order"
        private const val PROP_NAME = "name"
        private const val TOWER_DP = 32
        private const val SELECTED_DP = 50
        private const val GLOW_RADIUS = 58f
        private const val RING_WIDTH = 1.8f
        private const val LINE_WIDTH = 4f

        /** 24 dp on the car screen, once the map's own scale is applied. */
        private const val NAME_SIZE = 15f
        private const val NAME_HALO_WIDTH = 1.8f
        private val NAME_OFFSET_EMS = arrayOf(0f, 0.75f)

        /** Radius and opacity of each signal ring, fading outward. */
        private val RINGS = listOf(28f to 0.8f, 42f to 0.5f, 56f to 0.25f)
    }
}

package com.craxiom.networksurvey.car

import android.graphics.Bitmap
import android.text.SpannableStringBuilder
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarSpan
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapController
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.core.graphics.drawable.IconCompat
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.util.PreferenceUtils

/** The template pieces every car screen uses, so they all look and behave the same. */
object CarTemplates {
    private const val METERS_PER_MILE = 1609.344
    private const val METERS_PER_KILOMETER = 1000.0
    private const val FEET_PER_METER = 3.28084
    private const val SMALL_MILES = 0.1
    private const val SEPARATOR = " · "

    /** Large enough to stay sharp on a high density car screen. */
    private const val SIGNAL_ICON_PX = 128

    /** [content] beside the map, with the map's own buttons and the screen's [actions]. */
    fun withMap(context: CarContext, renderer: CarMapRenderer, content: Template, actions: ActionStrip? = null): Template {
        val template = MapWithContentTemplate.Builder()
            .setContentTemplate(content)
            .setMapController(MapController.Builder().setMapActionStrip(mapButtons(context, renderer)).build())
        actions?.let(template::setActionStrip)
        return template.build()
    }

    /**
     * Pan, zoom and position. The car fades its buttons after some seconds, but only the position
     * button makes the map follow again, so that one stays.
     */
    fun mapButtons(context: CarContext, renderer: CarMapRenderer): ActionStrip = ActionStrip.Builder()
        // Without this one the car sends no touch at all
        .addAction(Action.PAN)
        .addAction(button(context, R.drawable.ic_car_zoom_in) { renderer.zoomBy(1.0) }.build())
        .addAction(button(context, R.drawable.ic_car_zoom_out) { renderer.zoomBy(-1.0) }.build())
        .addAction(button(context, R.drawable.ic_car_recenter) { renderer.recenter() }.setFlags(Action.FLAG_IS_PERSISTENT).build())
        .build()

    /**
     * What the home screen offers over the map, always in view: what the line's colors show, and the
     * tower list. The first one is also the key of the line, so it stays when there is no other choice.
     */
    fun homeActions(context: CarContext, line: CarLineState, onColor: () -> Unit, onTowers: () -> Unit): ActionStrip {
        val strip = ActionStrip.Builder()
        line.colorBy?.let { kind ->
            strip.addAction(labeled(context, icon(CarMapIcons.signalColors(SIGNAL_ICON_PX)), kind.carButton, onColor))
        }
        return strip.addAction(labeled(context, icon(context, R.drawable.ic_cell_tower_map_sdf), R.string.map_layers_towers, onTowers)).build()
    }

    fun icon(bitmap: Bitmap): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()

    fun icon(context: CarContext, resource: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(context, resource)).build()

    fun colored(text: String, color: CarColor): CharSequence =
        SpannableStringBuilder().apply { appendSpan(text, ForegroundCarColorSpan.create(color)) }

    /** "0.8 mi", in the phone app's units and the car's own format, followed by [detail]. */
    fun distance(context: CarContext, meters: Double, detail: String? = null): CharSequence =
        SpannableStringBuilder().apply {
            // The host replaces the placeholder with the formatted distance
            appendSpan(" ", DistanceSpan.create(toDistance(context, meters)))
            detail?.let { append(SEPARATOR).append(it) }
        }

    private fun toDistance(context: CarContext, meters: Double): Distance {
        if (!PreferenceUtils.useImperialUnits(context.applicationContext)) {
            return if (meters < METERS_PER_KILOMETER) Distance.create(Math.round(meters / 10) * 10.0, Distance.UNIT_METERS)
            else Distance.create(meters / METERS_PER_KILOMETER, Distance.UNIT_KILOMETERS_P1)
        }
        val miles = meters / METERS_PER_MILE
        return if (miles < SMALL_MILES) Distance.create(Math.round(meters * FEET_PER_METER / 50) * 50.0, Distance.UNIT_FEET)
        else Distance.create(miles, Distance.UNIT_MILES_P1)
    }

    private fun SpannableStringBuilder.appendSpan(text: String, span: CarSpan) =
        append(text, span, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

    private fun labeled(context: CarContext, icon: CarIcon, title: Int, onClick: () -> Unit): Action =
        Action.Builder().setIcon(icon).setOnClickListener(onClick).setTitle(context.getString(title)).setFlags(Action.FLAG_IS_PERSISTENT).build()

    private fun button(context: CarContext, resource: Int, onClick: () -> Unit): Action.Builder =
        Action.Builder().setIcon(icon(context, resource)).setOnClickListener(onClick)
}

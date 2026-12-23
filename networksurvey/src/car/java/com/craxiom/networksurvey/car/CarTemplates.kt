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

    /** [content] beside the map, with the pan, zoom and recenter buttons. */
    fun withMap(context: CarContext, renderer: CarMapRenderer, content: Template): Template {
        val buttons = ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(button(context, R.drawable.ic_car_zoom_in) { renderer.zoomBy(1.0) })
            .addAction(button(context, R.drawable.ic_car_zoom_out) { renderer.zoomBy(-1.0) })
            .addAction(button(context, R.drawable.ic_car_recenter) { renderer.recenter() })
            .build()
        return MapWithContentTemplate.Builder()
            .setContentTemplate(content)
            .setMapController(MapController.Builder().setMapActionStrip(buttons).build())
            .build()
    }

    fun icon(bitmap: Bitmap): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()

    fun icon(context: CarContext, resource: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(context, resource)).build()

    fun colored(text: String, color: CarColor): CharSequence =
        SpannableStringBuilder().apply { appendSpan(text, ForegroundCarColorSpan.create(color)) }

    /** "0.8 mi", in the phone app's units and the car's own format, after [prefix] and followed by [detail]. */
    fun distance(context: CarContext, meters: Double, detail: String? = null, prefix: String? = null): CharSequence =
        SpannableStringBuilder().apply {
            prefix?.let { append(it).append(SEPARATOR) }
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

    private fun button(context: CarContext, resource: Int, onClick: () -> Unit): Action =
        Action.Builder().setIcon(icon(context, resource)).setOnClickListener(onClick).build()
}

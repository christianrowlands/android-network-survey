package com.craxiom.networksurvey.car

import android.icu.text.CompactDecimalFormat
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.CarColor
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.Toggle
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.theme.NsPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The car home screen: one row with the survey and its switch, beside the map. Without a header, so
 * the map gets the room. The row title never changes, so a refresh never counts against the host's
 * template limit.
 */
class CarHomeScreen(carContext: CarContext, private val model: CarModel) : Screen(carContext), DefaultLifecycleObserver {

    /** What the survey is changing to while a tap is being carried out, or null. */
    private var changingTo: Boolean? = null

    init {
        lifecycle.addObserver(this)
    }

    /**
     * Coming back from the towers clears the highlight and follows the car again. Coming back from
     * any other screen leaves the map as the driver had it.
     */
    override fun onStart(owner: LifecycleOwner) {
        model.select(null)
        model.renderer.closeFrame()
    }

    override fun onGetTemplate(): Template {
        val list = ListTemplate.Builder().setSingleList(ItemList.Builder().addItem(surveyRow()).build()).build()
        val actions = CarTemplates.homeActions(carContext, model.line, onColor = ::chooseColor, onTowers = ::openTowers)
        return CarTemplates.withMap(carContext, model.renderer, list, actions)
    }

    private fun chooseColor() = screenManager.push(CarColorScreen(carContext, model.renderer, model.line, model::chooseColor))

    private fun openTowers() = screenManager.push(
        if (model.position.allowed) CarTowerListScreen(carContext, model) else CarMessageScreen.location(carContext)
    )

    private fun surveyRow(): Row {
        val state = model.survey.gateway?.state?.value
        val counts = counts()
        val status = CarSurveyStatus.of(state, counts.values.sum())
        val recording = state?.isRecording == true
        val color = when {
            !recording -> NsPalette.Light.Ink2
            status == CarSurveyStatus.Surveying -> NsPalette.Status.GreenLight
            else -> NsPalette.Status.AmberLight
        }
        val row = Row.Builder().setTitle(text(R.string.nav_survey))
            .setImage(badge(color.toArgb(), R.drawable.ic_notification_survey), Row.IMAGE_TYPE_LARGE)
            .setToggle(
                Toggle.Builder(::change)
                    .setChecked(changingTo ?: recording)
                    .setEnabled(state != null && changingTo == null)
                    .build()
            )
        val plan = model.plan
        if (recording) {
            row.addText(changeText() ?: statusText(status))
            detailText(status, counts)?.let(row::addText)
        } else if (state == null || plan == null) {
            row.addText(changeText() ?: statusText(status))
        } else {
            // The switch already says it is off, so the text says which survey it turns on
            val what = CarPlanText.what(carContext.resources, plan)
            val changing = changeText()
            if (changing != null) row.addText(changing).addText(what)
            else row.addText(what).addText(CarPlanText.where(carContext.resources, plan, anyDestinationAllowed(state)))
        }
        return row.build()
    }

    private fun anyDestinationAllowed(state: SurveyRuntimeState): Boolean = Destination.entries.any(state.policy::isDestinationAvailable)

    private fun counts(): Map<RecordType, Long> {
        val gateway = model.survey.gateway ?: return emptyMap()
        return if (CarSurveyStatus.countsCommunityOnly(gateway.state.value)) gateway.communityCounts() else gateway.counts()
    }

    /** "Starting" or "Finishing" while a tap is being carried out. */
    private fun changeText(): String? =
        changingTo?.let { text(if (it) R.string.car_survey_starting else R.string.car_survey_finishing) }

    private fun statusText(status: CarSurveyStatus): CharSequence = when (status) {
        CarSurveyStatus.Unknown -> text(R.string.car_survey_unknown)
        CarSurveyStatus.Stopped -> text(R.string.car_survey_stopped)
        CarSurveyStatus.Waiting -> attention(text(R.string.car_survey_no_records))
        CarSurveyStatus.Surveying -> CarTemplates.colored(text(R.string.survey_badge_recording), CarColor.GREEN)
        CarSurveyStatus.NotUploading -> attention(text(R.string.survey_status_not_uploading))
        is CarSurveyStatus.Stalled -> attention(text(R.string.car_survey_stalled))
        CarSurveyStatus.PausedInPrivacyZone, CarSurveyStatus.PausedForConnection, is CarSurveyStatus.PausedForBattery ->
            attention(text(R.string.survey_badge_paused))
    }

    /** The second line: why the survey is held up, or what it has recorded. Short, since a wrapped line makes the panel jump. */
    private fun detailText(status: CarSurveyStatus, counts: Map<RecordType, Long>): String? = when (status) {
        is CarSurveyStatus.Stalled -> text(R.string.car_survey_stalled_minutes, status.minutes)
        CarSurveyStatus.Waiting -> null
        CarSurveyStatus.PausedInPrivacyZone -> text(R.string.car_survey_paused_zone)
        CarSurveyStatus.PausedForConnection -> text(R.string.survey_status_cant_connect)
        is CarSurveyStatus.PausedForBattery -> text(R.string.survey_plate_battery_low_title, status.level)
        else -> countsText(counts)
    }

    /**
     * How many different Wi-Fi networks and cells the survey found, or its records when it looks for
     * neither: a type left out is never shown as 0.
     */
    private fun countsText(counts: Map<RecordType, Long>): String {
        val survey = model.survey.gateway ?: return ""
        val types = survey.state.value.recordTypes
        val found = survey.finds()?.uniqueCounts().orEmpty()
        val networks = text(R.string.car_survey_networks, shortCount(found[RecordType.WIFI]))
        val cells = countText(R.plurals.car_survey_cells, found[RecordType.CELLULAR])
        return when {
            RecordType.WIFI in types && RecordType.CELLULAR in types -> text(R.string.car_survey_counts, networks, cells)
            RecordType.WIFI in types -> networks
            RecordType.CELLULAR in types -> cells
            else -> countText(R.plurals.survey_records_count, counts.values.sum())
        }
    }

    private fun change(start: Boolean) = change(start) { if (start) model.survey.start() else { model.survey.stop(); null } }

    private fun change(start: Boolean, command: suspend () -> CarStartOutcome?) {
        if (changingTo != null) return
        changingTo = start
        invalidate()
        lifecycleScope.launch {
            val outcome = try {
                command()
            } finally {
                changingTo = null
            }
            invalidate()
            when (outcome) {
                CarStartOutcome.NEEDS_DESTINATION -> screenManager.push(CarMessageScreen.saveOnPhone(carContext) {
                    change(start = true) { model.survey.saveOnPhoneAndStart() }
                })

                CarStartOutcome.FAILED -> screenManager.push(CarMessageScreen.startFailed(carContext))
                CarStartOutcome.STARTED -> CarPlanText.leftOut(carContext.resources, model.survey.leftOut())?.let {
                    CarToast.makeText(carContext, it, CarToast.LENGTH_LONG).show()
                }

                null -> Unit
            }
        }
    }

    private fun countText(plural: Int, count: Long?): String =
        carContext.resources.getQuantityString(plural, (count ?: 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), shortCount(count))

    /** "840", "8.4K" or "12K": a longer count would wrap, and the whole panel would jump. */
    private fun shortCount(count: Long?): String =
        CompactDecimalFormat.getInstance(Locale.getDefault(), CompactDecimalFormat.CompactStyle.SHORT).format(count ?: 0)

    private fun attention(text: String) = CarTemplates.colored(text, CarColor.YELLOW)

    private fun badge(color: Int, icon: Int) =
        CarTemplates.icon(CarMapIcons.badge(carContext, color, icon, ROW_IMAGE_PX, ring = false))

    private fun text(resource: Int, vararg values: Any): String = carContext.getString(resource, *values)

    companion object {
        /** Large enough to stay sharp on a high density car screen. */
        const val ROW_IMAGE_PX = 128
    }
}

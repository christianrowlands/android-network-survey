package com.craxiom.networksurvey.car

import android.icu.text.CompactDecimalFormat
import android.location.Location
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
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
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.theme.NsPalette
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The car home screen: the towers nearby, and the survey with Start and Stop, beside the map. Two
 * rows keep the panel short, so the map gets the room. Row titles never change, so a refresh never counts against the
 * host's template limit.
 */
class CarHomeScreen(carContext: CarContext, private val model: CarModel) : Screen(carContext), DefaultLifecycleObserver {

    /** What the survey is changing to while a tap is being carried out, or null. */
    private var changingTo: Boolean? = null

    init {
        lifecycle.addObserver(this)
    }

    /** Coming back from a tower's details clears its highlight and follows the car again. */
    override fun onStart(owner: LifecycleOwner) {
        model.select(null)
        model.renderer.recenter()
    }

    override fun onGetTemplate(): Template {
        val rows = ItemList.Builder().addItem(towersRow()).addItem(surveyRow()).build()
        val list = ListTemplate.Builder()
            .setHeader(
                Header.Builder().setTitle(text(R.string.app_name)).setStartHeaderAction(Action.APP_ICON).build()
            )
            .setSingleList(rows)
            .build()
        return CarTemplates.withMap(carContext, model.renderer, list)
    }

    /** Opens the towers, nearest first. The icon has the nearest tower's operator color. */
    private fun towersRow(): Row {
        val row = Row.Builder().setTitle(text(R.string.car_towers))
        val tower = model.towers.towers.firstOrNull()
        val location = model.position.latest
        if (tower == null || location == null) {
            if (!model.position.allowed) row.setBrowsable(true)
                .setOnClickListener { screenManager.push(CarMessageScreen.location(carContext)) }
            return row.addText(noTowersText())
                .setImage(badge(NsPalette.Light.Ink2.toArgb(), R.drawable.ic_cell_tower_map_sdf), Row.IMAGE_TYPE_LARGE)
                .build()
        }
        return row
            .addText(nearestText(tower, location))
            .setImage(
                CarTemplates.icon(CarMapIcons.tower(carContext, tower, ROW_IMAGE_PX, ring = false)), Row.IMAGE_TYPE_LARGE
            )
            .setBrowsable(true)
            .setOnClickListener { screenManager.push(CarTowerListScreen(carContext, model)) }
            .build()
    }

    /** "T-Mobile · 0.5 mi", or "Nearest · 0.5 mi" until the operator's name is known. */
    private fun nearestText(tower: CarTower, location: Location): CharSequence = CarTemplates.distance(
        carContext, tower.metersFrom(location), prefix = model.towers.knownName(tower) ?: text(R.string.car_nearest)
    )

    private fun noTowersText(): String = text(
        when {
            !model.position.allowed -> R.string.car_position_not_allowed
            !model.position.turnedOn -> R.string.car_position_off
            model.position.latest == null -> R.string.car_position_waiting
            model.towers.failed -> R.string.car_towers_failed
            model.towers.loaded -> R.string.car_towers_none
            else -> R.string.car_towers_loading
        }
    )

    private fun surveyRow(): Row {
        val state = model.survey.gateway?.state?.value
        val counts = counts()
        val status = CarSurveyStatus.of(state, counts.values.sum())
        val recording = state?.isRecording == true
        val color = when {
            !recording -> NsPalette.Light.Ink2
            status == CarSurveyStatus.Running -> NsPalette.Status.GreenLight
            else -> NsPalette.Status.AmberLight
        }
        val row = Row.Builder().setTitle(text(R.string.car_survey))
            .setImage(badge(color.toArgb(), R.drawable.ic_notification_survey), Row.IMAGE_TYPE_LARGE)
            .addText(statusText(status))
            .setToggle(
                Toggle.Builder(::change)
                    .setChecked(changingTo ?: recording)
                    .setEnabled(state != null && changingTo == null)
                    .build()
            )
        return row.addText(if (recording) detailText(status, counts) else text(R.string.car_survey_about)).build()
    }

    private fun counts(): Map<RecordType, Long> {
        val gateway = model.survey.gateway ?: return emptyMap()
        return if (CarSurveyStatus.countsCommunityOnly(gateway.state.value)) gateway.communityCounts() else gateway.counts()
    }

    private fun statusText(status: CarSurveyStatus): CharSequence {
        changingTo?.let { return text(if (it) R.string.car_survey_starting else R.string.car_survey_finishing) }
        return when (status) {
            CarSurveyStatus.Unknown -> text(R.string.car_survey_unknown)
            CarSurveyStatus.Stopped -> text(R.string.car_survey_stopped)
            CarSurveyStatus.Waiting -> attention(text(R.string.car_survey_waiting))
            CarSurveyStatus.Running -> CarTemplates.colored(text(R.string.car_survey_running), CarColor.GREEN)
            CarSurveyStatus.NotUploading -> attention(text(R.string.car_survey_not_uploading))
            is CarSurveyStatus.Stalled -> attention(text(R.string.car_survey_stalled))
            CarSurveyStatus.PausedInPrivacyZone, is CarSurveyStatus.PausedForBattery -> attention(text(R.string.car_survey_paused))
        }
    }

    /** The second line: why the survey is held up, or what it has recorded. Short, since a wrapped line makes the panel jump. */
    private fun detailText(status: CarSurveyStatus, counts: Map<RecordType, Long>): String = when (status) {
        is CarSurveyStatus.Stalled -> text(R.string.car_survey_stalled_minutes, status.minutes)
        CarSurveyStatus.Waiting -> text(R.string.car_survey_no_records)
        CarSurveyStatus.PausedInPrivacyZone -> text(R.string.car_survey_paused_zone)
        is CarSurveyStatus.PausedForBattery -> text(R.string.car_survey_paused_battery, status.level)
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
        val networks = shortCount(found[RecordType.WIFI])
        val cells = shortCount(found[RecordType.CELLULAR])
        return when {
            RecordType.WIFI in types && RecordType.CELLULAR in types -> text(R.string.car_survey_counts, networks, cells)
            RecordType.WIFI in types -> text(R.string.car_survey_networks, networks)
            RecordType.CELLULAR in types -> text(R.string.car_survey_cells, cells)
            else -> text(R.string.car_survey_records, shortCount(counts.values.sum()))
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
                CarStartOutcome.STARTED, null -> Unit
            }
        }
    }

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

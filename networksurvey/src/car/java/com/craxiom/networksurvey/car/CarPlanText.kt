package com.craxiom.networksurvey.car

import android.content.res.Resources
import androidx.car.app.model.CarText
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.status.LeftOutItem
import com.craxiom.networksurvey.ui.survey.SurveyEventMessages
import com.craxiom.networksurvey.ui.survey.components.labelRes
import com.craxiom.networksurvey.ui.survey.model.AttentionItemUi
import com.craxiom.networksurvey.ui.survey.model.SurveyUiStateMapper

/** Says before Start which survey it is: what it collects and where that goes, in the phone app's words. */
object CarPlanText {
    /** What fits beside the switch. The car wraps longer text, and the panel would cover the map. */
    private const val LINE_LENGTH = 16
    private const val MAX_LINES = 2

    /** "Cellular, Wi-Fi", or what to choose when nothing is. */
    fun what(resources: Resources, plan: SurveyPlan): CarText {
        // A plan that can't start still says what was chosen; the other line says what is missing
        val types = listed(if (plan.destinations.isEmpty()) plan.asked.recordTypes else plan.recordTypes)
        return when {
            types.isNotEmpty() -> CarText.create(shortened(resources, types.map { resources.getString(it.labelRes) }) { it })

            plan.destinations.isNotEmpty() -> CarText.create(resources.getString(R.string.survey_device_status_only))
            else -> CarText.create(resources.getString(R.string.survey_block_no_types))
        }
    }

    /**
     * "To Log files, NS Analytics", or why Start would have nowhere to send anything.
     *
     * @param anyAllowed false when the organization turned every destination off
     */
    fun where(resources: Resources, plan: SurveyPlan, anyAllowed: Boolean): CarText {
        if (plan.destinations.isEmpty()) return CarText.create(whyNowhere(resources, plan, anyAllowed))
        return CarText.create(to(resources, plan.destinations))
    }

    /** "Left out: Bluetooth, MQTT stream", or null when the survey got everything it asked for. */
    fun leftOut(resources: Resources, items: List<LeftOutItem>): String? {
        val names = items.mapNotNull {
            when (it) {
                is LeftOutItem.Type -> it.type.labelRes
                is LeftOutItem.Dest -> it.destination.labelRes
                is LeftOutItem.Scout -> null // Still in the survey, and records once the Scout is back
            }
        }
        if (names.isEmpty()) return null
        return resources.getString(
            R.string.car_left_out, names.joinToString(resources.getString(R.string.survey_list_separator), transform = resources::getString)
        )
    }

    private fun whyNowhere(resources: Resources, plan: SurveyPlan, anyAllowed: Boolean): String {
        val type = plan.typeProblems.entries.firstOrNull()
        val place = plan.destinationProblems.entries.firstOrNull { it.value in FIXED_IN_SETTINGS }
        return when {
            !anyAllowed -> resources.getString(R.string.survey_block_organization_all_off)
            plan.asked.destinations.isEmpty() -> resources.getString(R.string.survey_block_no_destinations)
            place != null -> SurveyEventMessages.itemText(resources, AttentionItemUi.Dest(place.key, place.value))
            type != null -> SurveyEventMessages.itemText(resources, AttentionItemUi.Type(type.key, type.value))
            plan.asked.recordTypes.isEmpty() -> to(resources, plan.asked.destinations)
            else -> resources.getString(R.string.survey_block_nothing_delivered)
        }
    }

    private fun to(resources: Resources, places: Set<Destination>): String =
        shortened(resources, places.sortedBy { it.ordinal }.map { resources.getString(it.labelRes) }) {
            resources.getString(R.string.car_plan_to, it)
        }

    /** In the phone's order, without Phone state when it comes with Cellular anyway. */
    private fun listed(types: Set<RecordType>): List<RecordType> =
        SurveyUiStateMapper.ordered(if (RecordType.CELLULAR in types) types - RecordType.PHONE_STATE else types)

    /** Every name when they fit in the row, or as many as fit and how many more there are. */
    private fun shortened(resources: Resources, names: List<String>, sentence: (String) -> String): String {
        val separator = resources.getString(R.string.survey_list_separator)
        for (count in names.size downTo 1) {
            val shown = names.take(count).joinToString(separator)
            val text = sentence(
                if (count == names.size) shown else resources.getString(R.string.car_plan_more, shown, names.size - count)
            )
            if (count == 1 || linesOf(text) <= MAX_LINES) return text
        }
        return ""
    }

    private fun linesOf(text: String): Int {
        var lines = 1
        var length = 0
        for (word in text.split(' ')) {
            if (length > 0 && length + 1 + word.length > LINE_LENGTH) {
                lines++
                length = 0
            }
            length += word.length + if (length > 0) 1 else 0
        }
        return lines
    }

    private val FIXED_IN_SETTINGS = setOf(SkipReason.NOT_CONFIGURED, SkipReason.NOT_REGISTERED, SkipReason.NO_UPLOAD_TARGET)
}

package com.craxiom.networksurvey.ui.cellular.model

import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity

/** Accumulates the identities in view for the provider, cell, and area legends. */
internal class SurveyedPointLegendBuilder(private val mode: SurveyedPointColorMode) {
    private val counts = LinkedHashMap<String, Int>()
    private val labels = HashMap<String, String>()
    private val cells = HashMap<String, CellRef>()
    val plmns = HashSet<String>()
    val size: Int get() = counts.size

    fun add(point: SurveyedPointEntity) {
        point.plmn?.let { plmns.add(it) }
        val key = when (mode) {
            SurveyedPointColorMode.PROVIDER -> point.plmn
            SurveyedPointColorMode.CELL -> point.cellId
            SurveyedPointColorMode.AREA -> SurveyedPointFeatures.areaKey(point.plmn, point.area)
            else -> null
        } ?: return
        counts[key] = (counts[key] ?: 0) + 1
        if (key !in labels) labelFor(point)?.let { labels[key] = it }
        if (key !in cells) cellFor(point)?.let { cells[key] = it }
    }

    fun add(key: String?, count: Int) {
        if (key == null) return
        if (mode == SurveyedPointColorMode.PROVIDER) plmns.add(key)
        counts[key] = (counts[key] ?: 0) + count
    }

    fun top(limit: Int): List<SurveyedPointLegendKey> =
        counts.entries.sortedByDescending { it.value }.take(limit)
            .map { SurveyedPointLegendKey(it.key, labels[it.key], it.value, cells[it.key]) }

    private fun labelFor(point: SurveyedPointEntity): String? = when (mode) {
        SurveyedPointColorMode.PROVIDER, SurveyedPointColorMode.AREA -> point.provider
        else -> null
    }

    /** The LTE or NR cell, whose eNB or gNB and sector the cell legend shows under the cell. */
    private fun cellFor(point: SurveyedPointEntity): CellRef? =
        if (mode == SurveyedPointColorMode.CELL) CellRef.of(point) else null
}


package com.craxiom.networksurvey.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.cellular.baseStationSectorText
import com.craxiom.networksurvey.ui.cellular.model.CellRef
import com.craxiom.networksurvey.ui.cellular.rememberBaseStationSector

/*
 * The words the Map's serving-cell card uses for a cell's band and identity, shared with the New
 * towers page so a tower reads the same in both places.
 */

/** Joins the parts of a cell line ("Mint · LTE Band 66 · -79 dBm"). */
internal const val CELL_PART_SEPARATOR = " · "

/** "Band 66" for an LTE band, the NR designators ("n78") as they are, or null when neither is known. */
@Composable
internal fun bandText(lteBand: Int?, nrBands: String?): String? =
    lteBand?.let { stringResource(R.string.map_card_band_lte, it) } ?: nrBands

/**
 * "eNB 100000 · Sector 3" for an LTE cell, "gNB 4567 · Sector 21" for an NR cell on a network with
 * a gNB ID length, "NCI 123" or "CID 123" for the others, or null when none is known. See
 * [CellRef] and [ServingCellSummary.identityOf].
 */
@Composable
internal fun cellIdentityText(cell: CellRef?, identity: CellMetric?): String? =
    rememberBaseStationSector(cell)?.let { baseStationSectorText(it) }
        ?: identity?.let { "${it.label} ${it.value}" }

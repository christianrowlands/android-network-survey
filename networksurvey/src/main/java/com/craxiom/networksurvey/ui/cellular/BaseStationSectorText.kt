package com.craxiom.networksurvey.ui.cellular

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.data.GnbIdLengthStore
import com.craxiom.networksurvey.ui.cellular.model.BaseStationSector
import com.craxiom.networksurvey.ui.cellular.model.CellRef
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths

/*
 * How screens show a cell's base station and sector: "eNB 100000 · Sector 3" for LTE, and
 * "gNB 4567 · Sector 21" for NR on a network with a gNB ID length, set by the user or suggested.
 */

/**
 * @return The gNB ID lengths to split NCIs with (the user's over the suggestions while those are
 * on), redrawing the caller when either changes.
 */
@Composable
fun rememberGnbIdLengths(): GnbIdLengths {
    val context = LocalContext.current
    val lengths = remember(context) { GnbIdLengthStore.effectiveLengths(context) }
    return lengths.collectAsStateWithLifecycle().value
}

/** @return The cell's base station and sector, or null when it cannot be split. */
@Composable
fun rememberBaseStationSector(cell: CellRef?): BaseStationSector? {
    val lengths = rememberGnbIdLengths()
    return cell?.split(lengths)
}

/** "eNB 100000 · Sector 3" or "gNB 4567 · Sector 21". */
@Composable
fun baseStationSectorText(split: BaseStationSector): String = stringResource(
    if (split.isNr) R.string.survey_point_gnb_sector else R.string.survey_point_enb_sector,
    split.baseStation,
    split.sector,
)

/**
 * [baseStationSectorText] for a detail screen, which also says when the gNB ID length is a
 * suggestion: "gNB 4567 · Sector 21 · Suggested".
 */
@Composable
fun baseStationSectorDetailText(split: BaseStationSector): String {
    val text = baseStationSectorText(split)
    return if (split.suggested) stringResource(R.string.dot_join, text, stringResource(R.string.gnb_id_suggested)) else text
}

/** "eNB ID", "gNB ID" or "gNB ID · Suggested", for a list of label and value pairs. */
@StringRes
fun baseStationLabel(split: BaseStationSector): Int = when {
    !split.isNr -> R.string.enb_id_label
    split.suggested -> R.string.gnb_id_suggested_label
    else -> R.string.gnb_id_label
}

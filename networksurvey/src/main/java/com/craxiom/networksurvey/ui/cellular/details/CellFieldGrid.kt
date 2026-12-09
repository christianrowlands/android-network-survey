package com.craxiom.networksurvey.ui.cellular.details

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.data.band.BandTapTarget
import com.craxiom.networksurvey.ui.cellular.details.model.BandDisplay
import com.craxiom.networksurvey.ui.cellular.details.model.CellField
import com.craxiom.networksurvey.ui.cellular.details.model.CellFieldKind
import com.craxiom.networksurvey.ui.cellular.details.model.GnbTapTarget
import com.craxiom.networksurvey.ui.cellular.details.model.ValueUnit
import com.craxiom.networksurvey.ui.common.NsValueCell
import com.craxiom.networksurvey.ui.common.NsValueGrid
import com.craxiom.networksurvey.ui.common.copyOnLongPress
import com.craxiom.networksurvey.ui.common.signalBucketWord
import com.craxiom.networksurvey.ui.common.signalTextColor

/**
 * The cellular values as the prototype lays them out: each value over its uppercase label,
 * centered, four to a row, dropping to three or two when the width, the font scale or a long value
 * (an 11-digit NR CID, "27500.040 MHz") needs it, so a number is never broken across lines. A Band
 * shows its number with its name on a line under it. Long press copies a value; a Band value opens
 * the band reference ("BAND ›") and a gNB ID opens its network's gNB ID length ("GNB ID ›"), which
 * an NR cell without a length offers as "Set length".
 */
@Composable
fun CellFieldGrid(
    fields: List<CellField>,
    onCopy: (label: String, value: String) -> Unit,
    onBandClick: (BandTapTarget) -> Unit,
    modifier: Modifier = Modifier,
    onGnbClick: (GnbTapTarget) -> Unit = {},
) {
    NsValueGrid(fields, modifier) { field, cellModifier ->
        FieldCell(field, onCopy, onBandClick, onGnbClick, cellModifier)
    }
}

/** What a tap on a value does, with the words TalkBack offers for it. */
private class FieldTap(val label: String, val action: () -> Unit)

@Composable
private fun FieldCell(
    field: CellField,
    onCopy: (String, String) -> Unit,
    onBandClick: (BandTapTarget) -> Unit,
    onGnbClick: (GnbTapTarget) -> Unit,
    modifier: Modifier,
) {
    val label = stringResource(fieldLabel(field.kind))
    val band = field.bandTarget?.takeUnless { it.isEmpty }
    val gnb = field.gnbTarget
    val setLength = gnb != null && field.value == null
    val text = if (setLength) stringResource(R.string.gnb_id_set_length) else fieldText(field)
    val bandDisplay = if (field.kind == CellFieldKind.BAND) BandDisplay.of(field) else null
    val copyLabel = stringResource(R.string.cellular_copy_action)
    // A copied gNB ID carries its length, so the pasted number cannot be read with another split
    val copyText = gnb?.gnbIdBits?.let { stringResource(R.string.gnb_id_copy_format, text, it) } ?: text
    val copy = if (field.value != null) ({ onCopy(label, copyText) }) else null
    val tap = when {
        band != null -> FieldTap(stringResource(R.string.cellular_band_open)) { onBandClick(band) }
        gnb != null -> FieldTap(stringResource(R.string.gnb_id_length_open)) { onGnbClick(gnb) }
        else -> null
    }
    val labelColor = if (tap != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    NsValueCell(
        value = bandDisplay?.band ?: text,
        label = label,
        modifier = modifier.cellGestures(tap, copyLabel, copyText, copy),
        valueColor = when {
            setLength -> MaterialTheme.colorScheme.primary
            field.bucket != null && field.value != null -> signalTextColor(field.bucket)
            else -> MaterialTheme.colorScheme.onSurface
        },
        spoken = if (setLength) "$label, $text" else fieldSpoken(label, field),
        detail = bandDisplay?.name,
        labelColor = labelColor,
        labelTrailing = if (tap == null) null else {
            {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right_small),
                    contentDescription = null,
                    tint = labelColor,
                    // The label's line height, so the chevron grows with the label's text.
                    modifier = Modifier.size(with(LocalDensity.current) { MaterialTheme.typography.labelSmall.lineHeight.toDp() }),
                )
            }
        },
    )
}

/**
 * A Band or gNB ID value acts on a tap; every reported value copies on a long press. Values that
 * do nothing on a tap get no click action, so TalkBack does not offer one.
 */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.cellGestures(
    tap: FieldTap?,
    copyLabel: String,
    copyValue: String,
    copy: (() -> Unit)?,
): Modifier = when {
    tap != null -> combinedClickable(
        onClickLabel = tap.label,
        onLongClickLabel = copyLabel,
        onLongClick = copy,
        onClick = tap.action,
    )

    copy != null -> copyOnLongPress(copyLabel, copyValue, copy)

    else -> this
}

/** @return The value with its unit ("-79 dBm"), or "--" when the phone did not report it. */
@Composable
fun fieldText(field: CellField): String {
    val value = field.value ?: return stringResource(R.string.signal_none)
    return when (field.unit) {
        ValueUnit.NONE -> value
        ValueUnit.DBM -> stringResource(R.string.dbm_value_label, value)
        ValueUnit.DB -> stringResource(R.string.db_value_label, value)
        ValueUnit.MHZ -> stringResource(R.string.mhz_value_label, value)
    }
}

/** @return What TalkBack reads for a value: "RSRP, -79 dBm, strong". */
@Composable
internal fun fieldSpoken(label: String, field: CellField): String {
    val parts = mutableListOf(label, fieldText(field))
    if (field.value != null) signalBucketWord(field.bucket)?.let { parts += stringResource(it) }
    return parts.joinToString(", ")
}

/** @return The label of a value, the same terms the old details screen used. */
@StringRes
fun fieldLabel(kind: CellFieldKind): Int = when (kind) {
    CellFieldKind.RSSI -> R.string.rssi_label
    CellFieldKind.RSCP -> R.string.rscp_label
    CellFieldKind.RSRP -> R.string.rsrp_label
    CellFieldKind.RSRQ -> R.string.rsrq_label
    CellFieldKind.SNR -> R.string.snr_label
    CellFieldKind.CQI -> R.string.cqi_label
    CellFieldKind.SS_RSRP -> R.string.ss_rsrp_label
    CellFieldKind.SS_RSRQ -> R.string.ss_rsrq_label
    CellFieldKind.SS_SINR -> R.string.ss_sinr_label
    CellFieldKind.PLMN -> R.string.mcc_mnc_label
    CellFieldKind.TAC -> R.string.tac_label
    CellFieldKind.LAC -> R.string.lac_label
    CellFieldKind.CID -> R.string.cid_label
    CellFieldKind.NCI -> R.string.nci_label
    CellFieldKind.ENB -> R.string.enb_id_label
    CellFieldKind.GNB -> R.string.gnb_id_label
    CellFieldKind.GNB_SUGGESTED -> R.string.gnb_id_suggested_label
    CellFieldKind.SECTOR -> R.string.sector_id_label
    CellFieldKind.RNC -> R.string.rnc_label
    CellFieldKind.SHORT_CID -> R.string.short_cid_label
    CellFieldKind.ARFCN -> R.string.arfcn_label
    CellFieldKind.UARFCN -> R.string.uarfcn_label
    CellFieldKind.EARFCN -> R.string.earfcn_label
    CellFieldKind.NARFCN -> R.string.narfcn_label
    CellFieldKind.BSIC -> R.string.bsic_label
    CellFieldKind.PSC -> R.string.psc_label
    CellFieldKind.PCI -> R.string.pci_label
    CellFieldKind.BAND -> R.string.band_label
    CellFieldKind.FREQUENCY -> R.string.frequency_label
    CellFieldKind.BANDWIDTH -> R.string.bandwidth_label
    CellFieldKind.TA -> R.string.ta_label
}

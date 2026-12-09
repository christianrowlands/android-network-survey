package com.craxiom.networksurvey.ui.settings.gnb

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengthOption
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.towermap.TowerProvider
import com.craxiom.networksurvey.ui.cellular.towermap.rememberTowerProvider
import com.craxiom.networksurvey.ui.common.NsHeroStatusCard

/*
 * The parts of the 5G gNB ID lengths page: the capacity hero card, a network's row and the split
 * text they share with the gNB ID length sheet.
 */

/** How many networks have a length out of the most allowed, in the error style when full. */
@Composable
internal fun GnbIdLengthsHero(count: Int, max: Int) {
    val isFull = count >= max
    NsHeroStatusCard(
        title = stringResource(if (isFull) R.string.gnb_id_lengths_status_full_title else R.string.gnb_id_lengths_status_title),
        subtitle = pluralStringResource(R.plurals.count_of_max_format, count, count, max),
        icon = painterResource(R.drawable.ic_cell_tower),
        isError = isFull,
    )
}

/** "gNB 24 bits · Sector 12 bits": how a gNB ID length splits the 36-bit NCI. */
@Composable
internal fun gnbSplitText(gnbIdBits: Int): String {
    val option = GnbIdLengthOption(gnbIdBits)
    return stringResource(
        R.string.gnb_id_lengths_split,
        pluralStringResource(R.plurals.calculator_bits, option.gnbBitCount, option.gnbBitCount),
        pluralStringResource(R.plurals.calculator_bits, option.sectorBitCount, option.sectorBitCount),
    )
}

/**
 * A network's row: the operator's name when it is known (else the MCC-MNC), then the MCC-MNC and
 * the split ("234-15 · gNB 22 bits · Sector 14 bits"), and a delete action for a length the user
 * set (a suggested one has none). Tapping the row changes the length; the delete action only
 * reports the tap, and the page confirms it.
 */
@Composable
internal fun GnbIdLengthRow(entry: GnbIdLengths.Entry, onClick: () -> Unit, onDelete: (() -> Unit)?, modifier: Modifier = Modifier) {
    val mccMnc = stringResource(R.string.mcc_mnc_value, entry.mcc, entry.mnc)
    val name = (rememberTowerProvider(entry.mcc, entry.mnc) as? TowerProvider.Known)?.name
    val split = gnbSplitText(entry.gnbIdBits)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = if (onDelete == null) 16.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name ?: mccMnc,
                    style = if (name == null) {
                        MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
                )
                Text(
                    text = if (name == null) split else stringResource(R.string.dot_join, mccMnc, split),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = stringResource(R.string.remove_format, mccMnc),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

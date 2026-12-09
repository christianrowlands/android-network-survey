package com.craxiom.networksurvey.ui.settings.gnb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.towermap.TowerProvider
import com.craxiom.networksurvey.ui.cellular.towermap.rememberTowerProvider
import com.craxiom.networksurvey.ui.common.NsActionRow
import com.craxiom.networksurvey.ui.common.NsTextAction
import com.craxiom.networksurvey.ui.common.dialogs.NsConfirmationDialog
import com.craxiom.networksurvey.ui.main.more.ExternalLinks
import com.craxiom.networksurvey.ui.theme.NsTheme

/**
 * Everything a tap on a gNB ID opens for one network ([plmn], "MCC-MNC"): the [GnbIdLengthInfoSheet],
 * and from it the sheet that sets or changes the length and the confirmation before removing it.
 */
@Composable
fun GnbIdLengthFlow(plmn: String, onDismiss: () -> Unit, viewModel: GnbIdLengthsViewModel = viewModel()) {
    val mcc = plmn.substringBefore('-')
    val mnc = plmn.substringAfter('-')
    val userLengths by viewModel.lengths.collectAsStateWithLifecycle()
    val effective by viewModel.effectiveLengths.collectAsStateWithLifecycle()
    val userEntry = userLengths.entryFor(mcc, mnc)

    var editing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    when {
        editing -> GnbIdLengthSheet(
            draft = GnbIdLengthDraft.forNetwork(userEntry?.mcc ?: mcc, userEntry?.mnc ?: mnc, userEntry?.gnbIdBits),
            suggestions = viewModel.suggestions,
            onSave = { m, n, bits -> viewModel.set(m, n, bits) },
            onDismiss = { editing = false },
        )

        confirmRemove && userEntry != null -> {
            val suggested = viewModel.suggestions.lengths.entryFor(mcc, mnc)
            val useSuggestions by viewModel.useSuggestions.collectAsStateWithLifecycle()
            NsConfirmationDialog(
                title = stringResource(R.string.gnb_id_lengths_remove_title),
                message = removeMessage(userEntry, suggested?.takeIf { useSuggestions }),
                confirmText = stringResource(R.string.remove),
                onConfirm = {
                    viewModel.remove(userEntry.mcc, userEntry.mnc)
                    confirmRemove = false
                },
                onDismiss = { confirmRemove = false },
                destructive = true,
            )
        }

        else -> GnbIdLengthInfoSheet(
            mcc = mcc,
            mnc = mnc,
            entry = effective.entryFor(mcc, mnc),
            isMixed = viewModel.suggestions.isMixed(mcc, mnc),
            onSetLength = { editing = true },
            onRemove = { confirmRemove = true },
            onTurnOffSuggestions = { viewModel.setUseSuggestions(false) },
            onDismiss = onDismiss,
        )
    }
}

/**
 * What removing the user's length leaves: the suggested length when there is one and suggestions
 * are on, else the NCI alone.
 */
@Composable
internal fun removeMessage(entry: GnbIdLengths.Entry, suggested: GnbIdLengths.Entry?): String =
    if (suggested == null) {
        stringResource(R.string.gnb_id_lengths_remove_message, entry.mcc, entry.mnc)
    } else {
        stringResource(R.string.gnb_id_lengths_remove_message_suggested, entry.mcc, entry.mnc, gnbSplitText(suggested.gnbIdBits))
    }

/**
 * One network's gNB ID length: the operator and MCC-MNC, the split and where it comes from (set by
 * the user or suggested), or that there is none. Its actions set or change the length, remove the
 * user's, turn suggestions off, or open the Discord forum about lengths.
 *
 * @param entry   The length the network's NCIs are split with, or null when there is none.
 * @param isMixed True when the bundled table says the network uses more than one length.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GnbIdLengthInfoSheet(
    mcc: String,
    mnc: String,
    entry: GnbIdLengths.Entry?,
    isMixed: Boolean,
    onSetLength: () -> Unit,
    onRemove: () -> Unit,
    onTurnOffSuggestions: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val mccMnc = stringResource(R.string.mcc_mnc_value, mcc, mnc)
    val name = (rememberTowerProvider(mcc, mnc) as? TowerProvider.Known)?.name

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NsTheme.spacing.xxl)
                .padding(bottom = NsTheme.spacing.xxl)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(NsTheme.spacing.m),
        ) {
            Text(stringResource(R.string.gnb_id_length_sheet_title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = if (name == null) mccMnc else stringResource(R.string.dot_join, name, mccMnc),
                style = MaterialTheme.typography.titleMedium,
            )
            if (entry == null) {
                Text(stringResource(R.string.gnb_id_length_none), style = MaterialTheme.typography.bodyLarge)
                if (isMixed) Text(stringResource(R.string.gnb_id_lengths_hint_mixed), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(gnbSplitText(entry.gnbIdBits), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(if (entry.suggested) R.string.gnb_id_length_source_suggested else R.string.gnb_id_length_source_user),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.gnb_id_length_other_apps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            NsActionRow(
                modifier = Modifier.fillMaxWidth(),
                end = {
                    Button(onClick = onSetLength, modifier = Modifier.heightIn(min = NsTheme.spacing.touchTarget)) {
                        Text(stringResource(if (entry == null) R.string.gnb_id_set_length else R.string.gnb_id_length_change))
                    }
                },
            ) {
                NsTextAction(stringResource(R.string.gnb_id_length_discord), { ExternalLinks.open(context, ExternalLinks.GNB_ID_LENGTHS_DISCORD) })
                when {
                    entry == null -> Unit
                    entry.suggested -> NsTextAction(stringResource(R.string.gnb_id_length_turn_off_suggestions), onTurnOffSuggestions)
                    else -> NsTextAction(stringResource(R.string.remove), onRemove)
                }
            }
        }
    }
}

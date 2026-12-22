package com.craxiom.networksurvey.ui.settings.gnb

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.data.GnbIdLengthStore
import com.craxiom.networksurvey.ui.cellular.GnbIdLengthDropdown
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengthOption
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.model.GnbIdSuggestions
import com.craxiom.networksurvey.ui.common.NsFormBottomSheet
import com.craxiom.networksurvey.ui.common.PlmnFields
import com.craxiom.networksurvey.ui.common.PlmnInput
import com.craxiom.networksurvey.ui.common.rememberPlmnInput

/**
 * What [GnbIdLengthSheet] opens with.
 *
 * @property gnbIdBits     The length to start with, or null to start empty.
 * @property isEdit        True when the user already set a length for the network.
 * @property networkLocked True when the network is fixed (a change, or a network picked elsewhere).
 */
@Immutable
data class GnbIdLengthDraft(val mcc: String, val mnc: String, val gnbIdBits: Int?, val isEdit: Boolean, val networkLocked: Boolean) {
    companion object {
        /** A new network, typed by the user. */
        val ADD = GnbIdLengthDraft("", "", null, isEdit = false, networkLocked = false)

        /** A change to a length the user set. */
        fun edit(entry: GnbIdLengths.Entry) = GnbIdLengthDraft(entry.mcc, entry.mnc, entry.gnbIdBits, isEdit = true, networkLocked = true)

        /** A known network, with the length the user set for it, if any. */
        fun forNetwork(mcc: String, mnc: String, userBits: Int?) =
            GnbIdLengthDraft(mcc, mnc, userBits, isEdit = userBits != null, networkLocked = true)
    }
}

/**
 * Adds a network's gNB ID length, or changes one the user set. A locked network cannot be changed
 * (remove the entry and add another instead). A new length starts empty so the user picks one
 * rather than accepting a guess; once the MCC and MNC are filled, a hint shows the suggested length,
 * if there is one, with a Use action. Saving stays disabled until the MCC, MNC and length are all
 * set; the MCC and MNC ranges are checked on save.
 *
 * @param onSave Saves the length. False when the most networks already have one: the sheet stays
 *               open and says so.
 */
@Composable
fun GnbIdLengthSheet(
    draft: GnbIdLengthDraft,
    suggestions: GnbIdSuggestions,
    onSave: (mcc: String, mnc: String, gnbIdBits: Int) -> Boolean,
    onDismiss: () -> Unit,
) {
    val plmn = rememberPlmnInput(draft.mcc, draft.mnc)
    var length by remember { mutableStateOf(draft.gnbIdBits?.let { GnbIdLengthOption(it) }) }

    var limitReached by remember { mutableStateOf(false) }

    NsFormBottomSheet(
        title = stringResource(if (draft.isEdit) R.string.gnb_id_lengths_edit_title else R.string.gnb_id_lengths_add_title),
        confirmText = stringResource(if (draft.isEdit) R.string.save else R.string.gnb_id_lengths_add_confirm),
        confirmEnabled = plmn.isFilled && length != null,
        onConfirm = {
            val bits = length?.gnbBitCount
            if (bits != null && plmn.validate()) {
                if (onSave(plmn.mcc, plmn.mnc, bits)) onDismiss() else limitReached = true
            }
        },
        onDismiss = onDismiss,
    ) {
        PlmnFields(plmn, enabled = !draft.networkLocked)
        Spacer(Modifier.height(8.dp))
        GnbIdLengthDropdown(length, GnbIdLengthOption.ALL) { length = it }
        if (plmn.isFilled) SuggestionHint(plmn, suggestions) { length = it }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.gnb_id_lengths_sheet_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (limitReached) {
            Text(
                text = stringResource(R.string.gnb_id_lengths_limit_error, GnbIdLengthStore.MAX_ENTRIES),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** The suggested length for the typed network with a Use action, or why there is none. */
@Composable
private fun SuggestionHint(plmn: PlmnInput, suggestions: GnbIdSuggestions, onUse: (GnbIdLengthOption) -> Unit) {
    val suggested = suggestions.lengths.entryFor(plmn.mcc, plmn.mnc)
    if (suggested == null) {
        Text(
            text = stringResource(
                if (suggestions.isMixed(plmn.mcc, plmn.mnc)) R.string.gnb_id_lengths_hint_mixed else R.string.gnb_id_lengths_hint_none,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(
                R.string.gnb_id_lengths_hint_suggested,
                pluralStringResource(R.plurals.calculator_bits, suggested.gnbIdBits, suggested.gnbIdBits),
            ),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onUse(suggested.option) }) {
            Text(stringResource(R.string.gnb_id_lengths_hint_use))
        }
    }
}

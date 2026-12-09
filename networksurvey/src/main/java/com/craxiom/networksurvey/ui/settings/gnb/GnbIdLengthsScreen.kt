package com.craxiom.networksurvey.ui.settings.gnb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.Role
import com.craxiom.networksurvey.ui.common.NsRow
import com.craxiom.networksurvey.ui.common.NsRowDivider
import com.craxiom.networksurvey.ui.common.NsRowGroup
import com.craxiom.networksurvey.ui.common.NsSwitchRow
import com.craxiom.networksurvey.ui.main.more.ExternalLinks
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.data.GnbIdLengthStore
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.common.NsInfoCard
import com.craxiom.networksurvey.ui.common.NsSectionLabel
import com.craxiom.networksurvey.ui.common.dialogs.NsConfirmationDialog
import com.craxiom.networksurvey.ui.main.appbar.nsTopBarHeight

/**
 * The 5G gNB ID lengths page: whether the app uses the lengths it suggests, a link to the Discord
 * forum about lengths, the networks the user set a length for, and the suggested ones the user has
 * not overridden. Adding and changing go through [GnbIdLengthSheet]; removing one network or all of
 * them is confirmed first. Tapping a suggested network opens the sheet for it, so the user can set
 * their own length.
 */
@Composable
fun GnbIdLengthsScreen(viewModel: GnbIdLengthsViewModel, onNavigateUp: () -> Unit) {
    val context = LocalContext.current
    val lengths by viewModel.lengths.collectAsStateWithLifecycle()
    val useSuggestions by viewModel.useSuggestions.collectAsStateWithLifecycle()
    val allSuggested = viewModel.suggestions.lengths
    val suggested = if (useSuggestions) allSuggested.entries.filterNot { lengths.contains(it.mcc, it.mnc) } else emptyList()

    var sheet by remember { mutableStateOf<GnbIdLengthDraft?>(null) }
    var pendingDelete by remember { mutableStateOf<GnbIdLengths.Entry?>(null) }
    var showClearAllConfirm by remember { mutableStateOf(false) }

    GnbIdLengthsContent(
        lengths = lengths,
        suggested = suggested,
        useSuggestions = useSuggestions,
        suggestionCount = allSuggested.size,
        actions = GnbIdLengthsActions(
            onNavigateUp = onNavigateUp,
            onAdd = { sheet = GnbIdLengthDraft.ADD },
            onEdit = { sheet = GnbIdLengthDraft.edit(it) },
            onOverrideSuggestion = { sheet = GnbIdLengthDraft.forNetwork(it.mcc, it.mnc, null) },
            onRemove = { pendingDelete = it },
            onClearAll = { showClearAllConfirm = true },
            onUseSuggestionsChange = viewModel::setUseSuggestions,
            onOpenDiscord = { ExternalLinks.open(context, ExternalLinks.GNB_ID_LENGTHS_DISCORD) },
        ),
    )

    sheet?.let { draft ->
        GnbIdLengthSheet(
            draft = draft,
            suggestions = viewModel.suggestions,
            onSave = { mcc, mnc, bits -> viewModel.set(mcc, mnc, bits) },
            onDismiss = { sheet = null },
        )
    }

    pendingDelete?.let { entry ->
        NsConfirmationDialog(
            title = stringResource(R.string.gnb_id_lengths_remove_title),
            message = removeMessage(entry, allSuggested.entryFor(entry.mcc, entry.mnc)?.takeIf { useSuggestions }),
            confirmText = stringResource(R.string.remove),
            onConfirm = { viewModel.remove(entry.mcc, entry.mnc) },
            onDismiss = { pendingDelete = null },
            destructive = true,
        )
    }

    if (showClearAllConfirm) {
        NsConfirmationDialog(
            title = stringResource(R.string.gnb_id_lengths_clear_title),
            message = stringResource(R.string.gnb_id_lengths_clear_message),
            confirmText = stringResource(R.string.clear_all),
            onConfirm = { viewModel.clearAll() },
            onDismiss = { showClearAllConfirm = false },
            destructive = true,
        )
    }
}

/** What the user can do on the gNB ID lengths page; [GnbIdLengthsScreen] wires these up. */
internal class GnbIdLengthsActions(
    val onNavigateUp: () -> Unit,
    val onAdd: () -> Unit,
    val onEdit: (GnbIdLengths.Entry) -> Unit,
    val onOverrideSuggestion: (GnbIdLengths.Entry) -> Unit,
    val onRemove: (GnbIdLengths.Entry) -> Unit,
    val onClearAll: () -> Unit,
    val onUseSuggestionsChange: (Boolean) -> Unit,
    val onOpenDiscord: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GnbIdLengthsContent(
    lengths: GnbIdLengths,
    suggested: List<GnbIdLengths.Entry>,
    useSuggestions: Boolean,
    suggestionCount: Int,
    actions: GnbIdLengthsActions,
) {
    val isFull = lengths.size >= GnbIdLengthStore.MAX_ENTRIES
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.gnb_id_lengths_title)) },
                expandedHeight = nsTopBarHeight(),
                navigationIcon = {
                    IconButton(onClick = actions.onNavigateUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.navigate_back))
                    }
                },
                actions = {
                    // When full the add action is off; the error-tinted hero card says why
                    IconButton(onClick = actions.onAdd, enabled = !isFull) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.gnb_id_lengths_add_title))
                    }
                    if (lengths.size > 0) ClearAllMenu(actions.onClearAll)
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Int keys so the fixed items can never collide with the String keys of the rows
            item(key = 0) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GnbIdLengthsHero(count = lengths.size, max = GnbIdLengthStore.MAX_ENTRIES)
                    NsInfoCard(text = stringResource(R.string.gnb_id_lengths_info))
                }
            }
            item(key = 1) {
                SuggestionsAndDiscord(useSuggestions, suggestionCount, actions, Modifier.padding(horizontal = 16.dp))
            }
            item(key = 2) {
                NsSectionLabel(
                    text = stringResource(R.string.gnb_id_lengths_section_count, lengths.size),
                    modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp),
                )
            }
            if (lengths.size == 0) {
                item(key = 3) { EmptyState(actions.onAdd) }
            }
            items(lengths.entries, key = { "${it.mcc}-${it.mnc}" }) { entry ->
                GnbIdLengthRow(
                    entry = entry,
                    onClick = { actions.onEdit(entry) },
                    onDelete = { actions.onRemove(entry) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            if (suggested.isNotEmpty()) {
                item(key = 4) {
                    NsSectionLabel(
                        text = stringResource(R.string.gnb_id_lengths_section_suggested, suggested.size),
                        modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp),
                    )
                }
                items(suggested, key = { "suggested-${it.mcc}-${it.mnc}" }) { entry ->
                    GnbIdLengthRow(
                        entry = entry,
                        onClick = { actions.onOverrideSuggestion(entry) },
                        onDelete = null,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}

/** The "Use suggested lengths" switch and the row that opens the Discord forum about lengths. */
@Composable
private fun SuggestionsAndDiscord(useSuggestions: Boolean, suggestionCount: Int, actions: GnbIdLengthsActions, modifier: Modifier) {
    NsRowGroup(modifier) {
        NsSwitchRow(
            title = stringResource(R.string.gnb_id_lengths_use_suggested),
            checked = useSuggestions,
            onCheckedChange = actions.onUseSuggestionsChange,
            subtitle = if (useSuggestions) {
                pluralStringResource(R.plurals.gnb_id_lengths_use_suggested_on, suggestionCount, suggestionCount)
            } else {
                stringResource(R.string.gnb_id_lengths_use_suggested_off)
            },
        )
        NsRowDivider()
        NsRow(
            title = stringResource(R.string.gnb_id_lengths_discord_title),
            subtitle = stringResource(R.string.gnb_id_lengths_discord_subtitle),
            icon = R.drawable.ic_forum,
            onClick = actions.onOpenDiscord,
            role = Role.Button,
        )
    }
}

/** The overflow menu with its one action, Clear all. */
@Composable
private fun ClearAllMenu(onClearAllClick: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.clear_all)) },
                onClick = {
                    expanded = false
                    onClearAllClick()
                },
            )
        }
    }
}

/** The line under "Set by you" when the user has not set a length, with an Add action. */
@Composable
private fun EmptyState(onAddClick: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(horizontal = 20.dp),
    ) {
        Text(
            text = stringResource(R.string.gnb_id_lengths_empty_state),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onAddClick) {
            Text(stringResource(R.string.gnb_id_lengths_add_title))
        }
    }
}

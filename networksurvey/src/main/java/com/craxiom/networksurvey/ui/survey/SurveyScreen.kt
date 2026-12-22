package com.craxiom.networksurvey.ui.survey

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.common.openAppSettings
import com.craxiom.networksurvey.ui.common.openLocationSettings
import com.craxiom.networksurvey.ui.common.openWifiSettings
import com.craxiom.networksurvey.ui.community.CommunityIntro
import com.craxiom.networksurvey.ui.community.CommunityIntroDialog
import com.craxiom.networksurvey.ui.community.CommunityUploadLauncher
import com.craxiom.networksurvey.ui.community.CommunityUploadRepository
import com.craxiom.networksurvey.ui.community.UploadConfirmationDialog
import com.craxiom.networksurvey.ui.main.SharedViewModel
import com.craxiom.networksurvey.scout.ScoutManager
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.survey.status.ScoutOutage
import com.craxiom.networksurvey.ui.survey.model.AttentionItemUi
import com.craxiom.networksurvey.ui.survey.model.SurveyEvent
import com.craxiom.networksurvey.ui.survey.model.SurveyUiState
import timber.log.Timber

/**
 * The Survey tab: one survey, one Start and one Stop. Ready shows what it will record and where
 * it goes; Recording shows proof that it is working.
 */
@Composable
fun SurveyScreen(
    sharedViewModel: SharedViewModel,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SurveyViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    // Never on top of the background location explanation, as before
    val backgroundLocationShowing by sharedViewModel.backgroundLocationRationaleVisible.collectAsStateWithLifecycle()
    val permissions = rememberSurveyPermissionFlow(holdBatteryQuestion = backgroundLocationShowing)
    val currentState = rememberUpdatedState(state)
    val context = LocalContext.current
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        if (results.values.none { it } && !canAskForLocation(context)) openAppSettings(context)
        viewModel.onResume()
    }

    SurveyScreenEffects(viewModel, sharedViewModel, snackbarHostState)

    var confirmCommunityUpload by rememberSaveable { mutableStateOf(false) }
    var explainCommunity by rememberSaveable { mutableStateOf(false) }
    var setupToExplain by rememberSaveable { mutableStateOf<String?>(null) }
    val currentOpenSettings = rememberUpdatedState(onOpenSettings)
    val actions = remember(viewModel, sharedViewModel, permissions) {
        ScreenActions(
            context, viewModel, sharedViewModel, permissions, currentState, { currentOpenSettings.value() },
            confirmCommunityUpload = { confirmCommunityUpload = true },
            explainCommunity = { explainCommunity = true },
            explainCommunitySetup = { setupToExplain = it },
        ) {
            locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }
    SurveyScreenContent(state, actions, viewModel::preview, snackbarHostState, modifier)

    // The same dialog the Community databases page shows before Upload now
    if (confirmCommunityUpload) {
        UploadConfirmationDialog(
            onUpload = viewModel::uploadCommunity,
            onNavigateToUploadSettings = sharedViewModel::triggerNavigationToUploadSettings,
            onDismiss = { confirmCommunityUpload = false },
        )
    }

    // Once, before the Community databases are first turned on; Turn on repeats the switch
    if (explainCommunity) {
        CommunityIntroDialog(
            onTurnOn = {
                explainCommunity = false
                actions.onToggleDestination(Destination.COMMUNITY)
            },
            onDismiss = { explainCommunity = false },
        )
    }

    // The same, for a saved setup that turns them on; Turn on repeats the pick
    setupToExplain?.let { id ->
        CommunityIntroDialog(
            onTurnOn = {
                setupToExplain = null
                actions.onPickSetup(id)
            },
            onDismiss = { setupToExplain = null },
        )
    }
}

/** Wires the screen's actions to the view model, navigation and system settings. */
private class ScreenActions(
    private val context: Context,
    private val viewModel: SurveyViewModel,
    private val sharedViewModel: SharedViewModel,
    private val permissions: SurveyPermissionFlow,
    private val state: State<SurveyUiState>,
    private val openSettings: () -> Unit,
    private val confirmCommunityUpload: () -> Unit,
    private val explainCommunity: () -> Unit,
    private val explainCommunitySetup: (String) -> Unit,
    private val requestLocation: () -> Unit,
) : SurveyActions {

    override fun onOpenSettings() = openSettings()

    override fun onStart() = startAfterPermissions { afterStart -> viewModel.start(afterStart) }

    override fun onSaveScoutHeld() {
        val holdsClients = (state.value.scoutRow?.state as? ScoutState.Connected)?.holdsClients == true
        startAfterPermissions { afterStart -> viewModel.startSavingHeldRecords(holdsClients, afterStart) }
    }

    /**
     * The call records permissions first when the survey writes call records to Log files (the only
     * destination that takes them), then local network access (a system dialog), then the battery
     * question, then the start. Everything the steps need is read now, so an answer given after a
     * rotation still starts the survey the user asked for.
     */
    private fun startAfterPermissions(start: (() -> Unit) -> Unit) {
        val destinations = destinationsOn()
        val startAfterLocalNetwork = {
            permissions.ensureLocalNetwork(destinations) {
                permissions.ensureBatteryChoice(start)
            }
        }
        // The tiles are the working setup with the organization's locks, so this also covers CDR it turns on
        val recordsCdr = state.value.tiles.any { it.type == RecordType.CDR && it.on }
        if (recordsCdr && Destination.LOG_FILES in destinations) {
            // Only what CDR can't record without (the optional ones never block it). A denial still
            // starts the rest of the survey, which then lists Call records as left out.
            permissions.ensure(RecordType.CDR, includeOptional = false, runIfDenied = true, action = startAfterLocalNetwork)
        } else {
            startAfterLocalNetwork()
        }
    }

    override fun onStop() = viewModel.stop()

    override fun onToggleRecordType(type: RecordType) {
        if (type in state.value.userSetup.recordTypes) {
            viewModel.toggleRecordType(type)
        } else {
            permissions.ensure(type) { viewModel.toggleRecordType(type) }
        }
    }

    override fun onToggleDestination(destination: Destination) {
        if (destination == Destination.COMMUNITY && turnsOnCommunityFirst(setOf(destination))) {
            explainCommunity()
        } else if (destination in destinationsOn()) {
            viewModel.toggleDestination(destination)
        } else {
            permissions.ensureLocalNetwork(listOf(destination)) { viewModel.toggleDestination(destination) }
        }
    }

    override fun onOpenDestination(destination: Destination) = when (destination) {
        Destination.LOG_FILES -> sharedViewModel.triggerNavigationToLogFiles()
        Destination.NS_ANALYTICS -> sharedViewModel.triggerNavigationToNsAnalyticsConnection()
        Destination.MQTT -> sharedViewModel.triggerNavigationToMqttConnection()
        Destination.GRPC -> sharedViewModel.triggerNavigationToGrpcConnection()
        Destination.COMMUNITY -> sharedViewModel.triggerNavigationToCommunityDatabases()
    }

    override fun onExplainPhoneState() = viewModel.emit(SurveyEvent.PhoneStateFollowsCellular)

    override fun onUseLogFiles() = viewModel.useLogFiles()

    override fun onConnectNsAnalytics() = sharedViewModel.triggerNavigationToNsAnalyticsConnection()

    override fun onTurnOnLocation() = openLocationSettings(context)

    override fun onAllowLocation() = requestLocation()

    override fun onUseOwnSettings() = viewModel.setOverride(true)

    override fun onRestoreOrganizationSettings() = viewModel.setOverride(false)

    override fun onCopyMissionId(missionId: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.mission_id_card_title), missionId))
        // Android 13 and later confirm a copy themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) viewModel.emit(SurveyEvent.MissionIdCopied)
    }

    override fun onApplyDraft(types: Set<RecordType>, destinations: Set<Destination>) =
        withPermissionsFor(types, destinations) { viewModel.applyDraft(types, destinations) }

    override fun onPickSetup(id: String) {
        val setup = state.value.savedSetups?.setups?.firstOrNull { it.id == id } ?: return
        if (turnsOnCommunityFirst(setup.destinations)) return explainCommunitySetup(id)
        withPermissionsFor(setup.recordTypes, setup.destinations) { viewModel.pickSetup(id) }
    }

    override fun onSaveSetup(name: String) = viewModel.saveSetup(name)

    override fun onRenameSetup(id: String, name: String) = viewModel.renameSetup(id, name)

    override fun onStarSetup(id: String, starred: Boolean) = viewModel.starSetup(id, starred)

    override fun onDeleteSetup(id: String) = viewModel.deleteSetup(id)
    /** The community databases ask first, unless the user chose not to see the upload dialog again. */
    override fun onUploadNow(destination: Destination) {
        if (destination == Destination.COMMUNITY && CommunityUploadLauncher.shouldConfirm(context)) {
            confirmCommunityUpload()
        } else {
            viewModel.uploadNow(destination)
        }
    }

    /**
     * Runs [action] once the permissions that switching to [types] and [destinations] newly needs
     * are granted: Bluetooth or call records, and local network access for a new stream.
     */
    private fun withPermissionsFor(types: Set<RecordType>, destinations: Set<Destination>, action: () -> Unit) {
        val added = types - state.value.userSetup.recordTypes
        val needsPermission = added.firstOrNull { it == RecordType.BLUETOOTH || it == RecordType.CDR }
        // Read now, not when a permission answer arrives (perhaps after a rotation)
        val newStreams = destinations - destinationsOn()
        val apply = { permissions.ensureLocalNetwork(newStreams, action) }
        if (needsPermission == null) {
            apply()
        } else {
            permissions.ensure(needsPermission, action = apply)
        }
    }

    override fun onSetDestinationShown(destination: Destination, shown: Boolean) =
        viewModel.setDestinationShown(destination, shown)

    override fun onCancelCommunityUpload() = CommunityUploadRepository.get(context).cancel()

    override fun onOpenOrganizationSettings() = sharedViewModel.triggerNavigationToOrganizationSettings()

    override fun onChangeBatteryThreshold() = sharedViewModel.triggerNavigationToSettings()

    override fun onAdjustQueueLimit() = sharedViewModel.triggerNavigationToSettings()

    override fun onDisableQueueLimit() = viewModel.disableQueueLimit()

    override fun onOpenScout() = sharedViewModel.triggerNavigationToScout()

    override fun onOpenPrivacyZones() = sharedViewModel.triggerNavigationToPrivacyZones()

    override fun onUpdateScoutFirmware() = sharedViewModel.triggerNavigationToScoutFirmware()

    override fun onUseScout() = viewModel.useScout()

    override fun onSkipScoutFinish() = viewModel.scoutRecords.skipFinishing()

    override fun onDiscardScoutHeld() = viewModel.scoutRecords.discardHeld()

    override fun onUsePhoneWifi() = viewModel.usePhoneWifi()

    override fun onFixItem(item: AttentionItemUi) {
        when (item) {
            is AttentionItemUi.Type -> fixRecordType(item)
            is AttentionItemUi.Delivery -> onOpenDestination(item.destination)
            is AttentionItemUi.Scout -> fixScout(item)
            is AttentionItemUi.Dest -> when (item.reason) {
                SkipReason.NOT_CONFIGURED, SkipReason.NOT_REGISTERED -> onOpenDestination(item.destination)
                SkipReason.NO_UPLOAD_TARGET -> sharedViewModel.triggerNavigationToUploadSettings()
                else -> permissions.ensureLocalNetwork(listOf(item.destination)) { viewModel.retrySkipped() }
            }
        }
    }

    private fun fixRecordType(item: AttentionItemUi.Type) {
        when {
            // Wi-Fi never left the survey, so turning it on is all it takes
            item.reason == SkipReason.RADIO_OFF && item.type == RecordType.WIFI -> openWifiSettings(context)

            item.reason == SkipReason.RADIO_OFF && item.type == RecordType.BLUETOOTH -> {
                viewModel.retryAfterFix()
                open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }

            item.reason == SkipReason.PERMISSION_MISSING -> permissions.ensure(item.type) { viewModel.retrySkipped() }
            else -> viewModel.retrySkipped()
        }
    }

    /** Bluetooth and the Nearby devices permission are fixed here; the rest on the Scout page. */
    private fun fixScout(item: AttentionItemUi.Scout) {
        when (item.outage) {
            ScoutOutage.BLUETOOTH_OFF -> {
                if (item.alsoBluetooth) viewModel.retryAfterFix()
                open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }

            ScoutOutage.PERMISSION_MISSING ->
                permissions.ensure(RecordType.BLUETOOTH) { ScoutManager.getInstance(context).refreshEnvironment() }

            else -> onOpenScout()
        }
    }

    /** @return True when [destinations] turn on the Community databases and the user has not seen what they share. */
    private fun turnsOnCommunityFirst(destinations: Set<Destination>): Boolean =
        Destination.COMMUNITY in destinations && Destination.COMMUNITY !in destinationsOn() && CommunityIntro.isNeeded(context)

    /** The destinations the survey sends to (or will), as the rows show them. */
    private fun destinationsOn(): Set<Destination> = state.value.destinations.filter { it.on }.map { it.destination }.toSet()

    private fun open(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Timber.w(e, "No settings screen for %s", intent.action)
        }
    }
}

/** False once the user has denied location for good, when only app settings can grant it. */
private fun canAskForLocation(context: Context): Boolean {
    val activity = context as? Activity ?: return true
    return ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION)
}


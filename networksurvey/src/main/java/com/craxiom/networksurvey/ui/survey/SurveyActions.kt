package com.craxiom.networksurvey.ui.survey

import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.survey.model.AttentionItemUi

/**
 * Everything the Survey screen can ask for. The stateless [SurveyScreenContent] calls these; the
 * stateful screen wires them to the view model, navigation and system settings. Every method has
 * a no-op default so tests only override what they check.
 */
interface SurveyActions {
    fun onStart() {}
    fun onStop() {}
    fun onToggleRecordType(type: RecordType) {}
    fun onToggleDestination(destination: Destination) {}
    fun onOpenDestination(destination: Destination) {}
    fun onExplainPhoneState() {}
    fun onUseLogFiles() {}
    fun onConnectNsAnalytics() {}
    fun onTurnOnLocation() {}
    fun onAllowLocation() {}
    fun onUseOwnSettings() {}
    fun onRestoreOrganizationSettings() {}
    fun onCopyMissionId(missionId: String) {}
    fun onApplyDraft(types: Set<RecordType>, destinations: Set<Destination>) {}
    fun onSetDestinationShown(destination: Destination, shown: Boolean) {}
    fun onCancelCommunityUpload() {}
    fun onChangeBatteryThreshold() {}
    fun onAdjustQueueLimit() {}
    fun onDisableQueueLimit() {}
    fun onFixItem(item: AttentionItemUi) {}
    fun onOpenOrganizationSettings() {}
    fun onPickSetup(id: String) {}
    fun onSaveSetup(name: String) {}
    fun onRenameSetup(id: String, name: String) {}
    fun onStarSetup(id: String, starred: Boolean) {}
    fun onDeleteSetup(id: String) {}
    fun onUploadNow(destination: Destination) {}
    fun onOpenSettings() {}

    /** Opens the NS Scout page (the Scout row, a Scout plate). */
    fun onOpenScout() {}

    /** Opens the NS Scout firmware update (the "Needs a firmware update" plate). */
    fun onUpdateScoutFirmware() {}

    /** Makes the paired NS Scout the Wi-Fi source ("Use NS-ABCD", or Undo). */
    fun onUseScout() {}

    /** Skips what a Finishing NS Scout still has to send, so the survey stops now. */
    fun onSkipScoutFinish() {}

    /** Discards what the NS Scout holds for the next survey (confirmed in the row). */
    fun onDiscardScoutHeld() {}

    /** "Save to a survey": starts one that stores what the NS Scout holds. */
    fun onSaveScoutHeld() {}

    /** Makes this phone the Wi-Fi source instead of the NS Scout ("Use phone Wi-Fi instead"). */
    fun onUsePhoneWifi() {}

    /** Opens the Privacy zones page (the "Paused in a privacy zone" plate). */
    fun onOpenPrivacyZones() {}
}

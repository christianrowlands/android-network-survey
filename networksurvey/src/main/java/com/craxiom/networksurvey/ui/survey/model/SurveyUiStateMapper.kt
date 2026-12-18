package com.craxiom.networksurvey.ui.survey.model

import com.craxiom.networksurvey.survey.mdm.ManagedState
import com.craxiom.networksurvey.survey.mdm.SurveyPolicyState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.DestinationCapabilities
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.RecordTypeAvailability
import com.craxiom.networksurvey.survey.model.SurveySetup
import kotlin.math.roundToLong

/**
 * Turns [SurveyInputs] into the [SurveyUiState] the Survey screen draws. Pure, so every rule
 * (what Start needs, what is locked or hidden, what each row says) is covered by JVM tests.
 *
 * The form always shows the user's setup with the organization's locks applied, but the user's
 * own setup is what gets edited and stored, so lifting a lock never leaves the organization's
 * choices behind in it.
 */
object SurveyUiStateMapper {

    fun map(inputs: SurveyInputs): SurveyUiState {
        val policy = inputs.runtime.policy
        val form = FormFacts(inputs)
        val rows = destinationRows(form)
        val readyRouting = RoutingTableUi.of(form.effectiveTypes, rows.filter { it.on }.map { it.destination }, form.info, form.availableTypes)
        val scoutName = ScoutSurveyMapper.wifiSourceName(inputs)
        val tiles = tiles(form, readyRouting?.notSentAnywhere.orEmpty(), scoutName, ScoutSurveyMapper.needsScoutName(inputs))
        val recording = if (inputs.runtime.isRecording) RecordingUiMapper.recording(inputs, form) else null
        val startBlock = if (recording == null) startBlock(form, rows) else null

        return SurveyUiState(
            recording = recording,
            location = inputs.location,
            lastSession = if (recording == null) lastSession(inputs) else null,
            orgLine = orgLine(inputs, form),
            tiles = tiles,
            typeCount = SectionCount(tiles.count { it.on }, tiles.size, form.allTypesManaged),
            destinations = rows,
            destinationCount = SectionCount(rows.count { it.on }, rows.size, form.allDestinationsManaged),
            userHiddenCount = form.availableDestinations.count { it in inputs.hiddenDestinations && !form.isOn(it) },
            editList = form.availableDestinations.map {
                EditListItemUi(it, shown = it !in inputs.hiddenDestinations || form.isOn(it), onInSetup = form.isOn(it))
            },
            sentence = sentence(form, rows, readyRouting?.notSentAnywhere.orEmpty(), startBlock)?.copy(wifiScoutName = scoutName),
            startBlock = startBlock,
            plates = if (recording != null) {
                RecordingUiMapper.plates(inputs)
            } else {
                RecordingUiMapper.readyPlates(inputs) + listOfNotNull(ScoutSurveyMapper.readyPlate(inputs, form.effectiveTypes))
            },
            stopNeedsConfirmation = policy.isManaged && !policy.overrideOn,
            stopRestartsAtBoot = policy.isAutoStartEnabled(inputs.userAutoStart),
            communityUpload = inputs.communityUpload,
            // Log files says "CSV and pcapng" when the survey saves Raw frames too
            destinationInfo = inputs.destinationInfo.copy(
                logFilesSaveRawFrames = RecordType.WIFI_RAW in (if (recording != null) inputs.runtime.recordTypes else form.effectiveTypes),
            ),
            userSetup = inputs.userSetup,
            savedSetups = savedSetups(inputs, form),
            nowMs = inputs.nowMs,
            stillToDo = if (recording == null) stillToDo(inputs) else emptyList(),
            routing = if (recording != null) RecordingUiMapper.routing(inputs) else readyRouting,
            scoutRow = ScoutSurveyMapper.row(inputs, recording = recording != null),
            readyPrivacyZone = inputs.privacyZone.takeIf { recording == null && it.pausedForZone }
                ?.let { PrivacyZoneNoticeUi(it.zoneName) },
        )
    }

    /**
     * Records still on the phone after a survey, for destinations that can still upload them (not
     * one the organization's policy blocks). The panel goes away by itself once both queues are
     * empty.
     */
    private fun stillToDo(inputs: SurveyInputs): List<StillToDoItemUi> {
        val pending = mapOf(
            Destination.NS_ANALYTICS to inputs.queues.nsAnalytics.pending,
            Destination.COMMUNITY to inputs.queues.community.pending,
        )
        return pending.mapNotNull { (destination, count) ->
            if (count == 0 || destination in inputs.runtime.policy.blockedDestinations) return@mapNotNull null
            RecordingUiMapper.idleStatus(destination, inputs.queues, inputs.destinationInfo)
                ?.let { StillToDoItemUi(destination, count, it) }
        }
    }

    /** Hidden when the organization sets every record type and destination, leaving nothing to pick. */
    private fun savedSetups(inputs: SurveyInputs, form: FormFacts): SavedSetupsUi? {
        if (form.allTypesManaged && form.allDestinationsManaged) return null
        return SavedSetupsUi(
            setups = inputs.savedSetups,
            selected = selectedSetup(inputs.savedSetups, inputs.selectedSetupId, inputs.userSetup),
            canSave = !inputs.userSetup.isEmpty,
        )
    }

    /**
     * @return The saved setup [working] matches: the one it was last picked from while it still
     * has the same content, else the first saved setup with the same content, else null. So a chip
     * lights up again when tile edits bring the selection back to a saved setup.
     */
    fun selectedSetup(saved: List<SurveySetup>, selectedId: String?, working: SurveySetup): SurveySetup? =
        saved.firstOrNull { it.id == selectedId && it.hasSameContentAs(working) }
            ?: saved.firstOrNull { it.hasSameContentAs(working) }

    private fun tiles(form: FormFacts, notSent: Set<RecordType>, scoutName: String?, needsScoutName: String?): List<RecordTypeTileUi> =
        form.availableTypes.map { type ->
            val lock = when {
                form.policy.lockFor(type) == ManagedState.ON -> ItemLock.ORGANIZATION
                type == RecordType.PHONE_STATE && form.phoneStateIncluded -> ItemLock.INCLUDED_WITH_CELLULAR
                else -> ItemLock.NONE
            }
            val on = type in form.effectiveTypes
            RecordTypeTileUi(
                type, on = on, lock = lock, notSentAnywhere = type in notSent,
                scoutName = scoutName.takeIf { type == RecordType.WIFI },
                needsScoutName = needsScoutName.takeIf { on && type.needsScout },
            )
        }

    private fun destinationRows(form: FormFacts): List<DestinationRowUi> = form.visibleDestinations.map { destination ->
        val ready = form.info.isReady(destination)
        val on = form.isOn(destination)
        val received = DestinationCapabilities.typesFor(destination, form.effectiveTypes, form.info.communityTargets)
        val organizationOn = form.policy.lockFor(destination) == ManagedState.ON
        val detail = DestinationDetail.notReady(destination, form.info) ?: when {
            on && form.effectiveTypes.isNotEmpty() && received.isEmpty() -> DestinationDetail.ReceivesNothing
            on && destination == Destination.COMMUNITY -> DestinationDetail.CommunityRoutes(
                openCelliD = if (form.info.openCelliDSelected) DestinationCapabilities.OPENCELLID_TYPES intersect received else emptySet(),
                beaconDb = if (form.info.beaconDbSelected) DestinationCapabilities.BEACONDB_TYPES intersect received else emptySet(),
            )

            organizationOn -> DestinationDetail.TurnedOnByOrganization
            else -> DestinationDetail.Default
        }
        DestinationRowUi(
            destination = destination,
            on = on,
            notSent = if (on && detail != DestinationDetail.ReceivesNothing) form.scoutOnlyNotTaken(received) else emptyList(),
            control = when {
                ready -> DestinationControl.SWITCH
                destination == Destination.NS_ANALYTICS -> DestinationControl.REGISTER
                destination == Destination.MQTT && form.info.mqttBrokersSavedNoneSelected -> DestinationControl.CHOOSE
                else -> DestinationControl.SET_UP
            },
            lock = if (organizationOn) ItemLock.ORGANIZATION else ItemLock.NONE,
            detail = detail,
        )
    }

    /**
     * The warning above Start, or null when every selected type goes somewhere and every destination
     * that is on gets something. Also null when nothing is delivered at all: the Start bar already
     * gives that reason, and the tiles and rows name what is affected.
     */
    private fun sentence(
        form: FormFacts,
        rows: List<DestinationRowUi>,
        notSent: Set<RecordType>,
        startBlock: StartBlockReason?,
    ): SentenceUi? {
        val on = rows.filter { it.on }
        if (form.effectiveTypes.isEmpty() || on.isEmpty() || startBlock == StartBlockReason.NOTHING_DELIVERED) return null
        val receivesNothing = on.filter { it.detail == DestinationDetail.ReceivesNothing }.map { it.destination }
        if (notSent.isEmpty() && receivesNothing.isEmpty()) return null
        return SentenceUi(receivesNothing = receivesNothing, notSent = ordered(notSent))
    }

    private fun startBlock(form: FormFacts, rows: List<DestinationRowUi>): StartBlockReason? {
        val on = rows.filter { it.on }
        return when {
            form.effectiveTypes.isEmpty() -> StartBlockReason.NO_TYPES
            on.isEmpty() && form.availableDestinations.isEmpty() ->
                StartBlockReason.ORGANIZATION_TURNED_OFF_EVERY_DESTINATION

            on.isEmpty() && Destination.NS_ANALYTICS in form.effective.destinations &&
                !form.info.nsAnalyticsRegistered -> StartBlockReason.NS_ANALYTICS_NOT_CONNECTED

            on.isEmpty() -> StartBlockReason.NO_DESTINATIONS
            on.all { it.detail == DestinationDetail.ReceivesNothing } -> StartBlockReason.NOTHING_DELIVERED
            else -> null
        }
    }

    private fun orgLine(inputs: SurveyInputs, form: FormFacts): OrgLineUi? {
        val policy = form.policy
        if (!policy.isManaged) return null
        val turnedOff = RecordTypeAvailability.candidates(form.scoutPaired).count { !policy.isRecordTypeAvailable(it) } +
            Destination.entries.count { !policy.isDestinationAvailable(it) }
        return when {
            policy.overrideOn && inputs.runtime.orgUpdatedWhileOverridden -> OrgLineUi.UpdatedWhileOverridden
            policy.overrideOn -> OrgLineUi.Overridden
            policy.hasSetupLocks -> OrgLineUi.SetsPartOfSurvey(turnedOff)
            turnedOff > 0 -> OrgLineUi.TurnedOff(turnedOff)
            else -> null
        }
    }

    private fun lastSession(inputs: SurveyInputs): LastSessionUi? {
        val last = inputs.runtime.lastSession ?: return null
        // The ID is kept with the last session, so it can still be copied after Stop, a tab switch or
        // a restart; a new survey rolls a new one
        return LastSessionUi(sessionLength(last.durationMs), last.totalRecords, last.missionId)
    }

    /**
     * @return [durationMs] in the largest units that still read at a glance ("21 h 25 min", not
     * "1285 min"). Each step rounds to its smallest unit, so 59 min 40 s reads as 1 h.
     */
    private fun sessionLength(durationMs: Long): SessionLength {
        val seconds = (durationMs / MILLIS_PER_SECOND.toDouble()).roundToLong().coerceAtLeast(1L)
        if (seconds < SECONDS_PER_MINUTE) return SessionLength.Seconds(seconds.toInt())
        val minutes = (durationMs / MILLIS_PER_MINUTE.toDouble()).roundToLong()
        if (minutes < MINUTES_PER_HOUR) return SessionLength.Minutes(minutes.toInt())
        if (minutes < MINUTES_PER_DAY) {
            return SessionLength.Hours((minutes / MINUTES_PER_HOUR).toInt(), (minutes % MINUTES_PER_HOUR).toInt())
        }
        val hours = (minutes / MINUTES_PER_HOUR.toDouble()).roundToLong()
        return SessionLength.Days((hours / HOURS_PER_DAY).toInt(), (hours % HOURS_PER_DAY).toInt())
    }

    /** @return [types] in the order the screen always lists record types. */
    fun ordered(types: Collection<RecordType>): List<RecordType> = RecordType.entries.filter { it in types }

    private const val MILLIS_PER_SECOND = 1_000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val MILLIS_PER_MINUTE = 60_000L
    private const val MINUTES_PER_HOUR = 60L
    private const val HOURS_PER_DAY = 24L
    private const val MINUTES_PER_DAY = MINUTES_PER_HOUR * HOURS_PER_DAY
}

/**
 * The order the Survey screen lists destinations in: the two most people pick first, gRPC, which
 * few use, last. Display only; the survey starts destinations in [Destination] order.
 */
internal val DESTINATION_ORDER = listOf(
    Destination.NS_ANALYTICS, Destination.COMMUNITY, Destination.LOG_FILES, Destination.MQTT, Destination.GRPC,
)

/** The facts about the setup that both the Ready form and the Recording layout derive from. */
internal class FormFacts(inputs: SurveyInputs) {
    val policy: SurveyPolicyState = inputs.runtime.policy
    val info: DestinationInfo = inputs.destinationInfo
    val effective: SurveySetup = policy.effectiveSetup(inputs.userSetup)
    /** The setup's types after the organization and Phone state rules; a Scout-only type only with a paired Scout. */
    val effectiveTypes: Set<RecordType> = DestinationCapabilities.effectiveRecordTypes(
        effective.recordTypes, inputs.autoIncludePhoneState, policy.phoneStateForcedOff,
    ).filterTo(linkedSetOf()) { RecordTypeAvailability.isCandidate(it, inputs.scoutPaired) }
    val phoneStateIncluded: Boolean = inputs.autoIncludePhoneState && !policy.phoneStateForcedOff &&
        RecordType.CELLULAR in effective.recordTypes
    val availableDestinations: List<Destination> = DESTINATION_ORDER.filter { policy.isDestinationAvailable(it) }
    val visibleDestinations: List<Destination> =
        availableDestinations.filter { it !in inputs.hiddenDestinations || isOn(it) }
    val scoutPaired: Boolean = inputs.scoutPaired

    /** The record types offered: the organization's policy, and Scout-only types only with a paired Scout. */
    val availableTypes: List<RecordType> = RecordTypeAvailability.available(policy, scoutPaired)
    val allTypesManaged: Boolean = RecordTypeAvailability.candidates(scoutPaired).all { policy.lockFor(it).isManaged }

    /** @return The selected Scout-only types a destination that takes [received] does not take, in display order. */
    fun scoutOnlyNotTaken(received: Set<RecordType>): List<RecordType> =
        availableTypes.filter { it.needsScout && it in effectiveTypes && it !in received }
    val allDestinationsManaged: Boolean =
        Destination.entries.all { policy.lockFor(it).isManaged || it in policy.blockedDestinations }

    /** A destination counts as on only when it is in the setup and has what it needs to run. */
    fun isOn(destination: Destination): Boolean = destination in effective.destinations && info.isReady(destination)
}

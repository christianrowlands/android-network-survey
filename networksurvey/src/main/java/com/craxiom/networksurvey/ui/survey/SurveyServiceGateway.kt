package com.craxiom.networksurvey.ui.survey

import android.location.Location
import android.location.LocationListener
import com.craxiom.networksurvey.logging.RawFramesProgress
import com.craxiom.networksurvey.scout.model.WifiSource
import com.craxiom.networksurvey.services.NetworkSurveyService
import com.craxiom.networksurvey.services.controller.WifiSourceSwitch
import com.craxiom.networksurvey.survey.engine.SurveyFinds
import com.craxiom.networksurvey.survey.engine.SurveyOrigin
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.engine.SurveyStartResult
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.status.LeftOutItem
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Future

/**
 * The slice of [NetworkSurveyService] the Survey screen uses. Every start and stop goes through
 * the service's survey coordinator; the screen never toggles a destination directly.
 */
interface SurveyServiceGateway {
    val state: StateFlow<SurveyRuntimeState>

    fun counts(): Map<RecordType, Long>

    fun lastRecordTimeMs(): Long?

    /** How many different networks and cells the session heard, and the trail of where surveys have been. */
    fun finds(): SurveyFinds? = null

    /** Per record type counts of the records saved for the community databases this session. */
    fun communityCounts(): Map<RecordType, Long>

    /** When the last record was saved for the community databases, or null if none has been. */
    fun communityLastRecordTimeMs(): Long?

    /** The Mission ID of the running mission session, or null when none is active. */
    fun activeMissionId(): String?

    /** What [startWorkingSetup] would do right now, or null when unknown. Reads settings, so call it off the main thread. */
    fun plan(): SurveyPlan? = null

    /** What [runtime] asked for and isn't getting. */
    fun leftOut(runtime: SurveyRuntimeState): List<LeftOutItem> = emptyList()

    /** Starts the user's working setup with the organization's locks applied. */
    fun startWorkingSetup(): Future<SurveyStartResult>

    /** Changes the running survey to the working setup (with locks) without rolling the Mission ID. */
    fun applyWorkingSetup(): Future<SurveyStartResult>

    fun stop(): Future<SurveyStartResult>

    /** Retries what the running survey asked for and left out, whoever started it. */
    fun retrySkipped(): Future<SurveyStartResult?>

    /** True when MQTT has a broker, including one an Intent API request supplied. */
    fun isMqttBrokerConfigured(): Boolean

    fun latestLocation(): Location?

    fun registerLocationListener(listener: LocationListener)

    fun unregisterLocationListener(listener: LocationListener)

    /** Asks to change where Wi-Fi comes from; refused while a survey records. */
    fun requestWifiSource(source: WifiSource): WifiSourceSwitch = WifiSourceSwitch.UNCHANGED

    /** What the raw frames files saved this survey, or null while raw frames are not saved. */
    fun rawFrames(): RawFramesProgress? = null
}

/** The production [SurveyServiceGateway], a thin pass-through to the bound service. */
class NetworkSurveyServiceGateway(private val service: NetworkSurveyService) : SurveyServiceGateway {

    override val state: StateFlow<SurveyRuntimeState> get() = service.surveyStateFlow

    override fun counts(): Map<RecordType, Long> = service.sessionCounters.snapshot()

    override fun lastRecordTimeMs(): Long? = service.sessionCounters.lastRecordTimeMs()

    override fun finds(): SurveyFinds = service.surveyFinds

    override fun communityCounts(): Map<RecordType, Long> = service.communityCounters.snapshot()

    override fun communityLastRecordTimeMs(): Long? = service.communityCounters.lastRecordTimeMs()

    override fun activeMissionId(): String? = service.rolledMissionId?.takeIf { service.isMissionSessionActive }

    override fun plan(): SurveyPlan = service.surveyPlan

    override fun leftOut(runtime: SurveyRuntimeState): List<LeftOutItem> = service.getLeftOutItems(runtime)

    override fun startWorkingSetup(): Future<SurveyStartResult> = service.startSurvey(null, SurveyOrigin.USER)

    override fun applyWorkingSetup(): Future<SurveyStartResult> = service.applySurveySetup(null, SurveyOrigin.USER)

    override fun stop(): Future<SurveyStartResult> = service.stopSurvey(SurveyOrigin.USER)

    override fun retrySkipped(): Future<SurveyStartResult?> = service.retrySkippedSurveyItems()

    override fun isMqttBrokerConfigured(): Boolean = service.hasMqttBrokerConfigured()

    override fun latestLocation(): Location? = service.primaryLocationListener?.latestLocation

    override fun registerLocationListener(listener: LocationListener) {
        service.primaryLocationListener?.registerListener(listener)
    }

    override fun unregisterLocationListener(listener: LocationListener) {
        service.primaryLocationListener?.unregisterListener(listener)
    }

    override fun requestWifiSource(source: WifiSource): WifiSourceSwitch = service.requestWifiSource(source)

    override fun rawFrames(): RawFramesProgress? = service.wifiRawProgress
}

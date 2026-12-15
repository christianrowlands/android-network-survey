package com.craxiom.networksurvey.services

import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.craxiom.networksurvey.constants.CdrPermissions
import com.craxiom.networksurvey.scout.ScoutPolicy
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.engine.SurveyOutputs
import com.craxiom.networksurvey.survey.engine.SurveyTypeResolver
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType

/**
 * Connects the [com.craxiom.networksurvey.survey.engine.SurveyOrchestrator] to the
 * [NetworkSurveyService] through thin adapters over the service's existing per-destination start
 * and stop methods. Those methods keep carrying the permission, radio, MDM and backpressure logic;
 * nothing is reimplemented here.
 */
class ServiceSurveyOutputs(private val service: NetworkSurveyService) : SurveyOutputs {

    override fun activeTypes(destination: Destination): Set<RecordType> = when (destination) {
        Destination.LOG_FILES -> RecordType.entries.filterTo(mutableSetOf()) { isFileLogging(it) }
        Destination.MQTT -> if (service.isMqttStreamingActive) service.mqttStreamTypes else emptySet()
        Destination.NS_ANALYTICS -> if (service.isNsAnalyticsScanningActive) service.nsAnalyticsTypes else emptySet()
        Destination.GRPC -> if (service.isGrpcActiveOrConnecting) service.grpcStreamTypes else emptySet()
        Destination.COMMUNITY -> if (service.isUploadScanningActive) service.communityTypes else emptySet()
    }

    override fun isRunning(destination: Destination): Boolean = when (destination) {
        Destination.LOG_FILES -> RecordType.entries.any { isFileLogging(it) }
        Destination.MQTT -> service.isMqttStreamingActive
        Destination.NS_ANALYTICS -> service.isNsAnalyticsScanningActive
        Destination.GRPC -> service.isGrpcActiveOrConnecting
        Destination.COMMUNITY -> service.isUploadScanningActive
    }

    override fun probeDestination(destination: Destination): SkipReason? = when (destination) {
        Destination.LOG_FILES -> null
        Destination.NS_ANALYTICS -> if (service.isNsAnalyticsRegistered) null else SkipReason.NOT_REGISTERED
        Destination.MQTT -> if (service.hasMqttBrokerConfigured()) null else SkipReason.NOT_CONFIGURED
        Destination.GRPC -> if (service.hasGrpcServerConfigured()) null else SkipReason.NOT_CONFIGURED
        Destination.COMMUNITY -> if (communityTargets().isEmpty()) SkipReason.NO_UPLOAD_TARGET else null
    }

    override fun probeRecordType(type: RecordType): SkipReason? = when (type) {
        RecordType.BLUETOOTH -> when {
            !service.hasBluetoothPermissions() -> SkipReason.PERMISSION_MISSING
            !service.isBluetoothReady -> SkipReason.RADIO_OFF
            else -> null
        }

        RecordType.CDR -> if (hasAll(CdrPermissions.CDR_REQUIRED_PERMISSIONS)) null else SkipReason.PERMISSION_MISSING

        // Only the Scout hears Wi-Fi clients and raw frames; a Scout outage keeps the type, like Wi-Fi.
        // The policy is read here too: the source switch it causes lands on the Scout thread later.
        RecordType.WIFI_CLIENTS, RecordType.WIFI_RAW ->
            if (service.canRecordWifiClients() && ScoutPolicy.isAllowed(service)) null else SkipReason.NEEDS_SCOUT

        else -> null
    }

    override fun communityTargets(): Set<RecordType> = SurveyTypeResolver.communityTargets(service)

    override fun autoIncludePhoneState(): Boolean = SurveyTypeResolver.autoIncludePhoneState(service)

    override fun mqttSendsWithoutRecordTypes(): Boolean = service.mqttSendsWithoutRecordTypes()

    override fun holdRecords(): AutoCloseable = service.holdRecordProcessing()

    override fun setFileLoggingEnabled(type: RecordType, enabled: Boolean): Boolean {
        val result: Boolean? = when (type) {
            RecordType.CELLULAR -> service.toggleCellularLogging(enabled)
            RecordType.PHONE_STATE -> service.togglePhoneStateLogging(enabled)
            RecordType.WIFI -> service.toggleWifiLogging(enabled)
            RecordType.BLUETOOTH -> service.toggleBluetoothLogging(enabled)
            RecordType.GNSS -> service.toggleGnssLogging(enabled)
            RecordType.CDR -> service.toggleCdrLogging(enabled)
            RecordType.WIFI_CLIENTS -> service.toggleWifiClientsLogging(enabled)
            RecordType.WIFI_RAW -> service.toggleWifiRawLogging(enabled)
        }
        return result == enabled
    }

    override fun startMqtt(types: Set<RecordType>): Boolean = service.connectToMqttBrokerForSurvey(types)

    override fun updateMqttTypes(types: Set<RecordType>) = service.setMqttStreamTypes(types)

    override fun stopMqtt() = service.disconnectFromMqttBroker()

    override fun startNsAnalytics(types: Set<RecordType>): Boolean =
        service.toggleNsAnalyticsScanning(true, types).success

    override fun updateNsAnalyticsTypes(types: Set<RecordType>) = service.setNsAnalyticsTypes(types)

    override fun stopNsAnalytics() {
        service.toggleNsAnalyticsScanning(false)
    }

    override fun startGrpc(types: Set<RecordType>): Boolean = service.connectToGrpcServerForSurvey(types)

    override fun updateGrpcTypes(types: Set<RecordType>) = service.setGrpcStreamTypes(types)

    override fun stopGrpc() = service.disconnectFromGrpcServer()

    override fun startCommunity(types: Set<RecordType>): Boolean = service.toggleUploadRecordSaving(true, types).success

    override fun updateCommunityTypes(types: Set<RecordType>) = service.setCommunityTypes(types)

    override fun stopCommunity() {
        service.toggleUploadRecordSaving(false, emptySet())
    }

    override fun endMissionSession() = service.endMissionSession()

    private fun hasAll(permissions: Array<String>): Boolean = permissions.all {
        ContextCompat.checkSelfPermission(service, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun isFileLogging(type: RecordType): Boolean = when (type) {
        RecordType.CELLULAR -> service.isCellularLoggingEnabled
        RecordType.PHONE_STATE -> service.isPhoneStateLoggingEnabled
        RecordType.WIFI -> service.isWifiLoggingEnabled
        RecordType.BLUETOOTH -> service.isBluetoothLoggingEnabled
        RecordType.GNSS -> service.isGnssLoggingEnabled
        RecordType.CDR -> service.isCdrLoggingEnabled
        RecordType.WIFI_CLIENTS -> service.isWifiClientsLoggingEnabled
        RecordType.WIFI_RAW -> service.isWifiRawLoggingEnabled
    }
}

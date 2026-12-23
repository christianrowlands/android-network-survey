package com.craxiom.networksurvey.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.services.NetworkSurveyService
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.survey.engine.SurveyStartResult
import com.craxiom.networksurvey.survey.mdm.ManagedState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.SurveySetup
import com.craxiom.networksurvey.survey.setup.SurveySetupStore
import com.craxiom.networksurvey.survey.status.LeftOutItem
import com.craxiom.networksurvey.ui.survey.NetworkSurveyServiceGateway
import com.craxiom.networksurvey.ui.survey.SurveyServiceGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What came of a Start tap. */
enum class CarStartOutcome {
    STARTED,

    /** Nothing in the survey setup can receive records yet, but log files could. */
    NEEDS_DESTINATION,

    /** Android or the survey refused, and only the phone can sort it out. */
    FAILED,
}

/** Binds the car session to the survey service, and starts and stops the person's own survey. */
class CarSurveyConnection(private val context: Context) {
    /** The survey service, or null while it is not connected. */
    var gateway: SurveyServiceGateway? = null
        private set

    /** What the last Start came to, for [leftOut]. */
    private var lastStart: SurveyStartResult? = null

    private val serviceIntent = Intent(context, NetworkSurveyService::class.java)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? NetworkSurveyService.SurveyServiceBinder)?.service ?: return
            gateway = NetworkSurveyServiceGateway(service)
            CarLog.event("service: connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            gateway = null
            CarLog.event("service: disconnected")
        }
    }

    fun bind() {
        val bound = context.bindService(serviceIntent, connection, Context.BIND_AUTO_CREATE)
        CarLog.event("service: bind returned $bound")
    }

    /** Unbinds without stopping a running survey. */
    fun unbind() {
        gateway = null
        context.unbindService(connection)
        CarLog.event("service: unbound, survey service is ${CarLog.surveyServiceState(context)}")
    }

    /** What Start would do right now, or null while the survey service is not connected. */
    suspend fun plan(): SurveyPlan? = gateway?.let { withContext(Dispatchers.IO) { it.plan() } }

    /** What the last Start asked for and did not get, and a driver could fix later on the phone. */
    fun leftOut(): List<LeftOutItem> =
        gateway?.let { it.leftOut(it.state.value.copy(lastResult = lastStart)) }.orEmpty()

    /** Starts the survey set up on the phone. Leaves a survey that is already running alone. */
    suspend fun start(): CarStartOutcome {
        CarLog.event("start: tapped, ${CarLog.phoneState(context)}")
        lastStart = null
        val survey = gateway ?: return CarStartOutcome.FAILED
        if (survey.state.value.isRecording) return CarStartOutcome.STARTED
        if (!sendStartCommand()) return CarStartOutcome.FAILED
        val result = resultOf("start") { survey.startWorkingSetup().get() } ?: return CarStartOutcome.FAILED
        lastStart = result
        CarLog.event("start: recording=${result.recording} skipped=${result.skipped}")
        if (!result.recording) {
            val logFilesAllowed = survey.state.value.policy.lockFor(Destination.LOG_FILES) != ManagedState.OFF
            return if (logFilesAllowed && hasNowhereToSave(result)) CarStartOutcome.NEEDS_DESTINATION else CarStartOutcome.FAILED
        }
        val foreground = withTimeoutOrNull(FOREGROUND_WAIT_MS) {
            while (!CarLog.isSurveyForeground(context)) delay(FOREGROUND_CHECK_MS)
            true
        } ?: false
        CarLog.event("start: service=${CarLog.surveyServiceState(context)} records=${survey.counts().values.sum()}")
        if (foreground) return CarStartOutcome.STARTED
        // Android would end this survey as soon as the car disconnects, so do not pretend it runs
        stop()
        return CarStartOutcome.FAILED
    }

    /** Adds log files to the survey set up on the phone, then starts it. */
    suspend fun saveOnPhoneAndStart(): CarStartOutcome {
        withContext(Dispatchers.IO) {
            val store = SurveySetupStore(PreferenceManager.getDefaultSharedPreferences(context))
            val setup = store.getCurrentSetup()
            store.setCurrentSetup(SurveySetup.custom(setup.recordTypes, setup.destinations + Destination.LOG_FILES))
        }
        return start()
    }

    suspend fun stop() {
        val survey = gateway ?: return
        resultOf("stop") { survey.stop().get() }?.let { CarLog.event("stop: done") }
    }

    private suspend fun resultOf(name: String, command: () -> SurveyStartResult): SurveyStartResult? = try {
        withContext(Dispatchers.IO) { command() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CarLog.failure("$name: failed", e)
        null
    }

    /**
     * Tries a plain start first, which Android allows while the car shows the app. Android crashes
     * an app whose startForegroundService is then refused the location type, so that is the fallback.
     */
    private fun sendStartCommand(): Boolean {
        try {
            context.startService(serviceIntent)
            return true
        } catch (e: IllegalStateException) {
            CarLog.failure("start: startService refused", e)
        }
        return try {
            ContextCompat.startForegroundService(context, serviceIntent)
            true
        } catch (e: IllegalStateException) {
            CarLog.failure("start: startForegroundService refused", e)
            false
        }
    }

    companion object {
        private const val FOREGROUND_CHECK_MS = 250L
        private const val FOREGROUND_WAIT_MS = 8_000L

        private val NOT_SET_UP = setOf(
            SkipReason.NOT_CONFIGURED, SkipReason.NOT_REGISTERED, SkipReason.NO_UPLOAD_TARGET,
            SkipReason.BLOCKED_BY_POLICY, SkipReason.TURNED_OFF_BY_ORGANIZATION,
        )

        /**
         * True when the survey failed only because no destination is set up, which log files would
         * solve. They would not help with a radio that is off or a missing permission.
         */
        fun hasNowhereToSave(result: SurveyStartResult): Boolean =
            Destination.LOG_FILES !in result.destinations && result.skipped.values.all { it in NOT_SET_UP }
    }
}

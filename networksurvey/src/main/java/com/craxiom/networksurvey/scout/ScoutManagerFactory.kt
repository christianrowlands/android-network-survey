package com.craxiom.networksurvey.scout

import android.content.Context
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.scout.link.GattScoutTransport
import com.craxiom.networksurvey.scout.link.ScoutScanner

/**
 * Creates the process-wide [ScoutManager] with its own Scout thread. The manager starts on first
 * use, so a phone that never pairs a Scout never runs it.
 */
internal fun createScoutManager(context: Context): ScoutManager {
    val thread = ScoutThread()
    return ScoutManager(
        store = ScoutStore(PreferenceManager.getDefaultSharedPreferences(context)),
        environment = AndroidScoutEnvironment(context) { thread.handler },
        dispatcher = thread.dispatcher,
        transportFactory = { GattScoutTransport(context, thread.handler) },
        scannerFactory = { onSightings, onFailed -> ScoutScanner(context, thread.handler, onSightings, onFailed) },
    )
}

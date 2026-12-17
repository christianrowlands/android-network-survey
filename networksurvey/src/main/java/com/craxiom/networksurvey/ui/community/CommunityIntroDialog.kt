package com.craxiom.networksurvey.ui.community

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.ui.common.CountFormat
import com.craxiom.networksurvey.ui.common.dialogs.NsConfirmationDialog
import com.craxiom.networksurvey.util.PreferenceUtils

/**
 * The one-time explanation before the Community databases destination is first turned on: what is
 * shared, with whom, and when it uploads (by hand unless Upload automatically is on), so nobody is
 * surprised by uploads or by records that never leave the phone.
 */
object CommunityIntro {

    /** @return True until the user has turned the Community databases on once. */
    fun isNeeded(context: Context): Boolean = !PreferenceManager.getDefaultSharedPreferences(context)
        .getBoolean(NetworkSurveyConstants.PROPERTY_COMMUNITY_INTRO_SEEN, false)

    fun markSeen(context: Context) = PreferenceManager.getDefaultSharedPreferences(context).edit {
        putBoolean(NetworkSurveyConstants.PROPERTY_COMMUNITY_INTRO_SEEN, true)
    }
}

/**
 * Asks before the Community databases are turned on for the first time. Turn on marks the
 * explanation seen before [onTurnOn] runs, so the caller can repeat the action that asked.
 */
@Composable
fun CommunityIntroDialog(onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val auto = remember { PreferenceUtils.isAutoUploadEnabled(context) }
    val wifiOnly = remember { PreferenceUtils.isAutoUploadWifiOnly(context) }
    val every = CountFormat.format(NetworkSurveyConstants.AUTO_UPLOAD_RECORD_THRESHOLD)
    val schedule = when {
        !auto -> stringResource(R.string.community_intro_dialog_manual)
        wifiOnly -> stringResource(R.string.community_intro_dialog_auto_wifi, every)
        else -> stringResource(R.string.community_intro_dialog_auto, every)
    }
    NsConfirmationDialog(
        title = stringResource(R.string.community_intro_dialog_title),
        message = stringResource(R.string.community_intro_dialog_body) + PARAGRAPH + schedule,
        confirmText = stringResource(R.string.community_intro_dialog_confirm),
        onConfirm = {
            CommunityIntro.markSeen(context)
            onTurnOn()
        },
        onDismiss = onDismiss,
    )
}

private const val PARAGRAPH = "\n\n"

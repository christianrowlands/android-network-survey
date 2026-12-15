package com.craxiom.networksurvey.scout

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.craxiom.networksurvey.NetworkSurveyActivity
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.scout.ScoutPageText
import timber.log.Timber

/**
 * The NS Scout alerts a running survey posts ([ScoutAlert]) on their own channel, so a user can
 * silence them without silencing the survey's ongoing notification. Each kind replaces its last
 * alert instead of stacking. Tapping one opens the app.
 */
object ScoutAlertNotification {
    const val CHANNEL_ID = "scout_alerts"

    private const val STOPPED_ID = 31_001
    private const val BATTERY_ID = 31_002

    /** At or below this the battery alert says the Scout turns itself off soon. */
    private const val CRITICAL_PERCENT = 10

    /** What an alert says. */
    data class Content(val title: String, val text: String)

    /** Creates the channel. Safe to call repeatedly. */
    fun createNotificationChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.scout_alert_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = context.getString(R.string.scout_alert_channel_description) }
        manager.createNotificationChannel(channel)
    }

    /** @return What [alert] says, or null for one this app has no words for. */
    fun content(resources: Resources, alert: ScoutAlert): Content? = when (alert) {
        is ScoutAlert.StoppedOnItsOwn -> ScoutPageText.stoppedRes(alert.reason)?.let { why ->
            Content(
                resources.getString(R.string.scout_alert_stopped_title, alert.scoutName),
                resources.getString(R.string.scout_alert_stopped_text, resources.getString(why)),
            )
        }

        is ScoutAlert.BatteryLow -> Content(
            resources.getString(R.string.scout_alert_battery_title, alert.scoutName, alert.percent),
            resources.getString(if (alert.threshold <= CRITICAL_PERCENT) R.string.scout_alert_battery_critical_text else R.string.scout_alert_battery_low_text),
        )
    }

    /** Posts [alert]. Without the notification permission it is only logged. */
    fun show(context: Context, alert: ScoutAlert) {
        val content = content(context.resources, alert) ?: return
        createNotificationChannel(context)
        val (id, icon) = when (alert) {
            is ScoutAlert.StoppedOnItsOwn -> STOPPED_ID to R.drawable.ic_sensors_off
            is ScoutAlert.BatteryLow -> BATTERY_ID to R.drawable.ic_battery_alert
        }
        val open = Intent(context, NetworkSurveyActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
        Timber.i("NS Scout alert: %s", alert)
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "Unable to show an NS Scout alert, notification permission denied")
        }
    }
}

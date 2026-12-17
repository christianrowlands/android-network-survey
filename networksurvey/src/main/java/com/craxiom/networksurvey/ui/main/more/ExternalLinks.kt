package com.craxiom.networksurvey.ui.main.more

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import timber.log.Timber

/** The web pages the app links to, and the one way it opens them. */
object ExternalLinks {
    const val USER_MANUAL = "https://networksurvey.app/manual"
    const val MESSAGING_DOCS = "https://messaging.networksurvey.app/"
    const val REPORT_ISSUE = "https://github.com/christianrowlands/android-network-survey/issues/new/choose"
    const val GITHUB = "https://github.com/christianrowlands/android-network-survey"
    const val PRIVACY_POLICY = "https://networksurvey.app/privacy-policy"

    /**
     * The community Discord server. A networksurvey.app redirect rather than a discord.gg invite,
     * so the invite can change without an app release.
     */
    const val DISCORD = "https://networksurvey.app/discord/app"

    /** The Discord forum where users discuss 5G gNB ID lengths, through the same kind of redirect. */
    const val GNB_ID_LENGTHS_DISCORD = "https://networksurvey.app/discord/gnb-id-lengths"

    /** The NS Scout page's board list: which boards work and where to buy them. */
    const val NS_SCOUT = "https://networksurvey.app/scout#what-you-need"

    /** The NS Scout web installer's address, as the app shows it. */
    const val NS_SCOUT_INSTALLER_HOST = "install.networksurvey.app"

    /** The NS Scout web installer, opened from a computer. */
    const val NS_SCOUT_INSTALLER = "https://$NS_SCOUT_INSTALLER_HOST/"

    /** Opens [url] in the browser. @return False when no app on the phone can open it. */
    fun open(context: Context, url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        true
    } catch (e: ActivityNotFoundException) {
        Timber.w(e, "No app can open %s", url)
        false
    }
}

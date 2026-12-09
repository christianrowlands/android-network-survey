package com.craxiom.networksurvey.ui.settings

import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.composable
import com.craxiom.networksurvey.ui.main.NavDrawerOption
import com.craxiom.networksurvey.ui.main.NavOption
import com.craxiom.networksurvey.ui.main.SharedViewModel
import com.craxiom.networksurvey.ui.settings.gnb.GnbIdLengthsScreen

/** The Settings page and the pages it opens that live with it (uploads, map settings and gNB ID lengths). */
fun NavGraphBuilder.settingsPages(mainNavController: NavHostController, sharedViewModel: SharedViewModel) {
    val openOrganization = { mainNavController.navigate(NavOption.OrganizationSettings.name) }

    composable(NavDrawerOption.Settings.name) {
        val navigation = remember(mainNavController, sharedViewModel) {
            SettingsNavigation(
                onBack = { mainNavController.navigateUp() },
                onOpenNsAnalytics = { mainNavController.navigate(NavDrawerOption.NsAnalyticsConnection.name) },
                onOpenUploads = { mainNavController.navigate(NavOption.UploadSettings.name) },
                onOpenMapSettings = { mainNavController.navigate(NavOption.TowerMapSettings.name) },
                onOpenGnbIdLengths = { mainNavController.navigate(NavOption.GnbIdLengths.name) },
                onOpenSsidExclusions = { mainNavController.navigate(NavOption.SsidExclusionList.name) },
                onOpenPrivacyZones = { mainNavController.navigate(NavOption.PrivacyZones.name) },
                onOpenOrganization = openOrganization,
                onBackgroundLocationRationale = sharedViewModel::showBackgroundLocationRationale,
            )
        }
        SettingsScreen(navigation)
    }

    composable(NavOption.UploadSettings.name) {
        UploadSettingsScreen(onBack = { mainNavController.navigateUp() }, onOpenOrganization = openOrganization)
    }

    composable(NavOption.TowerMapSettings.name) {
        MapSettingsScreen(
            onBack = { mainNavController.navigateUp() },
            onOpenProviderColors = { mainNavController.navigate(NavOption.ProviderColorOverrides.name) },
        )
    }

    composable(NavOption.GnbIdLengths.name) {
        GnbIdLengthsScreen(viewModel = viewModel(), onNavigateUp = { mainNavController.navigateUp() })
    }
}

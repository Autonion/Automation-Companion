package com.autonion.automationcompanion.ui.components

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.AutomationRoutes

@Composable
internal fun rememberReleaseNotice(): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { OnboardingPreferences.getInstance(context) }
    val version = BuildConfig.VERSION_CODE
    val freshInstall = remember(context) {
        prefs.lastSeenWhatsNewVersion == 0 && context.packageManager.getPackageInfo(context.packageName, 0)
            .let { it.firstInstallTime == it.lastUpdateTime }
    }
    var unread by remember { mutableStateOf(!freshInstall && prefs.shouldShowWhatsNew(version)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (freshInstall) prefs.markWhatsNewDismissed(version)
        unread = prefs.shouldShowWhatsNew(version)
    }
    return unread
}

@Composable
fun WhatsNewCard(versionName: String, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    val release = remember(versionName) { WhatsNewRepository.getCurrentRelease(versionName) }
    AppPanel(modifier, tinted = true) {
        PanelRow(HomeGlyph.Notes, "What’s new in $versionName",
            "Record with Trace and " + (release.features.size - 1) + " more updates",
            { onNavigate(AutomationRoutes.WHATS_NEW) }, compact = true)
    }
}

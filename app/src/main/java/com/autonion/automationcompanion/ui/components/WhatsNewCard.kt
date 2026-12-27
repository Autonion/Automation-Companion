package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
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
    // Only opening What's new marks a release read, including on the first install.
    var unread by remember(prefs, version) { mutableStateOf(prefs.shouldShowWhatsNew(version)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        unread = prefs.shouldShowWhatsNew(version)
    }
    return unread
}

@Composable
internal fun ReleaseNoticeDot(modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).background(panels.soft, CircleShape)
        .semantics { stateDescription = "Unread release notes" })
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

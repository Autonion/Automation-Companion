package com.autonion.automationcompanion.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.ui.AdaptivePanels
import com.autonion.automationcompanion.ui.HomePane

@Composable
fun WhatsNewScreen(
    versionName: String = BuildConfig.VERSION_NAME,
    onBack: () -> Unit,
    onNavigate: (String) -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val release = remember(versionName) { WhatsNewRepository.getCurrentRelease(versionName) }
    LaunchedEffect(release.versionCode) {
        OnboardingPreferences.getInstance(context).markWhatsNewDismissed(release.versionCode)
    }
    AdaptivePanels { pane ->
        val detail = pane == HomePane.Second
        PanelPage(if (detail) "In this release" else "What’s new", onBack.takeUnless { detail }, actions = {
            if (!detail && release.youtubeUrl.isNotBlank()) IconButton({ uriHandler.openUri(release.youtubeUrl) }) {
                Icon(Icons.Default.PlayCircle, "Watch overview", tint = panels.soft)
            }
        }) {
            if (!detail) AppPanel(tinted = true) {
                Box {
                    ContourWave(Modifier.align(Alignment.TopEnd).width(180.dp).height(48.dp))
                    Column(Modifier.padding(18.dp)) {
                        Text("Version $versionName", color = panels.soft, fontSize = 13.sp)
                        Text(release.headline, Modifier.padding(vertical = 8.dp), color = panels.ink,
                            fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text(release.description, color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
            }
            if (pane == HomePane.First) {
                FeatureArt(HomeGlyph.Flow, 200.dp)
                return@PanelPage
            }
            if (!detail) PanelTitle("In this release")
            AppPanel {
                release.features.forEachIndexed { i, item ->
                    PanelRow(item.glyph, item.title, item.description,
                        item.route?.let { route -> { onNavigate(route) } }, divider = i > 0)
                }
            }
            Text("Find these notes again in Settings.", Modifier.padding(vertical = 18.dp),
                color = panels.sub, fontSize = 13.sp)
            PanelButton("Done", onBack, Modifier.fillMaxWidth())
        }
    }
}

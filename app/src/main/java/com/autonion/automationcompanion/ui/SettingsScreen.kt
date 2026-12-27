package com.autonion.automationcompanion.ui

import android.content.Intent
import com.autonion.automationcompanion.core.ui.PlaybackPreferences
import androidx.compose.material3.Switch
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.window.layout.FoldingFeature
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.features.settings.*
import com.autonion.automationcompanion.features.omni_chatbot.ui.WalkthroughReader

@Composable
internal fun SettingsScreen(onBack: () -> Unit, onOpen: (String) -> Unit, initialBackupPage: BackupPage? = null) {
    var selection by rememberSaveable { mutableStateOf(if (initialBackupPage != null) "backup" else null) }
    var showGuides by rememberSaveable { mutableStateOf(false) }
    if (showGuides) WalkthroughReader(onDismiss = { showGuides = false })
    // Keep the active subpage and the file picker registrations across pane changes.
    var backupPage by rememberSaveable { mutableStateOf(initialBackupPage ?: BackupPage.Export) }
    val details = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val (email, github) = rememberBugReportActions()
    val release = remember { WhatsNewRepository.getCurrentRelease() }
    val unread = rememberReleaseNotice()
    val fold = separatingFold()
    AdaptivePanels(hinge = fold, hingeGap = 24.dp) { pane ->
        val split = pane != HomePane.Whole
        val close: () -> Unit = {
            if (selection == null || (selection == "backup" && initialBackupPage != null)) onBack()
            else selection = null
        }
        if (!split) BackHandler(selection != null, close)
        if (pane == HomePane.First || (!split && selection == null)) {
            val tabletop = pane == HomePane.First && fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
            val updates: @Composable () -> Unit = {
                AppPanel(tinted = true) {
                    PanelRow(HomeGlyph.Notes, "What’s new", "Version " + release.versionName + "  ·  " +
                        release.features.size + " updates", { onOpen(AutomationRoutes.WHATS_NEW) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (unread) ReleaseNoticeDot()
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = panels.muted)
                        }
                    }
                }
            }
            val automations: @Composable () -> Unit = {
                if (!tabletop) PanelTitle("Your automations")
                AppPanel {
                    PanelRow(HomeGlyph.Shield, "Excluded apps", "Choose where automation pauses", { selection = "excluded" },
                        compact = tabletop, selected = split && selection == "excluded")
                    PanelRow(HomeGlyph.Backup, "Backup & restore", "Save a file or restore your data", { selection = "backup" }, true,
                        compact = tabletop, selected = split && (selection == null || selection == "backup"))
                    PanelRow(HomeGlyph.Profile, "Age & compliance", "Google Play age sharing and approval",
                        { onOpen("settings/age_compliance") }, true, compact = tabletop)
                    if (Build.VERSION.SDK_INT >= 36) {
                        val context = LocalContext.current
                        var live by remember(context) { mutableStateOf(PlaybackPreferences.enabled(context)) }
                        DisposableEffect(context) {
                            val prefs = PlaybackPreferences.store(context)
                            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                                live = PlaybackPreferences.enabled(context)
                            }
                            prefs.registerOnSharedPreferenceChangeListener(listener)
                            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
                        }
                        PanelRow(HomeGlyph.Gesture, "Live playback updates",
                            "Show progress in the status bar on supported phones. Stop stays on screen.",
                            { PlaybackPreferences.setEnabled(context, !live) }, true,
                            compact = tabletop, trailing = { Switch(live, { PlaybackPreferences.setEnabled(context, it) }) })
                    }
                }
            }
            val feedback: @Composable () -> Unit = {
                PanelTitle("Help & feedback")
                AppPanel {
                    PanelRow(HomeGlyph.Book, "Walkthroughs", "Step-by-step screenshot guides",
                        { showGuides = true }, compact = tabletop)
                    PanelRow(null, "Video tutorials", "Watch feature demos on YouTube",
                        { selection = "tutorials" }, divider = true, selected = split && selection == "tutorials", compact = tabletop,
                        leading = { WorkspaceIcon(WorkspaceGlyph.Play, Modifier.size(30.dp)) })
                    PanelRow(HomeGlyph.Mail, "Email the developer", "Report a bug privately", email, true, compact = tabletop)
                    PanelRow(HomeGlyph.Ticket, "Open a GitHub issue", "Public issue tracker", github, true, compact = tabletop)
                }
            }
            PanelPage("Settings", onBack, maxContentWidth = if (tabletop) 1000.dp else 620.dp) {
                val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                if (tabletop) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        if (maxWidth >= 660.dp * fontScale) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Column(Modifier.weight(1.1f)) { automations() }
                                Column(Modifier.weight(1f)) { updates(); feedback() }
                            }
                        } else Column { updates(); automations(); feedback() }
                    }
                } else {
                    updates()
                    automations()
                    feedback()
                }
                Text("Autonion  " + BuildConfig.VERSION_NAME, Modifier.align(Alignment.CenterHorizontally)
                    .padding(top = if (tabletop) 12.dp else 30.dp), fontSize = 13.sp, color = panels.muted)
            }
        } else details.SaveableStateProvider(selection ?: "backup") {
            val back = close.takeUnless { split }
            when (selection) {
                "tutorials" -> VideoTutorialsContent(back)
                "excluded" -> ExclusionContent(back)
                else -> BackupContent(back, backupPage, { page ->
                    selection = "backup"
                    backupPage = page
                })
            }
        }
    }
}

private const val BUG_REPORT_EMAIL = "autonion.automationcompanion@gmail.com"
private const val GITHUB_ISSUES_URL = "https://github.com/Autonion/Automation-Companion/issues/new?template=bug_report.md"

@Composable
private fun rememberBugReportActions(): Pair<() -> Unit, () -> Unit> {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    val appVersion = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    } catch (_: Exception) { "unknown" }

    val emailAction: () -> Unit = {
        val subject = "[Bug Report] Automation Companion v$appVersion"
        val body = buildString {
            appendLine("Describe the bug:")
            appendLine()
            appendLine("Steps to reproduce:")
            appendLine("1. ")
            appendLine("2. ")
            appendLine("3. ")
            appendLine()
            appendLine("Expected behavior:")
            appendLine()
            appendLine("--- Device Info (auto-filled) ---")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("App Version: $appVersion")
        }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_EMAIL, arrayOf(BUG_REPORT_EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Send Bug Report"))
        } catch (_: Exception) { /* no email client */ }
    }

    val githubAction: () -> Unit = {
        uriHandler.openUri(GITHUB_ISSUES_URL)
    }

    return Pair(emailAction, githubAction)
}

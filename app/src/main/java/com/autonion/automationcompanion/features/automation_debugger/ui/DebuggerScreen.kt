@file:OptIn(ExperimentalMaterial3Api::class)
package com.autonion.automationcompanion.features.automation_debugger.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.features.automation_debugger.CategorySummary
import com.autonion.automationcompanion.features.automation_debugger.DebuggerViewModel
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.core.tutorials.Tutorial
import com.autonion.automationcompanion.ui.AdaptivePanels
import com.autonion.automationcompanion.ui.HomePane
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.FeatureTipSheet

@Composable
fun DebuggerScreen(
    viewModel: DebuggerViewModel,
    onBack: () -> Unit,
    onCategoryClick: (String) -> Unit
) {
    val summaries by viewModel.categorySummaries.collectAsState()
    val totalCount by viewModel.totalLogCount.collectAsState()
    var showClearDialog by remember { mutableStateOf(false) }
    val startWalkthrough = LocalStartWalkthrough.current

    // ── First-visit Feature Tip ──
    val context = androidx.compose.ui.platform.LocalContext.current
    val onboardingPrefs = remember { OnboardingPreferences.getInstance(context) }
    var showTip by remember { mutableStateOf(!onboardingPrefs.hasTipBeenSeen("debugger")) }

    if (showTip) {
        FeatureTipSheet(
            title = "Automation Debugger",
            tips = listOf(
                "Tap a **category card** to see detailed execution logs",
                "Errors are highlighted in **red**, warnings in **orange**",
                "Use **Clear All** to reset logs when troubleshooting"
            ),
            icon = com.autonion.automationcompanion.ui.components.HomeGlyph.Debugger,
            tutorial = Tutorial.DEBUGGER,
            onShowWalkthrough = { startWalkthrough("debugger") },
            onDismiss = { onboardingPrefs.markTipSeen("debugger"); showTip = false }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear All Logs") },
            text = { Text("This will permanently delete all execution logs across every category.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.clearAll()
                    showClearDialog = false
                }) { Text("Clear", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            }
        )
    }


    var category by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(LogCategory.GESTURE_RECORDING) }
    AdaptivePanels { pane ->
        if (pane == HomePane.Second) {
            LogDetailScreen(viewModel, category, onBack, embedded = true)
            return@AdaptivePanels
        }
        val open: (String) -> Unit = {
            if (pane == HomePane.First) category = it else onCategoryClick(it)
        }
        val active = category.takeIf { pane == HomePane.First }
        PanelPage("Debugger", onBack, actions = {
            TutorialIcon(Tutorial.DEBUGGER, panels.ink)
            IconButton({ startWalkthrough("debugger") }) { Icon(Icons.Outlined.Info, "Take a walkthrough", tint = panels.ink) }
            IconButton({ showClearDialog = true }, enabled = totalCount > 0) {
                Icon(Icons.Default.DeleteOutline, "Clear all logs", tint = if (totalCount > 0) panels.ink else panels.muted)
            }
        }) {
            AppPanel(tinted = true) {
                Box {
                    ContourWave(Modifier.align(Alignment.TopEnd).fillMaxWidth(.4f).height(52.dp))
                    PanelRow(HomeGlyph.Debugger, if (totalCount == 1) "1 log entry" else "$totalCount log entries", "Grouped by feature")
                }
            }
            Spacer(Modifier.height(16.dp))
            val (earlier, current) = summaries.partition { it.category == LogCategory.SEMANTIC_AUTOMATION }
            AppPanel {
                current.forEachIndexed { i, summary -> LogRow(summary, i > 0, active, open) }
            }
            if (earlier.isNotEmpty()) {
                PanelTitle("Earlier versions")
                AppPanel { earlier.forEach { LogRow(it, false, active, open) } }
            }
        }
    }
}

@Composable
private fun LogRow(summary: CategorySummary, divider: Boolean, active: String?, open: (String) -> Unit) {
    val older = summary.category == LogCategory.SEMANTIC_AUTOMATION
    PanelRow(summary.glyph, summary.displayName,
        summary.latestLog?.title ?: if (older) "Older log entries" else "No entries yet",
        { open(summary.category) }, divider, selected = summary.category == active) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(summary.logCount.toString(), Modifier.background(panels.edge, CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp), fontSize = 13.sp, color = panels.soft)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = panels.sub)
        }
    }
}

internal val CategorySummary.glyph: HomeGlyph get() = when (category) {
    LogCategory.GESTURE_RECORDING -> HomeGlyph.Gesture
    LogCategory.UI_RECOGNITION_AI -> HomeGlyph.Recognition
    LogCategory.VISUAL_TRIGGER -> HomeGlyph.Visual
    LogCategory.FLOW_BUILDER -> HomeGlyph.Flow
    LogCategory.SYSTEM_CONTEXT -> HomeGlyph.SignalHub
    LogCategory.CROSS_DEVICE_SYNC -> HomeGlyph.Devices
    else -> HomeGlyph.Archive
}

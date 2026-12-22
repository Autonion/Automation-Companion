package com.autonion.automationcompanion.features.system_context_automation

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.autonion.automationcompanion.automation.actions.ui.displayLabel
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.MainActivity
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import com.autonion.automationcompanion.features.system_context_automation.app_specific.ui.*
import com.autonion.automationcompanion.features.system_context_automation.battery.ui.*
import com.autonion.automationcompanion.features.system_context_automation.location.*
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.engine.accessibility.isAutomationAccessibilityEnabled
import com.autonion.automationcompanion.features.system_context_automation.location.ui.SlotConfigActivity
import com.autonion.automationcompanion.features.system_context_automation.timeofday.ui.*
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.*
import androidx.compose.ui.semantics.selected
import androidx.window.layout.FoldingFeature
import com.autonion.automationcompanion.ui.separatingFold
import com.autonion.automationcompanion.ui.AdaptivePanels
import com.autonion.automationcompanion.ui.HomePane
import com.autonion.automationcompanion.ui.components.*

internal enum class Trigger(val type: String, val label: String, val help: String, val glyph: HomeGlyph,
    val list: Class<*>, val editor: Class<*>) {
    Place("LOCATION", "Location", "Enter or leave a place", HomeGlyph.Location, LocationSlotsActivity::class.java, SlotConfigActivity::class.java),
    Power("BATTERY", "Battery level", "Reach a battery threshold", HomeGlyph.Battery, BatterySlotsActivity::class.java, BatteryConfigActivity::class.java),
    Clock("TIME_OF_DAY", "Time of day", "Run at a scheduled time", HomeGlyph.Time, TimeOfDayActivity::class.java, TimeOfDayConfigActivity::class.java),
    Wifi("WIFI", "Wi-Fi", "Connect to or leave a network", HomeGlyph.Network, WiFiActivity::class.java, WiFiConfigActivity::class.java),
    App("APP", "Apps", "Open or close a chosen app", HomeGlyph.Apps, AppSpecificActivity::class.java, AppSpecificConfigActivity::class.java)
}

@Composable
fun SystemContextMainScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val startWalkthrough = LocalStartWalkthrough.current
    val uriHandler = LocalUriHandler.current

    // ── First-visit Feature Tip ──
    val onboardingPrefs = remember { OnboardingPreferences.getInstance(context) }
    var showTip by remember { mutableStateOf(!onboardingPrefs.hasTipBeenSeen("system_context")) }

    if (showTip) {
        FeatureTipSheet(
            title = "System Context Automation",
            tips = listOf(
                "Tap a **category card** to set up automation rules",
                "Rules run **automatically** in the background when conditions are met",
                "Check the **rule count** on each trigger to find saved automations"
            ),
            icon = com.autonion.automationcompanion.ui.components.HomeGlyph.SignalHub,
            youtubeLink = YouTubeTutorials.SYSTEM_CONTEXT,
            onDismiss = { onboardingPrefs.markTipSeen("system_context"); showTip = false },
            onShowWalkthrough = { showTip = false; startWalkthrough("system_context") }
        )
    }


    val source = remember(context) { AppDatabase.get(context).slotDao().getAllFlow() }
    val slots by source.collectAsState(initial = emptyList())
    val counts = remember(slots) { slots.groupingBy { it.triggerType }.eachCount() }
    var selected by rememberSaveable { mutableStateOf(Trigger.Wifi) }
    val hinge = separatingFold()
    AdaptivePanels(hinge = hinge, hingeGap = 16.dp) { pane ->
        if (pane == HomePane.Second) {
            key(selected) { RulePane(selected, onBack) }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val tabletop = pane == HomePane.First && hinge?.orientation == FoldingFeature.Orientation.HORIZONTAL
                val columns = when {
                    tabletop && maxWidth >= 680.dp * scale -> 5
                    tabletop && maxWidth >= 436.dp * scale -> 3
                    maxWidth >= 332.dp * scale -> 2
                    else -> 1
                }
                PanelPage("System Context", onBack, actions = {
                    IconButton({ uriHandler.openUri(YouTubeTutorials.SYSTEM_CONTEXT) }) {
                        Icon(Icons.Default.PlayCircle, "Watch video tutorial", tint = panels.sub)
                    }
                    IconButton({ startWalkthrough("system_context") }) {
                        Icon(Icons.Outlined.Info, "Take a walkthrough", tint = panels.sub)
                    }
                }, maxContentWidth = if (tabletop) 1000.dp else 620.dp) {
                    if (!tabletop || this@BoxWithConstraints.maxHeight >= 300.dp) {
                        Text("What should start your automation?", color = panels.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Choose a trigger to set up or edit its rules.", Modifier.padding(top = 5.dp, bottom = 20.dp),
                            color = panels.sub, fontSize = 14.sp)
                    }
                    Trigger.entries.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { index, trigger ->
                                val active = pane == HomePane.First && trigger == selected
                                val single = row.size == 1
                                val count = counts[trigger.type] ?: 0
                                val ruleCount = when (count) { 0 -> "No rules"; 1 -> "1 rule"; else -> "$count rules" }
                                val shape = RoundedCornerShape(24.dp)
                                ContourCard(CardPosition(index, row.size, trigger.ordinal * .21f),
                                    if (tabletop) Contour.Wave else if (single) Contour.Side else if (index == 0) Contour.Left else Contour.Right,
                                    false, {
                                        if (pane == HomePane.First) selected = trigger
                                        else context.startActivity(Intent(context, trigger.list))
                                    }, Modifier.weight(1f).fillMaxHeight()
                                        .then(if (pane == HomePane.First) Modifier.semantics { this.selected = active } else Modifier)
                                        .then(if (active) Modifier.border(2.dp, panels.soft, shape) else Modifier)) {
                                    if (tabletop) {
                                        Column(Modifier.fillMaxSize().heightIn(min = 116.dp).padding(12.dp),
                                            verticalArrangement = Arrangement.Center) {
                                            HomeIcon(trigger.glyph, Modifier.size(34.dp))
                                            Text(trigger.label, Modifier.padding(top = 6.dp), fontSize = 14.sp, lineHeight = 18.sp,
                                                color = panels.ink, fontWeight = FontWeight.Bold)
                                            Text(ruleCount, fontSize = 13.sp, color = panels.soft)
                                        }
                                    } else Row(Modifier.heightIn(min = if (single) 120.dp else 186.dp).fillMaxHeight()
                                        .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        if (single) {
                                            HomeIcon(trigger.glyph, Modifier.size(46.dp))
                                            Spacer(Modifier.width(16.dp))
                                        }
                                        Column(Modifier.weight(1f).fillMaxHeight()) {
                                            if (!single) {
                                                HomeIcon(trigger.glyph, Modifier.size(42.dp))
                                                Spacer(Modifier.height(14.dp))
                                            }
                                            Text(trigger.label, color = panels.ink, fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp, lineHeight = 22.sp)
                                            Text(trigger.help, Modifier.padding(top = 4.dp, bottom = 10.dp),
                                                fontSize = 13.sp, lineHeight = 18.sp, color = panels.sub)
                                            Spacer(Modifier.weight(1f))
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(ruleCount,
                                                    Modifier.weight(1f), color = panels.soft, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = panels.sub)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RulePane(trigger: Trigger, back: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    fun edit(id: Long = -1L) {
        val intent = Intent(activity, trigger.editor)
        if (id != -1L) intent.putExtra("slotId", id)
        activity.startActivity(intent)
    }
    when (trigger) {
        Trigger.Wifi -> WiFiSlotsScreen(back, { edit() }, { grant ->
            activity.namedWifiPermissions.request(onGranted = grant)
        }, { edit(it) }, embedded = true)
        Trigger.App -> AppSpecificSlotsScreen(back, { edit() }, { edit(it) }, embedded = true)
        Trigger.Power -> BatterySlotsScreen(back, { edit() }, { edit(it) }, embedded = true)
        Trigger.Clock -> TimeOfDaySlotsScreen(back, { edit() }, { edit(it) }, embedded = true)
        Trigger.Place -> {
            val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
                if (isAutomationAccessibilityEnabled(activity)) edit()
            }
            LocationSlotsScreen(onAddClicked = {
                if (isAutomationAccessibilityEnabled(activity)) edit()
                else android.app.AlertDialog.Builder(activity)
                    .setTitle("Use Accessibility for automation?")
                    .setMessage(R.string.flow_recorder_accessibility_notice)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Continue") { _, _ ->
                        settings.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }.show()
            }, onEditSlot = { edit(it) }, onRequestLocationPermission = { grant ->
                activity.locationPermissions.request(showDisclosure = false, onGranted = grant)
            }, onBack = back, embedded = true)
        }
    }
}

@Composable
internal fun RuleSummary(trigger: Trigger, count: Int, add: () -> Unit) {
    AppPanel(tinted = true) {
        Box {
            ContourWave(Modifier.align(Alignment.TopEnd).width(170.dp).height(55.dp))
            PanelRow(trigger.glyph, trigger.label + " rules", if (count == 1) "1 saved rule" else "$count saved rules")
        }
        PanelButton("New automation", add, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            .fillMaxWidth(), Icons.Default.Add)
    }
    if (count > 0) PanelTitle("Saved rules")
}

@Composable
internal fun RuleEmpty(trigger: Trigger, embedded: Boolean, add: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = embedded && maxHeight < 420.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (embedded) RuleSummary(trigger, 0, add)
            Spacer(Modifier.height(24.dp))
            if (!compact) FeatureArt(trigger.glyph)
            Text("No saved rules", color = panels.ink, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(trigger.help, color = panels.sub, modifier = Modifier.padding(vertical = 8.dp))
            if (!embedded) Spacer(Modifier.height(88.dp))
        }
    }
}

@Composable
internal fun SavedRuleCard(
    slot: Slot, title: String, detail: String,
    onToggleEnabled: (Boolean) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit
) {
    AppPanel {
        PanelRow(null, title, detail, onEdit) {
            Switch(slot.enabled, onToggleEnabled, Modifier.semantics { contentDescription = "Enable $title" })
        }
        if (slot.actions.isNotEmpty()) {
            Text(slot.actions.joinToString { it.displayLabel() }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                color = panels.sub, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = panels.edge)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onEdit, Modifier.weight(1f, fill = false)) {
                Icon(Icons.Default.Edit, null, Modifier.size(19.dp), tint = panels.soft)
                Spacer(Modifier.width(8.dp))
                Text("Edit rule", color = panels.soft)
            }
            IconButton(onDelete) { Icon(Icons.Default.DeleteOutline, "Delete $title", tint = panels.sub) }
        }
    }
}

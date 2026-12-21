package com.autonion.automationcompanion.features.cross_device_automation.presentation

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autonion.automationcompanion.automation.actions.ui.AppPickerActivity
import com.autonion.automationcompanion.automation.actions.builders.ActionBuilder
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.automation.actions.ui.ActionPicker
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.*
import com.autonion.automationcompanion.ui.components.*

private enum class BrowserTrigger(val label: String, val glyph: WorkspaceGlyph) {
    Meeting("Meeting site opens", WorkspaceGlyph.Meet),
    Social("Social site opens", WorkspaceGlyph.Network),
    Work("Work portal opens", WorkspaceGlyph.Work),
    Custom("URL contains", WorkspaceGlyph.Link)
}

private val AutomationRule.criterion get() = conditions.singleOrNull() as? RuleCondition.PayloadContains
private val AutomationRule.category get() = criterion?.let { c ->
    if (c.key == "url") BrowserTrigger.Custom else BrowserTrigger.entries.find { it.name.equals(c.value, true) }
}

private fun ConfiguredAction.summary(): String = when (this) {
    is ConfiguredAction.Audio -> "Set volume · media $mediaVolume, ring $ringVolume, alarm $alarmVolume"
    is ConfiguredAction.Dnd -> "Turn ${if (enabled) "on" else "off"} Do Not Disturb"
    is ConfiguredAction.Brightness -> "Set brightness to ${(level * 100 + 127) / 255}%"
    is ConfiguredAction.SendSms -> "Send a text message"
    is ConfiguredAction.AppAction -> "Open $packageName"
    is ConfiguredAction.NotificationAction -> "Show notification · $title"
    is ConfiguredAction.AutoRotate -> "Turn ${if (enabled) "on" else "off"} auto-rotate"
    is ConfiguredAction.ScreenTimeout -> "Screen timeout · ${durationMs / 1000} seconds"
    is ConfiguredAction.KeepScreenAwake -> "Keep screen awake"
    is ConfiguredAction.BatterySaver -> "Open Battery Saver settings"
}

@Composable
fun DesktopAutomationScreen() {
    val context = LocalContext.current
    val model = viewModel { DesktopAutomationViewModel(CrossDeviceAutomationManager.getInstance(context)) }
    val rules by model.rules.collectAsState()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val current = rules.find { it.id == editing }
    val editorOpen = editing == "new" || current != null
    val form = remember { movableContentOf<@Composable () -> Unit> { it() } }
    BackHandler(editorOpen) { editing = null }
    Workspace(Modifier.fillMaxSize().padding(top = 8.dp)) { size ->
        val list: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Desktop rules", Modifier.weight(1f), color = panels.ink,
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (rules.isNotEmpty()) Text("${rules.count { it.isEnabled }} of ${rules.size} active",
                        color = panels.sub, fontSize = 13.sp)
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (rules.isEmpty()) item {
                        AppPanel(tinted = true) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                WorkspaceIcon(WorkspaceGlyph.Rules, Modifier.size(42.dp))
                                Text("Your first rule", color = panels.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("Choose a website or category on your desktop and an action for your phone. Browser rules need the Autonion extension.",
                                    color = panels.sub)
                            }
                        }
                    }
                    items(rules, key = { it.id }) { rule ->
                        val category = rule.category
                        Column(Modifier.fillMaxWidth().workspaceSurface(rule == current)
                            .clickable { editing = rule.id }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                WorkspaceIcon(category?.glyph ?: WorkspaceGlyph.Rules, Modifier.size(28.dp))
                                Text(rule.name, Modifier.weight(1f).padding(horizontal = 10.dp),
                                    fontWeight = FontWeight.Bold, fontSize = 16.sp, color = panels.ink)
                                Switch(rule.isEnabled, { model.save(rule.copy(isEnabled = it)) },
                                    Modifier.semantics { contentDescription = "Enable ${rule.name}" })
                            }
                            HorizontalDivider(color = panels.edge)
                            SummaryLine("When", if (category == BrowserTrigger.Custom) "URL contains ${rule.criterion?.value}"
                                else category?.label ?: "Browser event")
                            SummaryLine("Then", rule.actions.joinToString("\n") { it.toConfiguredAction()?.summary() ?: it.type })
                        }
                    }
                }
                PanelButton("New rule", { editing = "new" }, Modifier.fillMaxWidth().padding(vertical = 10.dp), Icons.Default.Add)
            }
        }
        val editor: @Composable () -> Unit = {
            if (editorOpen) form {
                key(editing) {
                    RuleEditor(current, { editing = null }, { model.save(it); editing = null },
                        { current?.let { model.deleteRule(it.id) }; editing = null })
                }
            } else AppPanel(Modifier.fillMaxHeight()) {
                PanelRow(null, "Rule details", "Choose a rule to edit its trigger and actions.",
                    leading = { WorkspaceIcon(WorkspaceGlyph.Rules) })
            }
        }
        if (size.split) size.Panes(size.width * .46f, list, editor)
        else if (editorOpen) editor() else list()
    }
}

@Composable
private fun SummaryLine(label: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, Modifier.widthIn(min = 66.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = if (label == "When") panels.soft else panels.violet)
        Text(text, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, color = panels.ink)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditor(existing: AutomationRule?, close: () -> Unit, save: (AutomationRule) -> Unit, delete: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var trigger by rememberSaveable { mutableStateOf(existing?.category) }
    var url by rememberSaveable { mutableStateOf(existing?.criterion?.takeIf { it.key == "url" }?.value.orEmpty()) }
    var enabled by rememberSaveable(existing?.isEnabled) { mutableStateOf(existing?.isEnabled ?: true) }
    val initial = remember(existing?.actions) { existing?.actions.orEmpty().mapNotNull { it.toConfiguredAction() } }
    var actions by rememberSaveable { mutableStateOf<List<ConfiguredAction>>(ArrayList(initial)) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var chooseTrigger by rememberSaveable { mutableStateOf(false) }
    var chooseActions by rememberSaveable { mutableStateOf(false) }
    val supported = existing == null || (existing.category != null && initial.size == existing.actions.size &&
        existing.actions.all { it.targetDeviceId == null })
    var pendingAppActionIndex by rememberSaveable { mutableStateOf(-1) }

    val appPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val packageName = result.data?.getStringExtra("selected_package_name")
            if (packageName != null && pendingAppActionIndex >= 0 && pendingAppActionIndex < actions.size) {
                 val currentAction = actions[pendingAppActionIndex]
                 if (currentAction is ConfiguredAction.AppAction) {
                      val updatedAction = currentAction.copy(packageName = packageName)
                      val newActions = actions.toMutableList()
                      newActions[pendingAppActionIndex] = updatedAction
                      actions = newActions
                 }
            }
        }
        pendingAppActionIndex = -1
    }

    val valid = supported && name.isNotBlank() && trigger != null &&
        (trigger != BrowserTrigger.Custom || url.isNotBlank()) && actions.isNotEmpty() && actions.all(ActionBuilder::isValid)
    val submit: () -> Unit = {
        save(desktopRule(existing, name, requireNotNull(trigger).name, url, actions, enabled))
    }
    BoxWithConstraints(Modifier.fillMaxSize().workspaceSurface().padding(horizontal = 10.dp)) {
        val short = maxHeight < 340.dp
        Column(Modifier.fillMaxSize()) {
            PanelHeader(if (existing == null) "New rule" else "Edit rule", close) {
                if (existing != null) IconButton({ confirmDelete = true }) {
                    Icon(Icons.Default.DeleteOutline, "Delete rule", tint = panels.sub)
                }
                if (short) IconButton(submit, enabled = valid) {
                    Icon(Icons.Default.Done, "Save rule", tint = if (valid) panels.soft else panels.muted)
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Rule name") },
                    modifier = Modifier.fillMaxWidth())
                if (short) Spacer(Modifier.height(8.dp)) else PanelTitle("When · On the desktop")
                AppPanel {
                    PanelRow(null, trigger?.label ?: "Choose a trigger", onClick = { chooseTrigger = true },
                        leading = { WorkspaceIcon(trigger?.glyph ?: WorkspaceGlyph.Network) })
                }
                if (trigger == BrowserTrigger.Custom) OutlinedTextField(url, { url = it },
                    label = { Text("URL contains") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                PanelTitle("Then · On this phone")
                if (actions.isNotEmpty()) AppPanel {
                    actions.forEachIndexed { index, action ->
                        PanelRow(null, action.summary(), onClick = { chooseActions = true }, divider = index > 0,
                            leading = { WorkspaceIcon(if (action is ConfiguredAction.Dnd) WorkspaceGlyph.Moon else WorkspaceGlyph.Gear) })
                    }
                }
                OutlinedButton({ chooseActions = true }, Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Icon(Icons.Default.Add, null)
                    Text("Add action")
                }
                AppPanel {
                    PanelRow(null, "Rule enabled", "Run when the trigger matches",
                        leading = { WorkspaceIcon(WorkspaceGlyph.Power) },
                        trailing = { Switch(enabled, { enabled = it }, Modifier.semantics { contentDescription = "Rule enabled" }) })
                }
                if (!supported) Text("This rule contains settings this editor cannot change.", color = MaterialTheme.colorScheme.error)
                if (actions.any { !ActionBuilder.isValid(it) }) Text("Finish configuring each action to save.", color = panels.sub)
            }
            if (!short) PanelButton("Save rule", submit, Modifier.fillMaxWidth().padding(vertical = 10.dp),
                Icons.Default.Done, enabled = valid)
        }
    }
    if (chooseTrigger) WorkspaceSheet({ chooseTrigger = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            PanelTitle("Choose a trigger")
            BrowserTrigger.entries.forEach { option ->
                PanelRow(null, option.label, selected = trigger == option, leading = { WorkspaceIcon(option.glyph) },
                    onClick = { trigger = option; chooseTrigger = false })
            }
        }
    }
    if (chooseActions) WorkspaceSheet({ chooseActions = false }) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                ActionPicker(actions, { actions = ArrayList(it) }, { index ->
                    pendingAppActionIndex = index
                    appPickerLauncher.launch(Intent(context, AppPickerActivity::class.java))
                }, context = context)
            }
            PanelButton("Done", { chooseActions = false }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete this rule?") },
        text = { Text(existing?.name.orEmpty()) },
        confirmButton = { TextButton(delete) { Text("Delete") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } })
}

package com.autonion.automationcompanion.features.flow_automation.ui.editor.panels

import androidx.compose.ui.graphics.asImageBitmap
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Done
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.autonion.automationcompanion.features.flow_automation.recorder.MissingTargetConditionForm
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import com.autonion.automationcompanion.R
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.engine.executors.imageWaitFor
import com.autonion.automationcompanion.features.gesture_recording_playback.models.SwipeDirection
import com.autonion.automationcompanion.features.gesture_recording_playback.models.swipeDirection
import com.autonion.automationcompanion.features.flow_automation.engine.executors.withAssistedImageWaitMs
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.FlowEditorColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.NodeColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.flowEditorColors

/**
 * Bottom sheet panel for configuring a selected node's properties.
 * Fully adapts to Light & Dark themes with high-contrast text and inputs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NodeConfigPanel(
    node: FlowNode,
    onUpdateNode: (FlowNode) -> Unit,
    onDeleteNode: () -> Unit,
    onLaunchOverlay: (FlowNode) -> Unit,
    onDone: () -> Unit,
    onRecordAgain: (() -> Unit)? = null,
    onAddRecovery: ((RecoveryAction, Int?) -> Unit)? = null,
    graph: FlowGraph? = null,
    onSelectEdge: ((String) -> Unit)? = null,
    embedded: Boolean = false,
    modifier: Modifier = Modifier
) {
    val editorColors = flowEditorColors()
    val isDark = isSystemInDarkTheme()
    val focusManager = LocalFocusManager.current
    val tool = node.nodeType.tool
    Column(modifier.fillMaxWidth().then(if (embedded) Modifier.fillMaxHeight() else Modifier)
        .workspaceSurface(opaque = true).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WorkspaceIcon(tool.glyph, Modifier.size(28.dp))
            Text(tool.title, Modifier.padding(start = 10.dp).weight(1f), color = panels.ink,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (graph != null) IconButton(onDone) { Icon(Icons.Default.Close, "Close settings", tint = panels.sub) }
        }
        Column(Modifier.weight(1f, fill = embedded).verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)) {
            val warning = node.configurationWarning()
            if (warning != null) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isDark) Color(0xFF3E2723) else Color(0xFFFFF3E0),
                    border = BorderStroke(1.dp, Color(0xFFFF9800)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WorkspaceIcon(WorkspaceGlyph.Gear)
                        Column {
                            Text(
                                "Setup Required",
                                color = if (isDark) Color(0xFFFF9800) else Color(0xFFE65100),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            Text(
                                warning,
                                color = if (isDark) Color.White.copy(alpha = 0.85f) else Color(0xFF5D4037),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            if (node.isRecordedTap() && !(node is VisualTriggerNode && node.visionPresetJson.isNotEmpty())) {
                val target = when (node) {
                    is ScreenMLNode -> node.recordedSelector?.let { selector ->
                        "Selected element · " + selector.title + "\n" + selector.packageName
                    }
                    is VisualTriggerNode -> node.recordedImage?.let {
                        "Exact image match in ${it.packageName}\nSearch region (${node.searchRegionX}, ${node.searchRegionY}), ${node.searchRegionWidth} × ${node.searchRegionHeight}"
                    }
                    else -> null
                }
                Text(target.orEmpty(), color = editorColors.panelText)
                (node as? ScreenMLNode)?.reopenSearch?.let {
                    Text(it.previousQuery?.let { query -> "Reopen the recorded search field for “$query” if needed." }
                        ?: "Use the recorded field if it is open. Otherwise tap the app’s Search button.",
                        color = editorColors.panelText)
                }
                val message = (node as? ScreenMLNode)?.recordedMessage
                (node as? ScreenMLNode)?.recordedSearchQuery?.let { query ->
                    OutlinedTextField(value = query, onValueChange = { onUpdateNode(node.copy(recordedSearchQuery = it)) },
                        label = { Text("Search query") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                if (message != null) Text(
                    (if (message.send) "Send" else "Enter") + " “${message.text}” in the chat “${message.title.label}”.",
                    color = editorColors.panelText)
                if (node is VisualTriggerNode) {
                    val bitmap = remember(node.templateImagePath) { android.graphics.BitmapFactory.decodeFile(node.templateImagePath) }
                    bitmap?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "Saved crop",
                        Modifier.fillMaxWidth().heightIn(max = 150.dp).padding(vertical = 10.dp)) }
                }
            } else when (node) {
                is StartNode -> StartNodeConfig(node, onUpdateNode)
                is GestureNode -> GestureNodeConfig(node, onUpdateNode, onLaunchOverlay)
                is VisualTriggerNode -> VisualTriggerNodeConfig(node, graph, onUpdateNode, onLaunchOverlay)
                is ScreenMLNode -> if (node.recordedTextSource != null) {
                    Text("Read ${if (node.firstLineOnly) "the first line" else "current text"} from ${node.recordedTextSource.packageName}")
                    Text(node.recordedTextSource.resourceId ?: "Selected position in the screen layout")
                    Text("Flow value · ${node.outputContextKey}")
                } else ScreenMLNodeConfig(node, onUpdateNode, onLaunchOverlay)
                is DelayNode -> DelayNodeConfig(node, onUpdateNode)
                is LaunchAppNode -> LaunchAppNodeConfig(node, onUpdateNode)
                is RepeatNode -> RepeatNodeConfig(node, onUpdateNode)
                is ClipboardNode -> ClipboardNodeConfig(node, onUpdateNode)
                is InputNode -> InputNodeConfig(node, onUpdateNode)
            }
            val recovery = graph?.recoveryOptions(node)
            var configure by rememberSaveable(node.id) { mutableStateOf(false) }
            if (configure && onAddRecovery != null) {
                MissingBranchDialog(node, recovery, onAddRecovery, onDismiss = { configure = false })
            }
            if (graph != null && onSelectEdge != null) {
                val missing = graph.failureEdge(node.id)
                val found = graph.outgoingEdges(node.id).singleOrNull { !it.isFailurePath && (it.condition == null || it.condition is EdgeCondition.Always || it.condition is EdgeCondition.IfImageFound) }
                if (found != null || missing != null) AppPanel(Modifier.padding(vertical = 8.dp)) {
                    for (branch in listOfNotNull(found, missing)) {
                        val dest = graph.nodeById(branch.toNodeId) ?: continue
                        val title = when {
                            branch == missing -> if (node is ClipboardNode) "If empty" else "If missing"
                            node is VisualTriggerNode || node is ScreenMLNode -> "When found"
                            else -> "Next step"
                        }
                        val editable = branch == missing && recovery != null && onAddRecovery != null
                        val summary = if (branch != missing || recovery == null) dest.label else {
                            recovery.action.title + when (recovery.retries) {
                                0 -> " once"
                                null -> " · Until found or stopped"
                                else -> " · Retry ×${recovery.retries}"
                            }
                        }
                        PanelRow(null, title, summary,
                            { if (editable) configure = true else onSelectEdge(branch.id) }, divider = branch == missing && found != null,
                            leading = { WorkspaceIcon(if (branch == missing) WorkspaceGlyph.Repeat else WorkspaceGlyph.Flows) })
                    }
                }
            }

            if (onRecordAgain != null && (node.isRecordedTap() ||
                    node is InputNode && node.recordedField != null ||
                    node is ScreenMLNode && node.recordedTextSource != null)) {
                TextButton(onClick = onRecordAgain) { Text(stringResource(R.string.flow_branch_reselect)) }
            }
            node.targetWatch?.let { rule ->
                Text(rule.description, color = editorColors.panelText)
                if (rule.continuous) {
                    var count by remember(node.id) { mutableStateOf(rule.limit.toString()) }
                    OutlinedTextField(value = count, onValueChange = { value ->
                        count = value
                        value.toIntOrNull()?.takeIf { it >= 0 }?.let {
                            val updated = rule.copy(limit = it)
                            when (node) {
                                is ScreenMLNode -> onUpdateNode(node.copy(watch = updated))
                                is VisualTriggerNode -> onUpdateNode(node.copy(watch = updated))
                                else -> Unit
                            }
                        }
                    }, isError = (count.toIntOrNull() ?: -1) < 0, singleLine = true,
                        label = { Text("Tap limit · 0 until stopped") })
                }
            }
            if (onAddRecovery != null && recovery == null && node.targetWatch == null &&
                node.conditionTarget != null && node.missingTargetCondition == null) {
                TextButton(onClick = { configure = true }) { Text(stringResource(R.string.flow_branch_add_missing)) }
            }
            node.missingTargetCondition?.let { condition ->
                Text(condition.description, color = editorColors.panelText)
                var editing by remember(node.id) { mutableStateOf(false) }
                TextButton(onClick = { editing = true }) { Text("Edit saved condition") }
                if (editing) {
                    var form by remember { mutableStateOf<MissingTargetConditionForm?>(null) }
                    fun applyCondition(value: MissingTargetCondition?) {
                        onUpdateNode(node.withMissingTargetCondition(value))
                        editing = false
                    }
                    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
                    AlertDialog(onDismissRequest = { editing = false }, title = { Text(stringResource(R.string.flow_branch_target_missing)) },
                        text = {
                            Column {
                                AndroidView(factory = { MissingTargetConditionForm(it, condition, textColor).also { view -> form = view } })
                                TextButton(onClick = { applyCondition(null) }) { Text("Remove condition") }
                            }
                        },
                        confirmButton = { TextButton(onClick = { form?.let { applyCondition(it.condition) } }) { Text(stringResource(R.string.save)) } },
                        dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } })
                }
            }
            Spacer(Modifier.height(16.dp))

            // Label field (common to all nodes)

            OutlinedTextField(
                value = node.label,
                onValueChange = { newLabel ->
                    onUpdateNode(updateNodeLabel(node, newLabel))
                },
                label = { Text("Node Label") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )

            Spacer(Modifier.height(16.dp))

            // Delete button
            if (node !is StartNode) {
                Button(
                    onClick = onDeleteNode,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDark) Color(0xFF5A1A1A) else Color(0xFFFFEBEE)
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete node", color = if (isDark) Color(0xFFFFB5AE) else Color(0xFFB3261E), fontWeight = FontWeight.SemiBold)
                }
            }
        }
        PanelButton("Done", onDone, Modifier.fillMaxWidth(), Icons.Default.Done)
    }
}

private enum class RetryMode(@StringRes val label: Int) {
    ONCE_ONLY(R.string.flow_branch_wait_once),
    RETRY_ONCE(R.string.flow_branch_retry_once),
    LIMITED(R.string.flow_branch_retry_limited),
    UNLIMITED(R.string.flow_branch_retry_unlimited)
}

@Composable
private fun MissingBranchDialog(
    node: FlowNode,
    original: RecoveryOptions?,
    onAdd: (RecoveryAction, Int?) -> Unit,
    onDismiss: () -> Unit
) {
    var action by rememberSaveable(node.id) { mutableStateOf(original?.action ?: RecoveryAction.Wait) }
    var mode by rememberSaveable(node.id) { mutableStateOf(when {
        original == null || original.retries == 1 -> RetryMode.RETRY_ONCE
        original.retries == null -> RetryMode.UNLIMITED
        original.retries == 0 -> RetryMode.ONCE_ONLY
        else -> RetryMode.LIMITED
    }) }
    var limit by rememberSaveable(node.id) { mutableStateOf(original?.retries?.takeIf { it > 0 }?.toString().orEmpty()) }
    val count = when (mode) {
        RetryMode.ONCE_ONLY -> 0
        RetryMode.RETRY_ONCE -> 1
        RetryMode.LIMITED -> limit.toIntOrNull()?.takeIf { it > 0 }
        RetryMode.UNLIMITED -> null
    }
    WorkspaceSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 12.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                PanelHeader(when (node) {
                    is VisualTriggerNode -> "If the image is missing"
                    is ClipboardNode -> stringResource(R.string.flow_branch_clipboard_empty)
                    else -> stringResource(R.string.flow_branch_target_missing)
                }, onDismiss)
                PanelTitle("Recovery action")
                val options = if (node is ClipboardNode) listOf(RecoveryAction.Wait) else RecoveryAction.entries
                PanelTabs(options.map { it.title }, options.indexOf(action)) { action = options[it] }
                PanelTitle("Retry")
                RetryMode.entries.forEach { option ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(mode == option, role = Role.RadioButton) { mode = option },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == option, onClick = null)
                        Text(stringResource(option.label), Modifier.padding(start = 12.dp))
                    }
                }
                if (mode == RetryMode.LIMITED) {
                    OutlinedTextField(value = limit, onValueChange = { limit = it },
                        label = { Text(stringResource(R.string.flow_edge_retries)) }, isError = count == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                if (mode == RetryMode.UNLIMITED) Text(stringResource(R.string.flow_branch_retry_warning), color = panels.sub)
                original?.loop?.takeIf { it.delayBetweenMs > 0 && count != 0 }?.let {
                    Text("Retry interval · ${it.delayBetweenMs} ms", color = panels.sub)
                }
            }
            PanelButton("Apply", { onDismiss(); onAdd(action, count) },
                Modifier.fillMaxWidth().padding(top = 12.dp), enabled = mode != RetryMode.LIMITED || count != null)
        }
    }
}

// ─── App Picker Composable ───────────────────────────────────────────────────

/**
 * Data class for an installed app's info used in the picker.
 */
internal data class AppItem(
    val appName: String,
    val packageName: String
)

internal fun installedLaunchApps(context: android.content.Context, assisted: Boolean = false): List<AppItem> {
    val pm = context.packageManager
    val mainIntent = android.content.Intent(android.content.Intent.ACTION_MAIN, null).apply {
        addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    }
    return pm.queryIntentActivities(mainIntent, 0)
        .mapNotNull { resolveInfo ->
            val pkgName = resolveInfo.activityInfo.packageName
            val appName = resolveInfo.loadLabel(pm).toString()
            // Exclude self
            if (pkgName == context.packageName ||
                assisted && runCatching { RecorderWindow.requireEligible(pkgName, context) }.isFailure) null
            else AppItem(appName, pkgName)
        }
        .distinctBy { it.packageName }
        .sortedBy { it.appName.lowercase() }
}

/**
 * Searchable app picker dropdown using ExposedDropdownMenuBox.
 * Queries PackageManager for installed launchable apps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerDropdown(
    selectedPackage: String,
    onAppSelected: (String?) -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier,
    assisted: Boolean = false
) {
    val editorColors = flowEditorColors()
    val isDark = isSystemInDarkTheme()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val context = LocalContext.current
    val installedApps = remember(context, assisted) { installedLaunchApps(context, assisted) }

    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember(selectedPackage) {
        mutableStateOf(
            if (selectedPackage.isNotBlank()) {
                installedApps.find { it.packageName == selectedPackage }
                    ?.let { "${it.appName} (${it.packageName})" }
                    ?: selectedPackage
            } else ""
        )
    }

    val filteredApps = remember(searchQuery, installedApps) {
        if (searchQuery.isBlank()) installedApps
        else installedApps.filter {
            it.appName.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }

    val themeColorScheme = if (isDark) {
        darkColorScheme(
            surface = Color(0xFF1E2024),
            onSurface = Color.White,
            surfaceVariant = Color(0xFF2A2D33),
            onSurfaceVariant = Color.White.copy(alpha = 0.7f)
        )
    } else {
        lightColorScheme(
            surface = Color.White,
            onSurface = Color(0xFF1A1C1E),
            surfaceVariant = Color(0xFFF0F1F5),
            onSurfaceVariant = Color(0xFF1A1C1E).copy(alpha = 0.7f)
        )
    }

    MaterialTheme(colorScheme = themeColorScheme) {
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = modifier
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    expanded = true
                    if (it.isBlank()) onAppSelected(null)
                },
                label = { Text("Target App") },
                placeholder = { Text("Search apps…") },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                colors = flowTextFieldColors(editorColors),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { 
                    expanded = false
                    // Also clear focus to close the keyboard
                    focusManager.clearFocus()
                }),
                singleLine = true
            )

            ExposedDropdownMenu(
                expanded = expanded && filteredApps.isNotEmpty(),
                onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 220.dp)
            ) {
                // Clear option
                if (selectedPackage.isNotBlank()) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "✕  Clear selection",
                                color = Color(0xFFEF5350),
                                fontSize = 13.sp
                            )
                        },
                        onClick = {
                            searchQuery = ""
                            onAppSelected(null)
                            expanded = false
                        }
                    )
                    HorizontalDivider(color = editorColors.panelText.copy(alpha = 0.1f))
                }

                filteredApps.take(30).forEach { app ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    app.appName,
                                    color = editorColors.panelText,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp
                                )
                                Text(
                                    app.packageName,
                                    color = editorColors.panelDimText,
                                    fontSize = 11.sp
                                )
                            }
                        },
                        onClick = {
                            searchQuery = "${app.appName} (${app.packageName})"
                            onAppSelected(app.packageName)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

// ─── Node-specific configs ───────────────────────────────────────────────────

@Composable
private fun StartNodeConfig(node: StartNode, onUpdate: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    AppPickerDropdown(
        selectedPackage = node.appPackageName ?: "",
        onAppSelected = { pkg ->
            onUpdate(node.copy(appPackageName = pkg, confirmOpenScreen = false))
        },
        accentColor = NodeColors.StartGreen
    )

    Spacer(Modifier.height(4.dp))
    Text(
        if (node.confirmOpenScreen) "Open the screen yourself, then confirm Ready on replay."
        else "Optional — leave empty to start flow without launching an app",
        color = editorColors.panelDimText,
        fontSize = 11.sp
    )
}

@Composable
private fun LaunchAppNodeConfig(node: LaunchAppNode, onUpdate: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    AppPickerDropdown(
        selectedPackage = node.appPackageName,
        onAppSelected = { pkg ->
            onUpdate(node.copy(appPackageName = pkg ?: ""))
        },
        accentColor = NodeColors.LaunchAppTeal,
        assisted = node.awaitRecordedWindow
    )

    Spacer(Modifier.height(12.dp))

    if (node.awaitRecordedWindow) {
        Text(stringResource(R.string.flow_launch_wait),
            color = editorColors.panelDimText, fontSize = 13.sp)
        return
    }
    var delay by remember(node.id) { mutableStateOf(node.launchDelayMs.toString()) }
    OutlinedTextField(
        value = delay,
        onValueChange = {
            delay = it
            val ms = it.toLongOrNull() ?: return@OutlinedTextField
            onUpdate(node.copy(launchDelayMs = ms))
        },
        label = { Text("Launch Delay (ms)") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        colors = flowTextFieldColors(editorColors)
    )
    Text(
        "Time to wait for the app to fully open",
        color = editorColors.panelDimText,
        fontSize = 11.sp
    )
}

@Composable
private fun ClipboardNodeConfig(node: ClipboardNode, onUpdate: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    // Operation Type
    Text("Operation", color = editorColors.panelDimText, fontSize = 12.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ClipboardOperation.entries.forEach { op ->
            FilterChip(
                selected = node.operation == op,
                onClick = {
                    val updatedNode = if (op == ClipboardOperation.WRITE) {
                        val source = when (val currentSource = node.inputSource) {
                            is InputSource.Static -> currentSource
                            is InputSource.FromContext -> currentSource
                            is InputSource.Clipboard -> InputSource.Static("")
                        }
                        node.copy(operation = op, inputSource = source)
                    } else {
                        node.copy(operation = op, inputSource = InputSource.Clipboard)
                    }
                    onUpdate(updatedNode)
                },
                label = { Text(op.name, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NodeColors.ClipboardBrown.copy(alpha = 0.3f),
                    selectedLabelColor = NodeColors.ClipboardBrown
                )
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    if (node.operation == ClipboardOperation.READ) {
        OutlinedTextField(
            value = node.contextKey,
            onValueChange = { onUpdate(node.copy(contextKey = it)) },
            label = { Text("Context Key") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            colors = flowTextFieldColors(editorColors)
        )
        Text(
            "Key to store clipboard content in context",
            color = editorColors.panelDimText,
            fontSize = 11.sp
        )
    } else {
        Text("Write Source", color = editorColors.panelDimText, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val isStatic = node.inputSource is InputSource.Static
            val isFromContext = node.inputSource is InputSource.FromContext
            FilterChip(
                selected = isStatic,
                onClick = { onUpdate(node.copy(inputSource = InputSource.Static(""))) },
                label = { Text("Static Text", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NodeColors.ClipboardBrown.copy(alpha = 0.3f),
                    selectedLabelColor = NodeColors.ClipboardBrown
                )
            )
            FilterChip(
                selected = isFromContext,
                onClick = {
                    val key = node.contextKey.ifBlank { "clipboard_text" }
                    onUpdate(node.copy(inputSource = InputSource.FromContext(key), contextKey = key))
                },
                label = { Text("From Context", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NodeColors.ClipboardBrown.copy(alpha = 0.3f),
                    selectedLabelColor = NodeColors.ClipboardBrown
                )
            )
        }

        Spacer(Modifier.height(12.dp))

        when (val source = node.inputSource) {
            is InputSource.Static -> {
                OutlinedTextField(
                    value = source.text,
                    onValueChange = { onUpdate(node.copy(inputSource = InputSource.Static(it))) },
                    label = { Text("Text to Copy") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    colors = flowTextFieldColors(editorColors)
                )
            }
            is InputSource.FromContext -> {
                val key = source.key.ifBlank { node.contextKey }
                OutlinedTextField(
                    value = key,
                    onValueChange = {
                        onUpdate(node.copy(inputSource = InputSource.FromContext(it), contextKey = it))
                    },
                    label = { Text("Context Key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    colors = flowTextFieldColors(editorColors)
                )
            }
            is InputSource.Clipboard -> {
                val key = node.contextKey.ifBlank { "clipboard_text" }
                OutlinedTextField(
                    value = key,
                    onValueChange = {
                        onUpdate(node.copy(inputSource = InputSource.FromContext(it), contextKey = it))
                    },
                    label = { Text("Context Key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    colors = flowTextFieldColors(editorColors)
                )
            }
        }
    }
}

@Composable
private fun InputNodeConfig(node: InputNode, onUpdate: (FlowNode) -> Unit) {
    if (node.appendOnNewLine) Text("Append on a new line below the existing text. An empty field stops the run.")
    if (node.submitAfterInput && node.inputSource is InputSource.Static) node.replaceSearchQuery?.let {
        Text("This search can replace the previous query “$it”.")
    }
    node.recordedField?.let {
        Text(if (it.requiresFocus) "Field focused by the image tap in " + it.packageName else "Selected field · " + it.title + " in " + it.packageName)
    }
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    // Source Type
    Text("Input Source", color = editorColors.panelDimText, fontSize = 12.sp)
    val isStatic = node.inputSource is InputSource.Static
    val isFromContext = node.inputSource is InputSource.FromContext
    val isClipboard = node.inputSource is InputSource.Clipboard
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = isStatic,
            onClick = { onUpdate(node.copy(inputSource = InputSource.Static(""))) },
            label = { Text("Static Text", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = NodeColors.InputPink.copy(alpha = 0.3f),
                selectedLabelColor = NodeColors.InputPink
            )
        )
        FilterChip(
            selected = isFromContext,
            onClick = { onUpdate(node.copy(inputSource = InputSource.FromContext(""))) },
            label = { Text("From Context", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = NodeColors.InputPink.copy(alpha = 0.3f),
                selectedLabelColor = NodeColors.InputPink
            )
        )
    }

    Spacer(Modifier.height(8.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = isClipboard,
            onClick = { onUpdate(node.copy(inputSource = InputSource.Clipboard)) },
            label = { Text("Paste Clipboard", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = NodeColors.InputPink.copy(alpha = 0.3f),
                selectedLabelColor = NodeColors.InputPink
            )
        )
    }

    Spacer(Modifier.height(12.dp))

    when (val source = node.inputSource) {
        is InputSource.Static -> {
            OutlinedTextField(
                value = source.text,
                onValueChange = {
                    onUpdate(node.copy(inputSource = InputSource.Static(it)))
                },
                label = { Text("Text to Input") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )
        }
        is InputSource.FromContext -> {
            OutlinedTextField(
                value = source.key,
                onValueChange = {
                    onUpdate(node.copy(inputSource = InputSource.FromContext(it)))
                },
                label = { Text("Context Key") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )
        }
        is InputSource.Clipboard -> {
            Text(
                "Pastes clipboard into the focused field",
                color = editorColors.panelDimText,
                fontSize = 11.sp
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(
            checked = node.submitAfterInput,
            onCheckedChange = { onUpdate(node.copy(submitAfterInput = it)) },
            colors = CheckboxDefaults.colors(checkedColor = NodeColors.InputPink)
        )
        Text("Submit after input (Press Enter/Done)", color = editorColors.panelText, fontSize = 14.sp)
    }
}

@Composable
private fun GestureNodeConfig(node: GestureNode, onUpdate: (FlowNode) -> Unit, onLaunchOverlay: (FlowNode) -> Unit) {
    node.recordedBackPackage?.let {
        Text("Press Back once while $it is open, then stop.")
        return
    }
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    if (node.recordedActionsJson.isNotEmpty()) {
        val swipe = remember(node.recordedActionsJson) { node.singleRecordedSwipe() }
        if (swipe != null) {
            Text(swipe.swipeDirection()?.hint ?: "Swipe points overlap", color = editorColors.panelText,
                fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { onUpdate(node.reversedSwipe()) }) { Text("Reverse swipe") }
        } else Text("Recorded actions available.", color = editorColors.accentTealText, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
    }

    Button(
        onClick = { onLaunchOverlay(node) },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = NodeColors.GestureBlue),
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(if (node.recordedActionsJson.isEmpty()) "Record Gesture" else "Re-record Gesture", color = Color.White, fontWeight = FontWeight.SemiBold)
    }

    node.recordedSwipe?.let { swipe ->
        if (swipe.untilEnd) {
            Text("Scroll down until the app reports the end of the page in ${swipe.packageName}.")
            return
        }
        Text("Finger direction", color = editorColors.panelText)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (direction in listOf("up", "down", "left", "right")) {
                FilterChip(selected = direction == swipe.direction, label = { Text(direction.replaceFirstChar { it.uppercase() }) },
                    onClick = { onUpdate(node.copy(label = "Swipe $direction", recordedSwipe = swipe.copy(direction = direction))) })
            }
        }
        SwipeDirection.entries.find { it.name.equals(swipe.direction, ignoreCase = true) }?.let {
            Text(it.hint, color = editorColors.panelText, fontWeight = FontWeight.SemiBold)
        }
        Text("Relative to the window of ${swipe.packageName}", color = editorColors.panelDimText)
        return
    }

    // ── Collapsible Advanced Settings ──
    var showAdvanced by remember { mutableStateOf(false) }

    Spacer(Modifier.height(12.dp))
    TextButton(
        onClick = { showAdvanced = !showAdvanced },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (showAdvanced) "▾ Advanced Settings" else "▸ Advanced Settings",
            color = editorColors.panelDimText,
            fontSize = 12.sp
        )
    }

    AnimatedVisibility(
        visible = showAdvanced,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        Column {
            Text(
                "Fallback config — used only if no recorded gesture is available",
                color = editorColors.panelDimText,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))

            // Gesture type selector
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GestureType.entries.forEach { type ->
                    FilterChip(
                        selected = node.gestureType == type,
                        onClick = { onUpdate(node.copy(gestureType = type)) },
                        label = { Text(type.name, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = NodeColors.GestureBlue.copy(alpha = 0.3f),
                            selectedLabelColor = NodeColors.GestureBlue
                        )
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Coordinate source
            when (val source = node.coordinateSource) {
                is CoordinateSource.Static -> {
                    var x by remember(node.id) { mutableStateOf(source.x.toString()) }
                    var y by remember(node.id) { mutableStateOf(source.y.toString()) }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = x,
                            onValueChange = {
                                x = it
                                val xf = it.toFloatOrNull() ?: return@OutlinedTextField
                                onUpdate(node.copy(coordinateSource = CoordinateSource.Static(xf, source.y)))
                            },
                            label = { Text("X") },
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            colors = flowTextFieldColors(editorColors)
                        )
                        OutlinedTextField(
                            value = y,
                            onValueChange = {
                                y = it
                                val yf = it.toFloatOrNull() ?: return@OutlinedTextField
                                onUpdate(node.copy(coordinateSource = CoordinateSource.Static(source.x, yf)))
                            },
                            label = { Text("Y") },
                            modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            colors = flowTextFieldColors(editorColors)
                        )
                    }
                }
                is CoordinateSource.FromContext -> {
                    var key by remember(node.id) { mutableStateOf(source.key) }
                    OutlinedTextField(
                        value = key,
                        onValueChange = {
                            key = it
                            onUpdate(node.copy(coordinateSource = CoordinateSource.FromContext(it)))
                        },
                        label = { Text("Context Key") },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        colors = flowTextFieldColors(editorColors)
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            var duration by remember(node.id) { mutableStateOf(node.durationMs.toString()) }
            OutlinedTextField(
                value = duration,
                onValueChange = {
                    duration = it
                    val ms = it.toLongOrNull() ?: return@OutlinedTextField
                    onUpdate(node.copy(durationMs = ms))
                },
                label = { Text("Duration (ms)") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )
        }
    }
}

@Composable
private fun VisualTriggerNodeConfig(node: VisualTriggerNode, graph: FlowGraph?, onUpdate: (FlowNode) -> Unit, onLaunchOverlay: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    if (node.visionPresetJson.isNotEmpty()) {
        Text("✓ Vision configuration available.", color = editorColors.accentTealText, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
    }

    PanelButton(if (node.visionPresetJson.isEmpty()) "Identify target regions" else "Replace target regions",
        { onLaunchOverlay(node) }, Modifier.fillMaxWidth())

    Spacer(Modifier.height(16.dp))

    var outputKey by remember(node.id) { mutableStateOf(node.outputContextKey) }
    if (node.visionPresetJson.isNotBlank()) {
        Text(stringResource(R.string.flow_image_preset_help),
            color = editorColors.panelDimText, fontSize = 13.sp)
        if (node.assistedPackage != null) {
            val waitMs = remember(node, graph) { node.imageWaitFor(graph) }
            var waitSeconds by remember(node.id, waitMs) { mutableStateOf(waitMs / 1000f) }
            Text(stringResource(R.string.flow_image_wait, waitSeconds.roundToInt()), color = editorColors.panelText)
            if (waitMs != node.imageWaitMs && !node.customImageWait) {
                Text("Shorter wait between swipes. Adjust for slower pages.", color = editorColors.panelDimText, fontSize = 13.sp)
            }
            Slider(
                value = waitSeconds,
                onValueChange = { waitSeconds = it },
                onValueChangeFinished = { onUpdate(node.withAssistedImageWaitMs(waitSeconds.roundToInt() * 1000L)) },
                valueRange = 1f..30f,
                steps = 28
            )
        }
    } else {
        Text("Match threshold · ${(node.threshold * 100).roundToInt()}%", color = editorColors.panelText, fontSize = 13.sp)
        Slider(
            value = node.threshold,
            onValueChange = { onUpdate(node.copy(threshold = it)) },
            valueRange = 0.5f..1.0f,
            colors = SliderDefaults.colors(
                thumbColor = panels.violet,
                activeTrackColor = panels.violet
            )
        )
    }

    Spacer(Modifier.height(8.dp))

    OutlinedTextField(
        value = outputKey,
        onValueChange = {
            outputKey = it
            onUpdate(node.copy(outputContextKey = it))
        },
        label = { Text("Output Context Key") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        colors = flowTextFieldColors(editorColors)
    )

    // ── Collapsible Advanced Settings ──
    if (node.visionPresetJson.isNotEmpty()) {
        var showAdvanced by remember { mutableStateOf(false) }

        Spacer(Modifier.height(12.dp))
        TextButton(
            onClick = { showAdvanced = !showAdvanced },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (showAdvanced) "▾ Advanced Settings" else "▸ Advanced Settings",
                color = editorColors.panelDimText,
                fontSize = 12.sp
            )
        }

        AnimatedVisibility(
            visible = showAdvanced,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Column {
                val preset = remember(node.visionPresetJson) {
                    try {
                        kotlinx.serialization.json.Json.decodeFromString<com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset>(node.visionPresetJson)
                    } catch (e: Exception) { null }
                }

                if (preset != null) {
                    Text("Execution Mode", color = editorColors.panelDimText, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        com.autonion.automationcompanion.features.visual_trigger.models.ExecutionMode.entries.forEach { mode ->
                            FilterChip(
                                selected = preset.executionMode == mode,
                                onClick = {
                                    val updatedPreset = preset.copy(executionMode = mode)
                                    val newJson = kotlinx.serialization.json.Json.encodeToString(updatedPreset)
                                    onUpdate(node.copy(visionPresetJson = newJson))
                                },
                                label = { Text(mode.name.replace("_", " "), fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = NodeColors.VisualTriggerPurple.copy(alpha = 0.3f),
                                    selectedLabelColor = NodeColors.VisualTriggerPurple
                                )
                            )
                        }
                    }

                    val hasTapRegion = preset.regions.any {
                        it.action is com.autonion.automationcompanion.features.visual_trigger.models.VisionAction.Click
                    }

                    if (
                        preset.executionMode == com.autonion.automationcompanion.features.visual_trigger.models.ExecutionMode.DETECT_ONLY &&
                        hasTapRegion
                    ) {
                        Spacer(Modifier.height(12.dp))
                        Text("Tap Dispatch", color = editorColors.panelDimText, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            com.autonion.automationcompanion.features.visual_trigger.models.TapDispatchMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = preset.tapDispatchMode == mode,
                                    onClick = {
                                        val updatedPreset = preset.copy(tapDispatchMode = mode)
                                        val newJson = kotlinx.serialization.json.Json.encodeToString(updatedPreset)
                                        onUpdate(node.copy(visionPresetJson = newJson))
                                    },
                                    label = {
                                        Text(
                                            when (mode) {
                                                com.autonion.automationcompanion.features.visual_trigger.models.TapDispatchMode.SEQUENTIAL -> "Sequential Tap"
                                                com.autonion.automationcompanion.features.visual_trigger.models.TapDispatchMode.CONCURRENT -> "Concurrent Tap"
                                            },
                                            fontSize = 11.sp
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = NodeColors.VisualTriggerPurple.copy(alpha = 0.3f),
                                        selectedLabelColor = NodeColors.VisualTriggerPurple
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenMLNodeConfig(node: ScreenMLNode, onUpdate: (FlowNode) -> Unit, onLaunchOverlay: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val isDark = isSystemInDarkTheme()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    // ── Mode selector ──
    var selectedMode by remember(node.id) { mutableStateOf(node.mode) }

    Text("Detection Mode", color = editorColors.panelDimText, fontSize = 12.sp)
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(
            ScreenMLMode.OBJECT_DETECTION,
            ScreenMLMode.UI_ATTRIBUTE,
            ScreenMLMode.OCR
        ).forEach { mode ->
            FilterChip(
                selected = selectedMode == mode,
                onClick = {
                    selectedMode = mode
                    onUpdate(node.copy(mode = mode))
                },
                label = {
                    Text(
                        when (mode) {
                            ScreenMLMode.OBJECT_DETECTION -> "🔲 Elements"
                            ScreenMLMode.UI_ATTRIBUTE -> "🧩 UI Attribute"
                            ScreenMLMode.OCR -> "📝 OCR"
                        },
                        fontSize = 11.5.sp
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = NodeColors.ScreenMLAmber,
                    selectedLabelColor = Color.Black,
                    containerColor = if (isDark) Color(0xFF2A2D33) else Color(0xFFE0E2E8),
                    labelColor = editorColors.panelText
                )
            )
        }
    }

    if (selectedMode == ScreenMLMode.UI_ATTRIBUTE) {
        Spacer(Modifier.height(2.dp))
        Text("✓ Screen recording only for capture • Flow execution runs directly via Accessibility",
            color = editorColors.accentTealText, fontSize = 11.sp)
    }

    Spacer(Modifier.height(10.dp))

    // ── Status indicator ──
    if (node.automationStepsJson.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "✓ Screen Understanding actions configured",
                color = editorColors.accentTealText,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = NodeColors.ScreenMLAmber.copy(alpha = 0.2f)
            ) {
                Text(
                    text = when (node.mode) {
                        ScreenMLMode.OCR -> "OCR"
                        ScreenMLMode.OBJECT_DETECTION -> "ELEMENTS"
                        ScreenMLMode.UI_ATTRIBUTE -> "UI ATTR"
                    },
                    color = NodeColors.ScreenMLAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    // ── Capture / configure button (always available) ──
    Button(
        onClick = { onLaunchOverlay(node) },
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = NodeColors.ScreenMLAmber),
        shape = RoundedCornerShape(12.dp)
    ) {
        val btnText = if (node.mode == ScreenMLMode.UI_ATTRIBUTE) {
            if (node.automationStepsJson.isEmpty()) "Capture UI Attributes" else "Re-capture UI Attributes"
        } else {
            if (node.automationStepsJson.isEmpty()) "Capture & Detect Screen" else "Re-capture Screen"
        }
        Text(btnText, color = Color.Black, fontWeight = FontWeight.SemiBold)
    }
    Spacer(Modifier.height(4.dp))
    Text(
        if (node.mode == ScreenMLMode.UI_ATTRIBUTE)
            "Captures accessibility elements directly without MediaProjection"
        else
            "Use the Elements or Text tab in the editor to choose detection mode",
        color = editorColors.panelDimText,
        fontSize = 11.sp
    )

    Spacer(Modifier.height(12.dp))

    var outputKey by remember(node.id) { mutableStateOf(node.outputContextKey) }
    OutlinedTextField(
        value = outputKey,
        onValueChange = {
            outputKey = it
            onUpdate(node.copy(outputContextKey = it))
        },
        label = { Text("Output Context Key") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        colors = flowTextFieldColors(editorColors)
    )

    // ── Collapsible Advanced Settings ──
    var showAdvanced by remember { mutableStateOf(false) }

    Spacer(Modifier.height(12.dp))
    TextButton(
        onClick = { showAdvanced = !showAdvanced },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            if (showAdvanced) "▾ Advanced Settings" else "▸ Advanced Settings",
            color = editorColors.panelDimText,
            fontSize = 12.sp
        )
    }

    AnimatedVisibility(
        visible = showAdvanced,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        Column {
            var targetLabel by remember(node.id) { mutableStateOf(node.targetLabel ?: "") }
            OutlinedTextField(
                value = targetLabel,
                onValueChange = {
                    targetLabel = it
                    onUpdate(node.copy(targetLabel = it.ifBlank { null }))
                },
                label = { Text("Target Label (optional)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when (node.mode) {
                    ScreenMLMode.OCR -> "If set, the node will search for this text and report found/not-found"
                    ScreenMLMode.OBJECT_DETECTION -> "If set (without steps), the node will look for this element type"
                    ScreenMLMode.UI_ATTRIBUTE -> "If set (without steps), the node will look for this element label or text via accessibility"
                },
                color = editorColors.panelDimText,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun DelayNodeConfig(node: DelayNode, onUpdate: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var delay by remember(node.id) { mutableStateOf(node.delayMs.toString()) }

    OutlinedTextField(
        value = delay,
        onValueChange = {
            delay = it
            val ms = it.toLongOrNull() ?: return@OutlinedTextField
            onUpdate(node.copy(delayMs = ms))
        },
        label = { Text("Delay (ms)") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        colors = flowTextFieldColors(editorColors)
    )

    Spacer(Modifier.height(8.dp))

    Text(
        "≈ ${(node.delayMs / 1000f)}s",
        color = editorColors.panelDimText,
        fontSize = 12.sp
    )
}

@Composable
private fun RepeatNodeConfig(node: RepeatNode, onUpdate: (FlowNode) -> Unit) {
    val editorColors = flowEditorColors()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var isInfinite by remember(node.id) { mutableStateOf(node.repeatCount == 0) }
    var countText by remember(node.id) { mutableStateOf(if (node.repeatCount == 0) "" else node.repeatCount.toString()) }
    var delayText by remember(node.id) { mutableStateOf(node.delayBetweenMs.toString()) }

    // Infinite toggle
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Text("Repeat Forever", color = editorColors.panelText, fontSize = 14.sp)
        Switch(
            checked = isInfinite,
            onCheckedChange = { checked ->
                isInfinite = checked
                if (checked) {
                    countText = ""
                    onUpdate(node.copy(repeatCount = 0))
                } else {
                    countText = "1"
                    onUpdate(node.copy(repeatCount = 1))
                }
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = NodeColors.RepeatOrange,
                checkedTrackColor = NodeColors.RepeatOrange.copy(alpha = 0.3f)
            )
        )
    }

    Spacer(Modifier.height(4.dp))
    Text(
        "Each pass starts at the first connected node. A path ending or looping back finishes the pass. " +
            "Use a Stop Execution edge to finish the whole flow.",
        color = editorColors.panelDimText,
        fontSize = 11.sp
    )

    // Count field (disabled when infinite)
    AnimatedVisibility(
        visible = !isInfinite,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        Column {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = countText,
                onValueChange = {
                    countText = it
                    val count = it.toIntOrNull() ?: return@OutlinedTextField
                    if (count > 0) onUpdate(node.copy(repeatCount = count))
                },
                label = { Text("Repeat Count") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                colors = flowTextFieldColors(editorColors)
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // Delay between iterations
    OutlinedTextField(
        value = delayText,
        onValueChange = {
            delayText = it
            val ms = it.toLongOrNull() ?: return@OutlinedTextField
            onUpdate(node.copy(delayBetweenMs = ms))
        },
        label = { Text(if (node.fixedInterval) "Interval between starts (ms)" else "Delay Between Iterations (ms)") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        colors = flowTextFieldColors(editorColors)
    )

    if (node.delayBetweenMs > 0) {
        Spacer(Modifier.height(4.dp))
        Text(
            if (node.fixedInterval) "Aim to start every ${node.delayBetweenMs / 1000f}s. Slow actions can extend the interval."
            else "Pause for ${node.delayBetweenMs / 1000f}s after each iteration.",
            color = editorColors.panelDimText,
            fontSize = 12.sp
        )
    }
}

// ─── Helpers ─────────────────────────────────────────────────────────────────

@Composable
private fun flowTextFieldColors(editorColors: FlowEditorColors = flowEditorColors()) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = editorColors.panelText,
    unfocusedTextColor = editorColors.panelText.copy(alpha = 0.85f),
    focusedBorderColor = editorColors.accentTeal,
    unfocusedBorderColor = editorColors.panelText.copy(alpha = 0.25f),
    focusedLabelColor = editorColors.accentTealText,
    unfocusedLabelColor = editorColors.panelDimText,
    cursorColor = editorColors.accentTeal
)

private fun updateNodeLabel(node: FlowNode, label: String): FlowNode = when (node) {
    is StartNode -> node.copy(label = label)
    is GestureNode -> node.copy(label = label)
    is VisualTriggerNode -> node.copy(label = label)
    is ScreenMLNode -> node.copy(label = label)
    is DelayNode -> node.copy(label = label)
    is LaunchAppNode -> node.copy(label = label)
    is RepeatNode -> node.copy(label = label)
    is ClipboardNode -> node.copy(label = label)
    is InputNode -> node.copy(label = label)
}

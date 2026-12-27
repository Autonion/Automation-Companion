package com.autonion.automationcompanion.features.flow_automation.ui.list

import com.autonion.automationcompanion.features.flow_automation.recorder.AssistedRecording

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.*
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceOrb
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.FlowPreview
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.ui.components.AccessibilityDisclosureDialog
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.core.tutorials.Tutorial
import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Only the suggested filename changes. The flow and its archived display name stay intact. */
internal fun suggestedFlowArchiveName(name: String): String {
    val stem = name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
        .joinToString("").trim { it.isWhitespace() || it == '.' || it == '_' }
    return if (stem.isEmpty() || stem.toByteArray().size > 251) "flow.zip" else "$stem.zip"
}

/**
 * Flow list screen — shows saved flows with edit, run, export, and delete actions.
 * Supports importing flows from external JSON files.
 * Uses AuroraBackground + MaterialTheme for light/dark support.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowListScreen(
    viewModel: FlowListViewModel,
    onCreateNew: () -> Unit,
    onRecord: () -> Unit,
    onEditFlow: (String) -> Unit,
    onRunFlow: (String) -> Unit,
    onBack: () -> Unit
) {
    val drafts by viewModel.drafts.collectAsState()
    val activeRun by com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.activeRun.collectAsState()
    val flows by viewModel.flows.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val startWalkthrough = LocalStartWalkthrough.current
    var query by rememberSaveable { mutableStateOf("") }
    var byName by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    fun start(action: () -> Unit) {
        if (com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected()) action()
        else showAccessibilityDisclosure = true
    }
    // Import picker
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importFlow(uri)
        }
    }

    // Export picker — needs to know which flow to export
    var exportingFlowId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportingFlowName by rememberSaveable { mutableStateOf("flow") }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val flowId = exportingFlowId
        if (uri != null && flowId != null) {
            viewModel.exportFlow(flowId, uri)
        }
        exportingFlowId = null
    }

    var confirmExport by rememberSaveable { mutableStateOf(false) }
    if (confirmExport) AlertDialog(
        onDismissRequest = { confirmExport = false },
        title = { Text("Export this flow?") },
        text = { Text("The archive includes saved text, image crops and any app screenshots stored with this flow. Check for private information before sharing it.") },
        confirmButton = { TextButton(onClick = {
            confirmExport = false
            exportLauncher.launch(suggestedFlowArchiveName(exportingFlowName))
        }) { Text("Export") } },
        dismissButton = { TextButton(onClick = { confirmExport = false }) { Text("Cancel") } }
    )
    val listState = rememberLazyListState()
    LaunchedEffect(viewModel) { viewModel.refresh() }
    val results = remember(flows, query, byName) {
        val matching = flows.filter { it.name.contains(query.trim(), ignoreCase = true) }
        if (byName) matching.sortedBy { it.name.lowercase() } else matching.sortedByDescending { it.updatedAt }
    }
    val current = results.find { it.id == selected } ?: results.firstOrNull()
    LaunchedEffect(query, byName) { listState.scrollToItem(0) }

    AuroraBackground {
        Workspace(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) { size ->
            val emptyLibrary = flows.isEmpty() && drafts.isEmpty()
            val split = !emptyLibrary && size.split && (flows.isNotEmpty() || size.first != null)
            val library: @Composable () -> Unit = {
                Column(Modifier.fillMaxSize()) {
                    PanelHeader("Flow Builder", onBack) {
                        IconButton({ importLauncher.launch(arrayOf("application/json", "application/zip")) }) {
                            Icon(Icons.Default.FileDownload, "Import Flow", tint = panels.ink)
                        }
                        var more by remember { mutableStateOf(false) }
                        Box {
                            IconButton({ more = true }) { Icon(Icons.Default.MoreHoriz, "Help", tint = panels.ink) }
                            DropdownMenu(more, { more = false }) {
                                TutorialMenuItem(Tutorial.FLOW_BUILDER) { more = false }
                                if (AssistedRecording.supported) {
                                    TutorialMenuItem(Tutorial.RECORD_WITH_ASSISTANCE) { more = false }
                                }
                                DropdownMenuItem({ Text("Take a walkthrough") }, { more = false; startWalkthrough("flow_builder") })
                                if (AssistedRecording.supported) {
                                    DropdownMenuItem({ Text("Assisted recording example") }, {
                                        more = false
                                        startWalkthrough("semantic_automation")
                                    })
                                }
                            }
                        }
                    }
                    activeRun?.let { running ->
                        TextButton(onClick = {
                            com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.stop(context, running.flowId)
                        }) { Text("Stop running flow") }
                    }
                    if (emptyLibrary) {
                        FeatureStart(HomeGlyph.Flow, "Build your first flow",
                            if (AssistedRecording.supported) "Connect steps by hand or let Trace guide you through recording."
                            else "Add steps and connect them to create an automation.",
                            "New flow", { start(onCreateNew) }, if (AssistedRecording.supported) ({ start(onRecord) }) else null)
                    } else {
                        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (flows.isNotEmpty()) item { WorkspaceSearch(query, "Search flows") { query = it } }
                            if (drafts.isNotEmpty()) item {
                                FlowDrafts(drafts, onEditFlow, viewModel::discardDraft)
                            }
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Saved flows", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = panels.ink)
                                    TextButton({ byName = !byName }) {
                                        Text(if (byName) "Name" else "Recently edited", color = panels.sub, fontSize = 12.sp)
                                        Icon(Icons.Default.SwapVert, "Change sort order", Modifier.size(18.dp), tint = panels.sub)
                                    }
                                }
                            }
                            if (results.isEmpty()) item {
                                Text(if (flows.isEmpty()) "Save a flow to find it here." else "No matching flows", color = panels.sub)
                            }
                            items(results, key = { it.id }) { flow ->
                                FlowCard(flow, selected = split && current?.id == flow.id,
                                    onSelect = { if (split) selected = flow.id else onEditFlow(flow.id) },
                                    onEdit = { onEditFlow(flow.id) }, canRun = activeRun == null,
                                    onRun = { start { onRunFlow(flow.id) } },
                                    onExport = {
                                        exportingFlowId = flow.id
                                        exportingFlowName = flow.name
                                        confirmExport = true
                                    }, onDelete = { viewModel.deleteFlow(flow.id) },
                                    onRename = { viewModel.renameFlow(flow.id, it) })
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (AssistedRecording.supported) {
                                Row(Modifier.weight(1f).workspaceSurface().clickable { start(onRecord) }
                                    .semantics { contentDescription = "Record with assistance" }
                                    .heightIn(min = 52.dp).padding(8.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    Alignment.CenterVertically) {
                                    TraceOrb(Modifier.size(32.dp), compactIdle = true)
                                    Text(if (size.width < 360.dp) "Trace" else "Record with Trace", color = panels.ink,
                                        fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            PanelButton("New flow", { start(onCreateNew) }, Modifier.weight(1f), Icons.Default.Add)
                        }
                    }
                }
            }
            if (!split) library() else size.Panes(size.width.times(.36f).coerceIn(330.dp, 438.dp), library) {
                if (current == null) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        FeatureArt(HomeGlyph.Flow, if (size.tabletop) 96.dp else 160.dp)
                        if (flows.isEmpty()) {
                            Text("Resume a draft", fontWeight = FontWeight.Bold, color = panels.ink)
                            Text("Choose a draft to continue editing its steps.", color = panels.sub)
                        } else {
                            Text("No matching flows", color = panels.ink)
                            TextButton({ query = "" }) { Text("Clear search", color = panels.soft) }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(vertical = 10.dp).workspaceSurface().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(current.name, Modifier.weight(1f), color = panels.ink, fontSize = 18.sp,
                                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton({ onEditFlow(current.id) }) { Text("Edit flow", color = panels.soft) }
                            IconButton({ start { onRunFlow(current.id) } }, enabled = activeRun == null) {
                                Icon(Icons.Default.PlayArrow, "Run selected flow")
                            }
                        }
                        FlowPreview(current)
                    }
                }
            }
        }
        AccessibilityDisclosureDialog(
            showDialog = showAccessibilityDisclosure,
            purpose = R.string.accessibility_for_flows,
            onDismiss = { showAccessibilityDisclosure = false },
            onContinue = {
                showAccessibilityDisclosure = false
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlowCard(
    flow: FlowGraph,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    canRun: Boolean,
    onRun: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onRename: (String) -> Unit
) {
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().workspaceSurface(selected).combinedClickable(
        onClick = onSelect, onLongClick = { showRenameDialog = true }
    ).padding(start = 14.dp, end = 4.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        WorkspaceIcon(WorkspaceGlyph.Play, Modifier.size(30.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(flow.name, color = panels.ink, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${flow.nodes.size} nodes · ${dateFormat.format(Date(flow.updatedAt))}",
                color = panels.sub, fontSize = 12.sp, lineHeight = 18.sp)
        }
        IconButton(onRun, enabled = canRun) {
            Icon(Icons.Default.PlayArrow, "Run", Modifier.background(panels.soft.copy(.1f), CircleShape).padding(8.dp),
                tint = panels.soft.copy(alpha = if (canRun) 1f else .4f))
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreHoriz, "Flow options", tint = panels.sub) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Edit") }, { menu = false; onEdit() })
                DropdownMenuItem({ Text("Rename") }, { menu = false; showRenameDialog = true })
                DropdownMenuItem({ Text("Export") }, { menu = false; onExport() })
                DropdownMenuItem({ Text("Delete") }, { menu = false; showDeleteConfirm = true })
            }
        }
    }
    if (showDeleteConfirm) AlertDialog(onDismissRequest = { showDeleteConfirm = false },
        title = { Text("Delete this flow?") }, text = { Text(flow.name) },
        confirmButton = { TextButton({ showDeleteConfirm = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton({ showDeleteConfirm = false }) { Text("Cancel") } })
    if (showRenameDialog) {
        var newName by rememberSaveable { mutableStateOf(flow.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Flow") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newName.isNotBlank()) {
                        onRename(newName.trim())
                    }
                    showRenameDialog = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}


package com.autonion.automationcompanion.features.flow_automation.ui.editor

import com.autonion.automationcompanion.features.flow_automation.recorder.AssistedRecording

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Remove
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.frame
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.openingFrame
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material3.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.Activity
import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Screenshot
import androidx.activity.compose.BackHandler
import com.autonion.automationcompanion.core.vision.createAutomationCaptureIntent
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceOrb
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.StartNode
import com.autonion.automationcompanion.features.flow_automation.model.NodeDimensions
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.flow_automation.model.needsMediaProjection
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.FlowCanvas
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.MiniMap
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.flowEditorColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.EdgeConditionOverlay
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodeConfigPanel
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodePalette
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.ui.components.AccessibilityDisclosureDialog
import com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionDisclosureDialog
import kotlinx.coroutines.delay

/**
 * Main flow editor screen composable.
 * Combines the infinite canvas with overlaid panels for node/edge config,
 * a MiniMap for navigation, and undo/redo controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowEditorScreen(
    viewModel: FlowEditorViewModel,
    initialRecorderPrompt: String? = null,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    var showRecorder by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialRecorderPrompt != null) }
    var replaceId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val activity = androidx.activity.compose.LocalActivity.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, viewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) viewModel.checkpointRecorder()
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) viewModel.editorResumed(activity)
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (activity?.isChangingConfigurations != true) viewModel.closeRecorder()
        }
    }
    if (showRecorder) {
        com.autonion.automationcompanion.features.flow_automation.recorder.RecorderSetup(
            viewModel, initialRecorderPrompt.orEmpty(), replaceId) { showRecorder = false }
    }
    val execState by viewModel.executionState.collectAsState()
    val activeRun by com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.activeRun.collectAsState()
    val isExecuting = activeRun?.flowId == state.graph.id
    val validationErrors by viewModel.validationErrors.collectAsState()

    val editorColors = flowEditorColors()
    val density = LocalDensity.current
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val context = androidx.compose.ui.platform.LocalContext.current

    val toolbarBottom = with(density) { 24.dp.toPx() }
    val graph = state.graph
    val frame = remember(graph.nodes, canvasSize, density) { graph.frame(canvasSize, density.density) }
    var previousWidth by rememberSaveable(graph.id) { mutableFloatStateOf(0f) }
    var previousHeight by rememberSaveable(graph.id) { mutableFloatStateOf(0f) }
    var lastFocused by rememberSaveable(graph.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(graph.id, graph.nodes.size, canvasSize, state.selectedNodeId) {
        if (canvasSize.isEmpty() || graph.nodes.isEmpty()) return@LaunchedEffect
        if (!state.viewportAdjusted) {
            if (state.selectedNodeId != null) lastFocused = state.selectedNodeId
            val initial = graph.openingFrame(canvasSize, density.density, frame, lastFocused)
            viewModel.frameCanvas(graph.id, initial.offset, initial.zoom)
        } else if (previousWidth > 0 && previousHeight > 0 && Size(previousWidth, previousHeight) != canvasSize) {
            // Keep the same graph point centered as the hinge or keyboard changes the canvas.
            viewModel.updateCanvasTransform(state.canvasOffset + Offset(
                (canvasSize.width - previousWidth) / 2, (canvasSize.height - previousHeight) / 2), state.canvasZoom)
        }
        previousWidth = canvasSize.width
        previousHeight = canvasSize.height
    }
    fun zoomBy(factor: Float) {
        val zoom = (state.canvasZoom * factor).coerceIn(.01f, 3f)
        val center = Offset(canvasSize.width / 2, canvasSize.height / 2)
        viewModel.updateCanvasTransform(center - (center - state.canvasOffset) * (zoom / state.canvasZoom), zoom)
    }
    // ── MiniMap auto-hide state ──
    var showMiniMap by remember { mutableStateOf(false) }
    var lastInteractionTime by remember { mutableLongStateOf(0L) }

    // Auto-hide MiniMap after 2 seconds of canvas inactivity
    LaunchedEffect(lastInteractionTime) {
        if (lastInteractionTime > 0) {
            delay(2500)
            showMiniMap = false
        }
    }

    // ── Disclosure dialog states ──
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var showOverlayDisclosure by remember { mutableStateOf(false) }
    var showMediaProjectionDisclosure by remember { mutableStateOf(false) }

    // Detect if flow has LaunchApp + visual/ML nodes (needs full-screen capture)
    // Only consider nodes reachable from StartNode via edges
    val reachableNodes = remember(state.graph.nodes, state.graph.edges) {
        state.graph.reachableNodes()
    }
    val hasVisualNodes = remember(reachableNodes) {
        reachableNodes.any {
            it is VisualTriggerNode || (it is ScreenMLNode && it.needsMediaProjection())
        }
    }
    val needsFullScreen = remember(state.graph.nodes, state.graph.edges) {
        state.graph.requiresFullDisplayCapture()
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.executeFlow(result.resultCode, result.data)
        } else {
            android.widget.Toast.makeText(context, "Screen record permission is needed to run Vision and AI nodes", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    var showExitChoices by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    fun exitEditor() {
        if (viewModel.recordingDraft && state.isDirty) showExitChoices = true
        else {
            if (state.isDirty) viewModel.saveFlow()
            onBack()
        }
    }
    BackHandler(enabled = !showRecorder && !state.showEdgeConfig && !state.showNodeConfig && !state.showNodePalette) {
        exitEditor()
    }
    if (showExitChoices) AlertDialog(
        onDismissRequest = { showExitChoices = false },
        title = { Text("Leave this recording?") },
        text = { Text("Keep a draft to finish later. Discard removes changes since the last save.") },
        confirmButton = { TextButton(onClick = { viewModel.saveFlow(); onBack() }) { Text("Save flow") } },
        dismissButton = {
            Column {
                TextButton(onClick = { viewModel.checkpointRecorder(); onBack() }) { Text("Keep draft") }
                TextButton(onClick = { viewModel.discardRecording(); onBack() }) { Text("Discard changes") }
            }
        }
    )

    // ── BackHandler: dismiss panels before exiting ──
    val hasPanelOpen = state.showEdgeConfig || state.showNodeConfig || state.showNodePalette
    BackHandler(enabled = hasPanelOpen) {
        when {
            state.showEdgeConfig -> viewModel.dismissEdgeConfig()
            state.showNodeConfig -> viewModel.dismissNodeConfig()
            state.showNodePalette -> viewModel.toggleNodePalette()
        }
        viewModel.selectNode(null)
        viewModel.selectEdge(null)
    }

    var showEditTitleDialog by rememberSaveable { mutableStateOf(false) }
    if (showEditTitleDialog) {
        val initialText = state.graph.name.ifEmpty { "Untitled Flow" }
        var titleValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(
                androidx.compose.ui.text.input.TextFieldValue(
                    text = initialText,
                    selection = androidx.compose.ui.text.TextRange(initialText.length)
                )
            )
        }
        val focusRequester = remember { FocusRequester() }

        AlertDialog(
            onDismissRequest = { showEditTitleDialog = false },
            title = { Text("Edit Flow Name", color = editorColors.panelText) },
            text = {
                OutlinedTextField(
                    value = titleValue,
                    onValueChange = { titleValue = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onDone = {
                            val newTitle = titleValue.text.trim()
                            if (newTitle.isNotBlank()) {
                                viewModel.renameFlow(newTitle)
                            }
                            showEditTitleDialog = false
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = editorColors.panelText,
                        unfocusedTextColor = editorColors.panelText.copy(alpha = 0.8f),
                        focusedBorderColor = editorColors.accentTeal,
                        unfocusedBorderColor = editorColors.panelText.copy(alpha = 0.3f),
                        cursorColor = editorColors.accentTeal
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val newTitle = titleValue.text.trim()
                        if (newTitle.isNotBlank()) {
                            viewModel.renameFlow(newTitle)
                        }
                        showEditTitleDialog = false
                    }
                ) {
                    Text("Save", color = editorColors.accentTealText)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditTitleDialog = false }) {
                    Text("Cancel", color = editorColors.panelDimText)
                }
            },
            containerColor = editorColors.panelBg
        )

        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(100)
            focusRequester.requestFocus()
        }
    }
    fun add(type: FlowNodeType) {
        if (!com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected()) {
            showAccessibilityDisclosure = true
            return
        }
        val anchor = graph.nodes.maxByOrNull { it.position.y }?.position ?: NodePosition()
        val position = anchor.copy(y = anchor.y + NodeDimensions.ROW_STEP)
        viewModel.addNode(type, position)
        if (state.viewportAdjusted) {
            val z = state.canvasZoom
            viewModel.updateCanvasTransform(Offset(canvasSize.width / 2 - (position.x + NodeDimensions.WIDTH / 2) * z,
                canvasSize.height * .28f - (position.y + NodeDimensions.HEIGHT / 2) * z), z)
        }
    }
    val run: () -> Unit = {
        when {
            isExecuting -> viewModel.stopExecution()
            activeRun != null -> activeRun?.let {
                com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.stop(context, it.flowId)
            }
            viewModel.validateFlow().isNotEmpty() -> viewModel.executeFlow()
            !com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected() -> showAccessibilityDisclosure = true
            hasVisualNodes -> showMediaProjectionDisclosure = true
            else -> viewModel.executeFlow()
        }
    }
    val selected = state.selectedNodeId?.let(graph::nodeById)
    val edge = state.selectedEdgeId?.let(graph::edgeById)
    val showDetails = state.showNodeConfig && selected != null || state.showEdgeConfig && edge != null
    val inspector: @Composable (Boolean) -> Unit = { embedded ->
        if (state.showNodeConfig && selected != null) key(selected.id) {
            NodeConfigPanel(
                node = selected, onUpdateNode = viewModel::updateNode,
                onDeleteNode = { viewModel.deleteNode(selected.id) },
                onLaunchOverlay = {
                    if (android.provider.Settings.canDrawOverlays(context)) viewModel.launchOverlayForNode(it, activity?.taskId)
                    else showOverlayDisclosure = true
                },
                onAddRecovery = if (graph.missKey(selected) == null || graph.recoveryOptions(selected) != null) { action, attempts ->
                    viewModel.configureRecovery(selected, action, attempts)
                } else null,
                onRecordAgain = { replaceId = selected.id; showRecorder = true },
                onDone = { viewModel.finishNodeConfig(selected.id) },
                graph = graph, onSelectEdge = viewModel::selectEdge, embedded = embedded
            )
        } else if (state.showEdgeConfig && edge != null) key(edge.id) {
            EdgeConditionOverlay(graph, edge, viewModel::updateEdge, { viewModel.deleteEdge(edge.id) },
                viewModel::dismissEdgeConfig, modifier = if (embedded) Modifier.fillMaxSize() else Modifier)
        }
    }

    AuroraBackground {
        Workspace(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp, vertical = 4.dp)) { space ->
            val twoPane = space.split
            val showLibrary = space.desktop && space.width >= 1024.dp * density.fontScale.coerceIn(1f, 1.3f)
            val tight = space.width < 344.dp || density.fontScale > 1.25f
            val trace: @Composable () -> Unit = {
                if (activeRun == null) {
                    val supported = AssistedRecording.supported
                    Row(Modifier.heightIn(min = 48.dp).clickable {
                        if (supported) { replaceId = null; showRecorder = true }
                        else android.widget.Toast.makeText(context, "Assisted recording requires Android 11 or newer", android.widget.Toast.LENGTH_LONG).show()
                    }.semantics { contentDescription = "Record with assistance" }.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TraceOrb(Modifier.size(34.dp), compactIdle = true)
                        if (!tight) Text("Trace", color = panels.soft, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            val play: @Composable () -> Unit = {
                val stop = activeRun != null
                Button(run, shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (stop) MaterialTheme.colorScheme.error else panels.soft,
                        contentColor = if (stop) MaterialTheme.colorScheme.onError else panels.sheet)) {
                    Icon(if (stop) Icons.Default.Stop else Icons.Default.PlayArrow,
                        if (stop) "Stop" else "Run", Modifier.size(21.dp))
                    if (!tight) Text(when { !stop -> "Run"; isExecuting -> "Stop"; else -> "Stop other flow" })
                }
            }
            val tools: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().workspaceSurface().padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    trace()
                    if (!twoPane || showDetails) TextButton({
                        when {
                            !com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected() -> showAccessibilityDisclosure = true
                            twoPane -> viewModel.selectNode(null)
                            else -> viewModel.toggleNodePalette()
                        }
                    }, Modifier.weight(1f)) {
                        Icon(Icons.Default.Add, "Add Node", Modifier.size(18.dp), tint = panels.ink)
                        Text(if (tight) "Add" else "Add node", color = panels.ink, fontWeight = FontWeight.SemiBold)
                    }
                    play()
                }
            }
            val main: @Composable () -> Unit = {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ exitEditor() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = panels.ink) }
                        Column(Modifier.weight(1f).clickable { showEditTitleDialog = true }
                            .semantics { contentDescription = "Edit Flow Name" }) {
                            Text(graph.name.ifBlank { "Untitled Flow" }, fontWeight = FontWeight.Bold, color = panels.ink,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontSize = if (tight) 14.sp else 17.sp)
                            Text(if (graph.nodes.size == 1) "1 node" else "${graph.nodes.size} nodes",
                                fontSize = 12.sp, lineHeight = 16.sp, color = panels.sub)
                        }
                        IconButton({ viewModel.undo() }, enabled = state.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                        IconButton({ viewModel.redo() }, enabled = state.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }

                        Button({ viewModel.saveFlow() }, shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.padding(start = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = panels.violet, contentColor = panels.sheet)) {
                            Text(if (state.isDirty) "Save" else "Saved", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (showLibrary) NodePalette(::add, {}, Modifier.width((space.width * .21f).coerceAtMost(288.dp)).fillMaxHeight(), persistent = true)
                        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp))
                            .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }) {
                            FlowCanvas(
                                state = state,
                                executionState = execState,
                                editorColors = editorColors,
                                onCanvasTransform = { offset, zoom ->
                                    viewModel.updateCanvasTransform(offset, zoom)
                                    // Show MiniMap on interaction
                                    showMiniMap = true
                                    lastInteractionTime = System.currentTimeMillis()
                                },
                                onNodeTap = { viewModel.selectNode(it) },
                                onNodeDragStart = viewModel::onDragStart,
                                onNodeDrag = { id, pos -> viewModel.updateNodePosition(id, pos) },
                                onEdgeTap = { viewModel.selectEdge(it) },
                                onCanvasTap = {
                                    viewModel.selectNode(null)
                                    viewModel.selectEdge(null)
                                    viewModel.cancelConnection()
                                },
                                onOutputPortTap = { viewModel.startConnection(it) },
                                onFailurePortTap = { viewModel.startFailureConnection(it) },
                                onNodeDropForConnection = { viewModel.completeConnection(it) },
                                onDragEndpoint = { viewModel.updateDragEndpoint(it) },
                                onEdgeCut = { edgeId -> viewModel.deleteEdge(edgeId) }
                            )
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showMiniMap || showLibrary,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 12.dp, bottom = 12.dp),
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                MiniMap(
                                    state = state, modifier = Modifier.size(90.dp, 68.dp),
                                    canvasSize = canvasSize,
                                    onNavigate = { center ->
                                        val newOffset = androidx.compose.ui.geometry.Offset(
                                            -center.x * state.canvasZoom + canvasSize.width / 2f,
                                            -center.y * state.canvasZoom + canvasSize.height / 2f
                                        )
                                        viewModel.updateCanvasTransform(newOffset, state.canvasZoom)
                                    }
                                )
                            }

                            // Connection mode indicator
                            androidx.compose.animation.AnimatedVisibility(
                                visible = state.isConnecting,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 6.dp),
                                enter = fadeIn() + slideInVertically(),
                                exit = fadeOut() + slideOutVertically()
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = editorColors.connectionIndicatorBg
                                ) {
                                    Text(
                                        "Tap a node to connect",
                                        color = editorColors.connectionIndicatorText,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            // Execution status bar
                            if (isExecuting && execState is FlowExecutionState.Running) {
                                val runState = execState as FlowExecutionState.Running
                                Surface(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)

                                        .padding(top = 6.dp),
                                    shape = RoundedCornerShape(20.dp),
                                    color = Color(0xFF2E7D32).copy(alpha = 0.9f)
                                ) {
                                    Text(
                                        "▶ ${runState.currentNodeLabel}",
                                        color = Color.White,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                        fontSize = 13.sp
                                    )
                                }
                            }
                            Column(Modifier.align(Alignment.BottomEnd).padding(8.dp).workspaceSurface(),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                if (space.height > 520.dp && twoPane || space.height < 440.dp && space.width > 600.dp) {
                                    IconButton({ zoomBy(1.2f) }) { Icon(Icons.Default.Add, "Zoom in") }
                                    IconButton({ zoomBy(1f / 1.2f) }) { Icon(Icons.Default.Remove, "Zoom out") }
                                }
                                IconButton({ viewModel.updateCanvasTransform(frame.offset, frame.zoom) }) {
                                    Icon(Icons.Default.CenterFocusStrong, "Fit graph")
                                }
                            }
                            if (!showMiniMap && !twoPane) Text("${(state.canvasZoom * 100).toInt()}%",
                                Modifier.align(Alignment.BottomStart).padding(10.dp).workspaceSurface().padding(10.dp),
                                fontSize = 12.sp, color = panels.sub)
                        }
                    }
                    if (!twoPane) tools()
                    else if (!space.tabletop && !showLibrary && showDetails) {
                        TextButton({ viewModel.selectNode(null) }, Modifier.align(Alignment.CenterHorizontally)) {
                            Icon(Icons.Default.Add, "Add Node", tint = panels.soft)
                            Text("Add node", color = panels.soft)
                        }
                    }
                }
            }
            if (twoPane) space.Panes(space.width - (space.width * .40f).coerceIn(318.dp, 370.dp), main) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!space.tabletop) Row(Modifier.fillMaxWidth().heightIn(min = 54.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(if (state.showEdgeConfig) "Connection" else if (showDetails) "Node settings" else "Flow Builder",
                            Modifier.weight(1f), color = panels.ink, fontWeight = FontWeight.Bold)
                        trace(); play()
                    }
                    Box(Modifier.weight(1f)) {
                        when {
                            showDetails -> inspector(true)
                            !showLibrary -> NodePalette(::add, {}, Modifier.fillMaxSize(), persistent = true)
                            else -> AppPanel(Modifier.fillMaxHeight()) {
                                PanelRow(HomeGlyph.Flow, "Node settings", "Select a step or connection to edit it here.")
                            }
                        }
                    }
                    if (space.tabletop) tools()
                }
            } else Box(Modifier.fillMaxSize()) {
                main()
                if (state.showNodePalette || showDetails) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(.33f)).clickable {
                        viewModel.selectNode(null)
                    })
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .heightIn(max = space.height * if (space.height < 500.dp) .94f else .82f)) {
                        if (state.showNodePalette) NodePalette(::add, viewModel::toggleNodePalette)
                        else inspector(false)
                    }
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
            context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    )

    PermissionDisclosureDialog(
        showDialog = showOverlayDisclosure,
        title = "Display Over Other Apps Required",
        description = "Autonion needs to display over other apps to show the gesture recording overlay for configuring flow nodes.",
        icon = Icons.Default.Layers,
        onDismiss = { showOverlayDisclosure = false },
        onContinue = {
            showOverlayDisclosure = false
            val intent = android.content.Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    )

    PermissionDisclosureDialog(
        showDialog = showMediaProjectionDisclosure,
        title = "Screen Capture Required",
        description = if (needsFullScreen) {
            "Android will request the entire display so Autonion can locate visual targets during replay. Screen content is processed on this device and is not stored or shared."
        } else {
            "Autonion needs to capture your screen to detect visual elements during flow execution. The screen content is processed locally on your device and is not stored or shared."
        },
        icon = Icons.Default.Screenshot,
        onDismiss = { showMediaProjectionDisclosure = false },
        onContinue = {
            showMediaProjectionDisclosure = false
            val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            projectionLauncher.launch(mpManager.createAutomationCaptureIntent(needsFullScreen))
        }
    )

    // ── Flow Validation Error Dialog ──
    (execState as? FlowExecutionState.Error)?.let { error ->
        AlertDialog(onDismissRequest = viewModel::dismissExecutionError, title = { Text("Flow stopped") },
            text = { Text(error.message) }, confirmButton = {
                val failed = error.nodeId?.let(state.graph::nodeById)
                TextButton(onClick = {
                    viewModel.dismissExecutionError()
                    if (failed != null) {
                        val zoom = state.canvasZoom
                        viewModel.updateCanvasTransform(Offset(
                            (canvasSize.width - NodeDimensions.WIDTH * zoom) / 2 - failed.position.x * zoom,
                            toolbarBottom - failed.position.y * zoom
                        ), zoom)
                        viewModel.selectNode(failed.id)
                    }
                }) { Text(if (failed != null) "Review failed step" else "Review graph") }
            })
    }
    if (validationErrors.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { viewModel.clearValidationErrors() },
            containerColor = panels.sheet,
            titleContentColor = panels.ink,
            textContentColor = panels.sub,
            title = {
                Text(
                    "Cannot run flow",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "The following nodes are not configured:",
                        color = panels.sub,
                        fontSize = 13.sp
                    )
                    validationErrors.forEach { error ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFB71C1C).copy(alpha = 0.15f)
                        ) {
                            Text(
                                "•  $error",
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.clearValidationErrors() }) {
                    Text("OK", color = editorColors.accentTealText)
                }
            }
        )
    }
}

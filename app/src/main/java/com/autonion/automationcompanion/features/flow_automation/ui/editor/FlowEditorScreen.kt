package com.autonion.automationcompanion.features.flow_automation.ui.editor

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Redo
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Screenshot
import androidx.activity.compose.BackHandler
import com.autonion.automationcompanion.core.vision.createAutomationCaptureIntent
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordWithAssistanceButton
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.StartNode
import com.autonion.automationcompanion.features.flow_automation.model.NodeDimensions
import com.autonion.automationcompanion.features.flow_automation.model.isRecordedInteraction
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.flow_automation.model.needsMediaProjection
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.FlowCanvas
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.MiniMap
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.flowEditorColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.EdgeConditionOverlay
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodeConfigPanel
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodePalette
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

    // Frame each newly recorded graph below the toolbar until the user adjusts the canvas.
    val toolbarBottom = WindowInsets.statusBars.getTop(density) + with(density) { 72.dp.toPx() }
    LaunchedEffect(state.graph.id, state.graph.nodes.size, canvasSize, toolbarBottom) {
        val nodes = state.graph.nodes
        val startOnly = nodes.singleOrNull() is StartNode
        if (state.viewportAdjusted || canvasSize.isEmpty() || (!startOnly && nodes.none { it.isRecordedInteraction() })) return@LaunchedEffect
        val left = nodes.minOf { it.position.x }
        val top = nodes.minOf { it.position.y }
        val width = nodes.maxOf { it.position.x } + NodeDimensions.WIDTH - left
        val height = nodes.maxOf { it.position.y } + NodeDimensions.HEIGHT - top
        val availableHeight = canvasSize.height - toolbarBottom - with(density) { 200.dp.toPx() }
        val zoom = minOf(canvasSize.width / (width + 2 * NodeDimensions.PORT_HIT_RADIUS),
            availableHeight / height).coerceIn(0.3f, 1f)
        viewModel.frameCanvas(state.graph.id, Offset((canvasSize.width - width * zoom) / 2 - left * zoom,
            toolbarBottom - top * zoom), zoom)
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
    BackHandler(enabled = viewModel.recordingDraft && !showRecorder && !state.showEdgeConfig && !state.showNodeConfig && !state.showNodePalette) {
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(editorColors.canvasBg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .imePadding()
            .onSizeChanged { size ->
                with(density) {
                    canvasSize = Size(size.width.toFloat(), size.height.toFloat())
                }
            }
    ) {
        // Canvas (full screen)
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

        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { exitEditor() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = editorColors.topBarText
                )
            }

            // Editable flow title
            var showEditTitleDialog by rememberSaveable { mutableStateOf(false) }
            val compactBar = canvasSize.width < with(density) { 460.dp.toPx() } * density.fontScale.coerceAtLeast(1f)
            
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = if (compactBar) 2.dp else 8.dp)
                    .clickable { showEditTitleDialog = true }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.graph.name.ifEmpty { "Untitled Flow" },
                    color = if (state.graph.name.isEmpty()) editorColors.topBarDimText else editorColors.topBarText,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compactBar) 14.sp else 16.sp,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = if (compactBar) 2 else 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Icon(
                    Icons.Default.Edit,
                    contentDescription = "Edit Flow Name",
                    tint = editorColors.topBarDimText,
                    modifier = Modifier.size(16.dp)
                )
            }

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

            // Undo / Redo
            IconButton(
                onClick = { viewModel.undo() },
                enabled = state.canUndo
            ) {
                Icon(
                    Icons.Default.Undo,
                    contentDescription = "Undo",
                    tint = if (state.canUndo) editorColors.topBarText else editorColors.topBarDimText
                )
            }
            IconButton(
                onClick = { viewModel.redo() },
                enabled = state.canRedo
            ) {
                Icon(
                    Icons.Default.Redo,
                    contentDescription = "Redo",
                    tint = if (state.canRedo) editorColors.topBarText else editorColors.topBarDimText
                )
            }

            // Node count badge
            if (!compactBar) Surface(
                shape = RoundedCornerShape(12.dp),
                color = editorColors.topBarBadgeBg
            ) {
                Text(
                    "${state.graph.nodes.size} nodes",
                    color = editorColors.panelDimText,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            // Save button
            TextButton(onClick = { viewModel.saveFlow() }) {
                Text(
                    if (state.isDirty) "Save •" else "Saved",
                    color = if (state.isDirty) editorColors.accentTealText else editorColors.topBarDimText,
                    fontSize = 13.sp,
                    fontWeight = if (state.isDirty) FontWeight.Bold else FontWeight.Normal
                )
            }
        }

        // MiniMap (bottom-left corner) — auto-hides when not navigating
        AnimatedVisibility(
            visible = showMiniMap,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 12.dp)
                .navigationBarsPadding(),
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            MiniMap(
                state = state,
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
        AnimatedVisibility(
            visible = state.isConnecting,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp),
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
                    .statusBarsPadding()
                    .padding(top = 56.dp),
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

        // Bottom panels
        Column(modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
            // Node palette
            AnimatedVisibility(
                visible = state.showNodePalette,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                NodePalette(
                    onAddNode = { type -> viewModel.addNode(type) },
                    onDismiss = { viewModel.toggleNodePalette() }
                )
            }

            // Node config panel
            AnimatedVisibility(
                visible = !state.showNodePalette && state.showNodeConfig && state.selectedNodeId != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                val selectedNode = state.selectedNodeId?.let { state.graph.nodeById(it) }
                if (selectedNode != null) {
                    NodeConfigPanel(
                        node = selectedNode,
                        onUpdateNode = { viewModel.updateNode(it) },
                        onDeleteNode = {
                            viewModel.deleteNode(selectedNode.id)
                        },
                        onLaunchOverlay = { node ->
                            if (!android.provider.Settings.canDrawOverlays(context)) {
                                showOverlayDisclosure = true
                            } else {
                                viewModel.launchOverlayForNode(node)
                            }
                        },
                        onAddRecovery = if (state.graph.missKey(selectedNode) == null) { action, attempts -> viewModel.addRecovery(selectedNode, action, attempts) } else null,
                        onRecordAgain = { replaceId = selectedNode.id; showRecorder = true },
                        onDone = { viewModel.finishNodeConfig(selectedNode.id) }
                    )
                }
            }

            // Edge config overlay
            AnimatedVisibility(
                visible = !state.showNodePalette && state.showEdgeConfig && state.selectedEdgeId != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                val selectedEdge = state.selectedEdgeId?.let { state.graph.edgeById(it) }
                if (selectedEdge != null) {
                    EdgeConditionOverlay(
                        graph = state.graph,
                        edge = selectedEdge,
                        onUpdateEdge = { viewModel.updateEdge(it) },
                        onDeleteEdge = {
                            viewModel.deleteEdge(selectedEdge.id)
                        },
                        onDismiss = { viewModel.dismissEdgeConfig() }
                    )
                }
            }
        }

        // FAB cluster (bottom-right) — hidden when any panel is open
        AnimatedVisibility(
            visible = !state.showNodePalette && !state.showNodeConfig && !state.showEdgeConfig,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .navigationBarsPadding(),
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut()
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.End
            ) {
                if (activeRun == null) {
                    if (android.os.Build.VERSION.SDK_INT < 34) {
                        Text(
                            "Assisted recording requires Android 14",
                            modifier = Modifier
                                .background(editorColors.panelBg, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            color = editorColors.panelText,
                            style = MaterialTheme.typography.labelMedium
                        )
                    } else RecordWithAssistanceButton { replaceId = null; showRecorder = true }
                }
                if (activeRun != null && !isExecuting) {
                    FilledTonalButton(onClick = {
                        activeRun?.let { com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.stop(context, it.flowId) }
                    }) { Text("Stop other flow") }
                } else FloatingActionButton(
                    onClick = {
                        if (isExecuting) {
                            viewModel.stopExecution()
                        } else {
                            // 1. Always validate flow configuration first!
                            val errors = viewModel.validateFlow()
                            if (errors.isNotEmpty()) {
                                viewModel.executeFlow() // Sets _validationErrors and triggers error dialog
                                return@FloatingActionButton
                            }

                            if (!com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected()) {
                                showAccessibilityDisclosure = true
                            } else if (!hasVisualNodes) {
                                // No visual/ML nodes → execute directly without MediaProjection
                                viewModel.executeFlow()
                            } else {
                                // Capture scope is selected by the app after the disclosure.
                                showMediaProjectionDisclosure = true
                            }
                        }
                    },
                    containerColor = if (isExecuting) Color(0xFFEF5350) else Color(0xFF2E7D32),
                    shape = CircleShape
                ) {
                    Icon(
                        if (isExecuting) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = if (isExecuting) "Stop" else "Run",
                        tint = Color.White
                    )
                }

                // Add node
                FloatingActionButton(
                    onClick = { 
                        if (!com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected()) {
                            showAccessibilityDisclosure = true
                        } else {
                            viewModel.toggleNodePalette() 
                        }
                    },
                    containerColor = Color(0xFF7B1FA2),
                    shape = CircleShape
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add Node", tint = Color.White)
                }
            }
        }
    }

    // ── Disclosure dialogs ──
    PermissionDisclosureDialog(
        showDialog = showAccessibilityDisclosure,
        title = "Accessibility Service Required",
        description = context.getString(com.autonion.automationcompanion.R.string.flow_recorder_accessibility_notice),
        icon = Icons.Default.Accessibility,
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
            containerColor = Color(0xFF1A1C1E),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.85f),
            title = {
                Text(
                    "⚠ Cannot Run Flow",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "The following nodes are not configured:",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp
                    )
                    validationErrors.forEach { error ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0xFFB71C1C).copy(alpha = 0.15f)
                        ) {
                            Text(
                                "•  $error",
                                color = Color(0xFFEF9A9A),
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

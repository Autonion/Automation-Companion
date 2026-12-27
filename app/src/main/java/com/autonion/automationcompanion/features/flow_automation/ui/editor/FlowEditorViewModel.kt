package com.autonion.automationcompanion.features.flow_automation.ui.editor

import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderOverlay
import com.autonion.automationcompanion.features.flow_automation.recorder.ScreenLesson
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderModel
import com.autonion.automationcompanion.features.flow_automation.recorder.MessageRecording
import com.autonion.automationcompanion.features.flow_automation.recorder.SearchRecording
import com.autonion.automationcompanion.features.flow_automation.recorder.GuideStep
import com.autonion.automationcompanion.AccessibilityRouter
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.AndroidViewModel
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlaySession
import com.autonion.automationcompanion.features.flow_automation.engine.ScreenCaptureProvider
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "FlowEditorViewModel"

/**
 * Editor state for the flow canvas.
 */
data class FlowEditorState(
    val graph: FlowGraph = FlowGraph(name = "New Flow"),
    val selectingRecordedNode: Boolean = false,
    val recordedNodeDraft: FlowNode? = null,
    val selectedNodeId: String? = null,
    val selectedEdgeId: String? = null,
    val canvasOffset: Offset = Offset.Zero,
    val canvasZoom: Float = 1f,
    val viewportAdjusted: Boolean = false,
    val isConnecting: Boolean = false,
    val connectFromNodeId: String? = null,
    val connectFromFailurePort: Boolean = false,
    val dragConnectionEndpoint: Offset? = null, // Canvas-space endpoint for rubber-band line
    val showNodePalette: Boolean = false,
    val showNodeConfig: Boolean = false,
    val showEdgeConfig: Boolean = false,
    val isDirty: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
)

/** The activity label matches the one in the recorder's app picker, even for launcher aliases. */
internal fun PackageManager.flowAppLabel(pkg: String): String {
    val label = try {
        getLaunchIntentForPackage(pkg)?.resolveActivityInfo(this, 0)?.loadLabel(this)
            ?: getApplicationLabel(getApplicationInfo(pkg, 0))
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
    return label?.toString()?.takeIf { it.isNotBlank() && it != pkg } ?: pkg.substringAfterLast('.')
}

class FlowEditorViewModel(application: Application, private val savedState: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(application) {

    private var initialized = false
    internal var recordingDraft = false
        private set
    internal var recorder: RecorderOverlay? = null
        private set

    private val repository = FlowRepository(application)
    private var screenCaptureProvider: ScreenCaptureProvider? = null

    // Bug #15 fix: Track execution state from FlowExecutionService
    // via broadcast receiver instead of orphaned local engine

    private val _state = MutableStateFlow(FlowEditorState())
    val state: StateFlow<FlowEditorState> = _state.asStateFlow()

    private val _executionState = MutableStateFlow<FlowExecutionState>(FlowExecutionState.Idle)
    val executionState: StateFlow<FlowExecutionState> = _executionState.asStateFlow()

    /** Validation errors to display before running a flow. Empty = valid. */
    private val _validationErrors = MutableStateFlow<List<String>>(emptyList())
    val validationErrors: StateFlow<List<String>> = _validationErrors.asStateFlow()

    fun dismissExecutionError() { _executionState.value = FlowExecutionState.Idle }

    fun clearValidationErrors() { _validationErrors.value = emptyList() }

    // Bug #15 fix: Broadcast receiver for execution state updates from FlowExecutionService.
    // MUST be declared before init{} to avoid null during registration (Kotlin init order).
    private val serviceStateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            if (intent == null || !FlowExecutionService.matches(intent, state.value.graph.id)) return
            when (intent.action) {
                "com.autonion.automationcompanion.flow.STATE_RUNNING" -> {
                    val nodeId = intent.getStringExtra("node_id") ?: ""
                    val nodeLabel = intent.getStringExtra("node_label") ?: ""
                    _executionState.value = FlowExecutionState.Running(nodeId, nodeLabel)
                }
                "com.autonion.automationcompanion.flow.STATE_COMPLETED" -> {
                    _executionState.value = FlowExecutionState.Completed
                }
                "com.autonion.automationcompanion.flow.STATE_ERROR" -> {
                    val msg = intent.getStringExtra("message") ?: "Unknown error"
                    _executionState.value = FlowExecutionState.Error(intent.getStringExtra("node_id"), msg)
                }
                "com.autonion.automationcompanion.flow.STATE_STOPPED" -> {
                    _executionState.value = FlowExecutionState.Stopped
                }
            }
        }
    }

    init {
        // Register service state receiver
        val stateFilter = android.content.IntentFilter().apply {
            addAction("com.autonion.automationcompanion.flow.STATE_RUNNING")
            addAction("com.autonion.automationcompanion.flow.STATE_COMPLETED")
            addAction("com.autonion.automationcompanion.flow.STATE_ERROR")
            addAction("com.autonion.automationcompanion.flow.STATE_STOPPED")
        }
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(getApplication<Application>())
            .registerReceiver(serviceStateReceiver, stateFilter)
    }

    private val overlayReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            intent ?: return
            try {
                saveOverlayResult(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save flow overlay result", e)
            }
        }
    }

    private fun saveOverlayResult(intent: Intent) {
        val nodeId = intent.getStringExtra(FlowOverlayContract.EXTRA_RESULT_NODE_ID) ?: return
        if (_state.value.graph.nodeById(nodeId) == null && state.value.recordedNodeDraft?.id != nodeId) return
        val action = requireNotNull(intent.action)
        val file = java.io.File(requireNotNull(intent.getStringExtra(FlowOverlayContract.EXTRA_RESULT_FILE_PATH)))
        handleOverlayResult(nodeId, action, file.readText(), intent)
        file.delete()
    }

    init {
        val filter = android.content.IntentFilter().apply {
            addAction(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_GESTURE_DONE)
            addAction(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_VISION_DONE)
            addAction(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_ML_DONE)
        }
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(application).registerReceiver(overlayReceiver, filter)
    }

    override fun onCleared() {
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(getApplication<Application>()).unregisterReceiver(overlayReceiver)
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(getApplication<Application>()).unregisterReceiver(serviceStateReceiver)
        closeRecorder()
        if (initialized) repository.pruneRecordedCrops(state.value.graph.id)
        screenCaptureProvider?.stop()
        super.onCleared()
    }
    

    // ─── Undo/Redo ────────────────────────────────────────────────────────

    private val undoStack = mutableListOf<FlowGraph>()
    private val redoStack = mutableListOf<FlowGraph>()
    private val maxUndoSize = 30

    private fun pushUndo() {
        val current = _state.value.graph
        repository.retainForUndo(current)
        undoStack.add(current)
        if (undoStack.size > maxUndoSize) undoStack.removeAt(0)
        redoStack.clear()
        _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        val previous = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(_state.value.graph)
        _state.update {
            it.copy(
                graph = previous,
                isDirty = true,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        checkpointRecorder()
        Log.d(TAG, "Undo: stack=${undoStack.size}, redo=${redoStack.size}")
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(_state.value.graph)
        _state.update {
            it.copy(
                graph = next,
                isDirty = true,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        checkpointRecorder()
        Log.d(TAG, "Redo: stack=${undoStack.size}, redo=${redoStack.size}")
    }

    // ─── Graph Loading ───────────────────────────────────────────────────

    fun initialize(flowId: String) {
        if (initialized) return
        initialized = true
        val id = savedState.get<String>("graphId") ?: flowId
        val draft = repository.draft(id)
        when {
            draft != null -> {
                recordingDraft = true
                _state.update { it.copy(graph = draft, isDirty = true) }
            }
            id != "new" && repository.exists(id) -> loadFlow(id)
            else -> createNewFlow("Untitled Flow")
        }
        savedState["graphId"] = state.value.graph.id
        repository.beginEditing(state.value.graph)
    }

    fun discardRecording() {
        recordingDraft = false
        repository.clearDraft(state.value.graph.id)
    }

    fun checkpointRecorder() {
        if (recordingDraft && state.value.isDirty) repository.checkpoint(state.value.graph)
    }

    private var pickLiveTarget = false
    private var nodeChoice: kotlinx.coroutines.CompletableDeferred<FlowNode?>? = null

    internal fun finishRecordedChoice(save: Boolean) {
        var draft = state.value.recordedNodeDraft
        if (save && draft != null) {
            if (!FlowOverlaySession.finish(draft.id, ::saveOverlayResult)) return
            draft = state.value.recordedNodeDraft ?: return
            draft.configurationWarning()?.let {
                android.widget.Toast.makeText(getApplication(), it, android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        nodeChoice?.complete(if (save) draft else null)
    }

    private suspend fun chooseRecorderNode(context: android.content.Context, liveTarget: Boolean): FlowNode? {
        check(nodeChoice == null)
        val result = kotlinx.coroutines.CompletableDeferred<FlowNode?>()
        nodeChoice = result
        pickLiveTarget = liveTarget
        try {
            _state.update { it.copy(selectingRecordedNode = true, recordedNodeDraft = null) }
            return RecorderNodePickerActivity.open(context, this, result)
        } finally {
            nodeChoice = null
            _state.update { it.copy(selectingRecordedNode = false, recordedNodeDraft = null) }
        }
    }

    fun editorResumed(activity: android.app.Activity?) {
        val session = recorder ?: return
        if (!state.value.selectingRecordedNode && !session.onEditorResumed(activity)) closeRecorder()
    }

    fun closeRecorder() {
        recorder?.close()
        recorder = null
    }

    internal fun beginRecording(activity: android.app.Activity, pkg: String?, hint: String, insertion: String,
                                replace: Boolean, model: RecorderModel? = null, targets: List<String> = emptyList(),
                                message: MessageRecording? = null, search: SearchRecording? = null,
                                steps: List<GuideStep> = emptyList(), destinations: Map<String, String> = emptyMap()) {
        check(recorder == null) { "A recording is already open." }
        val service = checkNotNull(AccessibilityRouter.getService()) { "Enable Accessibility to record." }
        check(FlowExecutionService.activeRun.value == null) { "Stop the active flow before recording." }
        val intent = pkg?.let {
            RecorderWindow.requireEligible(it)
            checkNotNull(activity.packageManager.getLaunchIntentForPackage(it)) { "Choose a launchable app." }
        }
        val graph = state.value.graph
        if (message != null) {
            check(!replace) { "Append the message sequence at the end of a flow." }
            val visited = mutableSetOf<String>()
            fun insideRepeat(id: String): Boolean = visited.add(id) && (graph.nodeById(id) is RepeatNode ||
                graph.incomingSteps(id).any { insideRepeat(it.fromNodeId) })
            check(!insideRepeat(insertion)) {
                "Choose an endpoint outside the existing Repeat so the flow sends the number of messages you selected."
            }
        }
        val start = checkNotNull(graph.findStartNode())
        val keepStart = graph.nodes.size > 1
        val expectedStart = if (keepStart) start.appPackageName else pkg
        if (replace) {
            val old = graph.nodeById(insertion)
            val recordedPkg = old?.let { pkgForRecovery(it, "") }
            require(recordedPkg == pkg) { "Re-record this step in its original app, or append an app switch." }
            require(steps.isEmpty()) { "Append a multi-step plan at an endpoint." }
        }
        var anchor = insertion
        var replacing = replace
        var messageFieldId: String? = null
        var rollback: (() -> Unit)? = null
        var undoCondition: (() -> Unit)? = null
        val task = activity.taskId
        var draft = graph
        val lesson = if (pkg != null) null else {
            require(!replace && message == null && search == null && steps.isEmpty() && targets.isEmpty())
            require(graph.hasOpenSuccessPort(insertion)) { "Choose an open endpoint." }
            ScreenLesson(hint, !keepStart, { state.value.graph.appAt(anchor) }, { approved, limit ->
                check(limit > 0 && state.value.graph == draft && draft.nodeById(anchor) == approved)
                val watch = requireNotNull(approved.targetWatch?.takeIf { it.untilStopped }).copy(limit = limit)
                val bounded = when (approved) {
                    is VisualTriggerNode -> approved.copy(watch = watch, label = watch.description)
                    is ScreenMLNode -> approved.copy(watch = watch, label = watch.description)
                    else -> error("Choose a recorded tap.")
                }
                val next = draft.withNode(bounded)
                repository.checkpoint(next)
                pushUndo()
                _state.update { it.copy(graph = next, isDirty = true) }
                draft = next
                bounded
            }) { step ->
                val current = state.value.graph
                check(current == draft) { "The draft changed. Review it in Flow Builder." }
                val previous = anchor
                val next = current.withDemonstration(previous, step)
                repository.checkpoint(next)
                pushUndo()
                _state.update { it.copy(graph = next, isDirty = true, showNodeConfig = false) }
                draft = next
                recordingDraft = true
                anchor = step.after?.id ?: step.target.id
                undoCondition = null
                rollback = {
                    check(state.value.graph == draft) { "Review the changed draft in Flow Builder." }
                    repository.checkpoint(current)
                    pushUndo()
                    _state.update { it.copy(graph = current, isDirty = true) }
                    draft = current
                    anchor = previous
                }
                requireNotNull(next.nodeById(step.target.id))
            }
        }
        val overlay = RecorderOverlay(service, pkg, hint, model, targets, message, search, steps, destinations,
            replacingNode = graph.nodeById(insertion).takeIf { replace },
            trackCapture = repository::retainVisionAssets,
            onSaveReview = ::saveFlow,
            onRemoveLast = {
                checkNotNull(rollback) { "Use Undo in Flow Builder to remove this step." }.invoke()
                rollback = null
                undoCondition = null
            }, onUndoCondition = {
                checkNotNull(undoCondition) { "Review the condition in Flow Builder." }.invoke()
                undoCondition = null
            }, onAdd = { new, recovery ->
            val current = state.value.graph
            val previous = checkNotNull(current.nodeById(anchor)) { "The insertion point was removed." }
            check(current.id == graph.id && current.findStartNode()?.appPackageName == expectedStart) { "The draft changed." }
            check(if (replacing) previous.isRecordedInteraction() else current.hasOpenSuccessPort(anchor)) {
                "Choose a new insertion point in the editor."
            }
            val operation = (new as? ScreenMLNode)?.recordedMessage
            val reserveLoop = message != null && message.count != 1 && operation?.send == false
            val reserveSearch = new is InputNode && new.submitAfterInput && new.replaceSearchQuery == null &&
                (previous is StartNode || previous is LaunchAppNode)
            val spacing = NodeDimensions.ROW_STEP * if (reserveLoop || reserveSearch) 2 else 1
            val pos = if (replacing) previous.position else previous.position.copy(y = previous.position.y + spacing)
            val stepId = if (replacing) anchor else new.id
            val label = if (replacing) previous.label else new.label
            val step = if (steps.isNotEmpty() && !replacing) updateNodePosField(new, pos) else when (new) {
                is ScreenMLNode -> new.copy(id = stepId, position = pos, label = label)
                is VisualTriggerNode -> new.copy(id = stepId, position = pos, label = label)
                is GestureNode -> new.copy(id = stepId, position = pos, label = label)
                is DelayNode -> new.copy(id = stepId, position = pos, label = label)
                is LaunchAppNode -> new.copy(id = stepId, position = pos, label = label)
                is RepeatNode -> new.copy(id = stepId, position = pos, label = label)
                is ClipboardNode -> new.copy(id = stepId, position = pos, label = label)
                is InputNode -> new.copy(id = stepId, position = pos, label = label)
                else -> error("Unsupported recorder operation")
            }
            val changed = if (replacing) current.replaceRecordedTarget(previous, step) else current.withNode(step)
            // Both app launch and a navigation tap can return before the destination draws its controls.
            // Keep the settling time visible and editable on the guided flow's edges.
            val pause = if (model != null && step !is DelayNode && (previous is StartNode || previous.isRecordedTap())) {
                EdgeCondition.WaitSeconds(1f)
            } else null
            var next = if (replacing) changed else changed.withEdge(FlowEdge(fromNodeId = anchor, toNodeId = stepId,
                condition = if (operation?.send == true) null else pause))
            // A partially recorded draft must never contain an active loop around text entry alone.
            if (message != null && message.count != 1 && operation?.send == true) {
                val field = checkNotNull(current.nodeById(requireNotNull(messageFieldId))) { "The recorded field was removed." }
                val incoming = current.incomingSteps(field.id).single()
                val loop = RepeatNode(position = field.position.copy(y = field.position.y - NodeDimensions.ROW_STEP),
                    label = "Repeat message", repeatCount = message.count, delayBetweenMs = message.intervalMs,
                    fixedInterval = true)
                next = next.withNode(loop).withEdge(incoming.copy(toNodeId = loop.id))
                    .withEdge(FlowEdge(fromNodeId = loop.id, toNodeId = field.id))
            }
            val branched = recovery?.let { next.addBranch(step, it) } ?: next
            val committed = if (step is InputNode && step.submitAfterInput && (search != null || steps.isNotEmpty())) {
                branched.withLaunchSearchOpener(step)
            } else branched
            repository.checkpoint(committed)
            pushUndo()
            _state.update { it.copy(graph = committed, isDirty = true) }
            val oldAnchor = anchor
            val oldMessageField = messageFieldId
            val wasReplacing = replacing
            undoCondition = null
            rollback = {
                repository.checkpoint(current)
                pushUndo()
                _state.update { it.copy(graph = current, isDirty = true) }
                anchor = oldAnchor
                messageFieldId = oldMessageField
                replacing = wasReplacing
            }
            anchor = if (recovery?.whenResult == BranchWhen.FOUND) (recovery.nextStep ?: recovery.destination).id else stepId
            if (operation?.send == false) messageFieldId = stepId
            replacing = false
            requireNotNull(committed.nodeById(stepId))
        }, onConditionChange = { approved, rule ->
            val current = state.value.graph
            check(lesson == null || current == draft) { "Review the changed draft in Flow Builder." }
            check(current.id == graph.id && current.nodeById(approved.id) == approved) { "The recorded step changed. Review it in the editor." }
            val next = current.addBranch(approved, rule)
            repository.checkpoint(next)
            pushUndo()
            _state.update { it.copy(graph = next, isDirty = true) }
            val previousAnchor = anchor
            draft = next
            undoCondition = {
                check(state.value.graph == next) { "The draft changed. Review it in Flow Builder." }
                repository.checkpoint(current)
                pushUndo()
                _state.update { it.copy(graph = current, isDirty = true) }
                anchor = previousAnchor
                draft = current
            }
            if (rule.whenResult == BranchWhen.FOUND) anchor = (rule.nextStep ?: rule.destination).id
            approved
        }, searchBranchSteps = { source, targetPackage, query ->
            val current = state.value.graph
            val branchPackage = source?.let(current::nodeById)?.let { pkgForRecovery(it, targetPackage) } ?: targetPackage
            current.searchBranchSteps(source ?: anchor, branchPackage, query)
        }, onChooseNode = { live -> chooseRecorderNode(service, live) }, lesson = lesson, onFinish = {
            recorder = null
            val manager = getApplication<Application>().getSystemService(android.app.ActivityManager::class.java)
            @Suppress("DEPRECATION")
            manager.appTasks.firstOrNull { it.taskInfo?.id == task }?.moveToFront()
        })
        overlay.show()
        try {
            if (pkg == null) {
                recorder = overlay
                activity.moveTaskToBack(true)
                return
            }
            val next = if (keepStart && !replace && graph.appAt(insertion) != pkg) {
                val previous = requireNotNull(graph.nodeById(insertion))
                check(graph.hasOpenSuccessPort(insertion)) { "Choose an endpoint for the app switch." }
                val launch = LaunchAppNode(appPackageName = pkg, awaitRecordedWindow = true,
                    position = previous.position.copy(y = previous.position.y + NodeDimensions.ROW_STEP))
                anchor = launch.id
                graph.withNode(launch).withEdge(FlowEdge(fromNodeId = insertion, toNodeId = launch.id))
            } else if (!keepStart && start.appPackageName != pkg) graph.withNode(start.copy(appPackageName = pkg)) else graph
            activity.startActivity(requireNotNull(intent))
            recorder = overlay
            overlay.onAppOpened {
                check(state.value.graph == graph) { "The draft changed. Start recording again." }
                repository.checkpoint(next)
                if (next != graph) pushUndo()
                _state.update { it.copy(graph = next, isDirty = true, showNodeConfig = false) }
                recordingDraft = true
            }
        } catch (e: Exception) { overlay.close(); recorder = null; throw e }
    }

    private fun pkgForRecovery(node: FlowNode, fallback: String): String = when (node) {
        is VisualTriggerNode -> node.assistedPackage ?: node.recordedImage?.packageName
        is ScreenMLNode -> node.recordedSelector?.packageName ?: node.recordedTextSource?.packageName ?: node.recordedOcr?.packageName
        is InputNode -> node.recordedField?.packageName
        else -> null
    } ?: fallback

    internal fun configureRecovery(node: FlowNode, action: RecoveryAction, attempts: Int?) {
        val graph = state.value.graph
        val next = graph.configureRecovery(node, pkgForRecovery(node, graph.findStartNode()?.appPackageName.orEmpty()), action, attempts)
        if (next == graph) return
        pushUndo()
        _state.update { it.copy(graph = next, isDirty = true) }
    }

    fun loadFlow(flowId: String) {
        val graph = repository.load(flowId) ?: return
        _state.update { it.copy(graph = graph, isDirty = false, viewportAdjusted = false) }
    }

    fun createNewFlow(name: String) {
        val startNode = StartNode(
            position = NodePosition(300f, 200f),
            label = "Start"
        )
        val graph = FlowGraph(
            name = name,
            nodes = listOf(startNode)
        )
        _state.update { it.copy(graph = graph, isDirty = true, viewportAdjusted = false) }
    }

    // ─── Save ────────────────────────────────────────────────────────────

    fun saveFlow() {
        val graph = _state.value.graph
        val pkg = graph.findStartNode()?.appPackageName
        val named = if (recordingDraft && graph.name == "Untitled Flow" && !pkg.isNullOrBlank()) {
            val appName = getApplication<Application>().packageManager.flowAppLabel(pkg)
            val action = graph.nodes.firstOrNull { it !is StartNode }?.label
            graph.copy(name = listOfNotNull(appName, action).joinToString(" · ").take(80))
        } else graph
        val saved = repository.save(named)
        _state.update { it.copy(graph = saved, isDirty = false) }
    }

    // ─── Node Operations ─────────────────────────────────────────────────

    fun addNode(type: FlowNodeType, position: NodePosition = NodePosition(400f, 400f)) {
        // Bug #14 fix: Prevent adding multiple Start nodes
        if (type == FlowNodeType.START) {
            val existingStart = _state.value.graph.findStartNode()
            if (existingStart != null) {
                Log.w(TAG, "Graph already has a Start node — cannot add another")
                android.widget.Toast.makeText(
                    getApplication<android.app.Application>(),
                    "Flow already has a Start node",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                return
            }
        }
        val node: FlowNode = when (type) {
            FlowNodeType.START -> StartNode(position = position)
            FlowNodeType.GESTURE -> GestureNode(position = position)
            FlowNodeType.VISUAL_TRIGGER -> VisualTriggerNode(position = position)
            FlowNodeType.SCREEN_ML -> ScreenMLNode(position = position)
            FlowNodeType.DELAY -> DelayNode(position = position)
            FlowNodeType.LAUNCH_APP -> LaunchAppNode(position = position)
            FlowNodeType.REPEAT -> RepeatNode(position = position)
            FlowNodeType.CLIPBOARD -> ClipboardNode(position = position)
            FlowNodeType.INPUT -> InputNode(position = position)
        }
        if (state.value.selectingRecordedNode) {
            if (pickLiveTarget && (node is ScreenMLNode || node is VisualTriggerNode)) {
                nodeChoice?.complete(node)
            } else _state.update { it.copy(recordedNodeDraft = node) }
            return
        }
        pushUndo()
        _state.update { state ->
            state.copy(
                graph = state.graph.withNode(node),
                selectedNodeId = node.id,
                selectedEdgeId = null,
                showEdgeConfig = false,
                isConnecting = false,
                connectFromNodeId = null,
                connectFromFailurePort = false,
                dragConnectionEndpoint = null,
                showNodePalette = false,
                showNodeConfig = true,
                isDirty = true
            )
        }
    }

    fun deleteNode(nodeId: String) {
        pushUndo()
        _state.update { state ->
            state.copy(
                graph = state.graph.withoutNode(nodeId),
                selectedNodeId = null,
                showNodeConfig = false,
                isDirty = true
            )
        }
    }

    /**
     * Bug #9 fix: Call this at drag START (not on every move) to push undo once.
     */
    fun onDragStart(nodeId: String) {
        _state.update { it.copy(viewportAdjusted = true) }
        pushUndo()
    }

    fun updateNodePosition(nodeId: String, newPosition: NodePosition) {
        _state.update { state ->
            val node = state.graph.nodeById(nodeId) ?: return@update state
            val updatedNode = updateNodePosField(node, newPosition)
            state.copy(graph = state.graph.withNode(updatedNode), isDirty = true)
        }
    }

    fun selectNode(nodeId: String?) {
        _state.update {
            it.copy(
                selectedNodeId = nodeId,
                selectedEdgeId = null,
                showNodeConfig = nodeId != null,
                showEdgeConfig = false,
                showNodePalette = false
            )
        }
    }

    fun updateNode(node: FlowNode) {
        if (state.value.recordedNodeDraft?.id == node.id) {
            _state.update { it.copy(recordedNodeDraft = node) }
            return
        }
        pushUndo()
        _state.update { state ->
            state.copy(graph = state.graph.withNode(node), isDirty = true)
        }
    }

    // ─── Edge Operations ─────────────────────────────────────────────────

    fun startConnection(fromNodeId: String) {
        _state.update { it.copy(isConnecting = true, connectFromNodeId = fromNodeId, connectFromFailurePort = false, dragConnectionEndpoint = null) }
    }

    fun startFailureConnection(fromNodeId: String) {
        _state.update { it.copy(isConnecting = true, connectFromNodeId = fromNodeId, connectFromFailurePort = true, dragConnectionEndpoint = null) }
    }

    fun updateDragEndpoint(canvasPos: Offset?) {
        _state.update { it.copy(dragConnectionEndpoint = canvasPos) }
    }

    fun completeConnection(toNodeId: String) {
        val currentState = _state.value
        val fromId = currentState.connectFromNodeId ?: return
        val isFailure = currentState.connectFromFailurePort

        // Bug #8 fix: Prevent self-connections (infinite execution loop)
        if (fromId == toNodeId) {
            Log.w(TAG, "Self-connection not allowed — would cause infinite loop")
            cancelConnection()
            return
        }

        // Prevent duplicate edges
        val existingEdge = currentState.graph.edges.find {
            it.fromNodeId == fromId && it.toNodeId == toNodeId
        }
        if (existingEdge != null) {
            cancelConnection()
            return
        }

        // Only one failure edge per node
        if (isFailure) {
            val existingFailure = currentState.graph.failureEdge(fromId)
            if (existingFailure != null) {
                Log.w(TAG, "Node $fromId already has a failure edge, replacing it")
                pushUndo()
                val cleaned = currentState.graph.withoutEdge(existingFailure.id)
                val edge = FlowEdge(
                    fromNodeId = fromId,
                    toNodeId = toNodeId,
                    isFailurePath = true
                )
                _state.update {
                    it.copy(
                        graph = cleaned.withEdge(edge),
                        isConnecting = false,
                        connectFromNodeId = null,
                        connectFromFailurePort = false,
                        dragConnectionEndpoint = null,
                        isDirty = true
                    )
                }
                return
            }
        }

        pushUndo()
        val edge = FlowEdge(
            fromNodeId = fromId,
            toNodeId = toNodeId,
            isFailurePath = isFailure
        )
        _state.update { state ->
            state.copy(
                graph = state.graph.withEdge(edge),
                isConnecting = false,
                connectFromNodeId = null,
                connectFromFailurePort = false,
                dragConnectionEndpoint = null,
                isDirty = true
            )
        }
    }

    fun cancelConnection() {
        _state.update { it.copy(isConnecting = false, connectFromNodeId = null, connectFromFailurePort = false, dragConnectionEndpoint = null) }
    }

    fun selectEdge(edgeId: String?) {
        _state.update {
            it.copy(
                selectedEdgeId = edgeId,
                selectedNodeId = null,
                showEdgeConfig = edgeId != null,
                showNodeConfig = false,
                showNodePalette = false
            )
        }
    }

    fun updateEdge(edge: FlowEdge) {
        pushUndo()
        _state.update { state ->
            state.copy(graph = state.graph.withEdge(edge), isDirty = true)
        }
    }

    fun deleteEdge(edgeId: String) {
        pushUndo()
        _state.update { state ->
            state.copy(
                graph = state.graph.withoutEdge(edgeId),
                selectedEdgeId = null,
                showEdgeConfig = false,
                isDirty = true
            )
        }
    }

    // ─── Canvas ──────────────────────────────────────────────────────────

    fun updateCanvasTransform(offset: Offset, zoom: Float) {
        _state.update { it.copy(canvasOffset = offset, canvasZoom = zoom, viewportAdjusted = true) }
    }

    internal fun frameCanvas(graphId: String, offset: Offset, zoom: Float) {
        // A pending automatic fit must never override a newer pan, zoom or minimap jump.
        _state.update {
            if (it.viewportAdjusted || it.graph.id != graphId) it
            else it.copy(canvasOffset = offset, canvasZoom = zoom)
        }
    }

    fun toggleNodePalette() {
        _state.update {
            val willShow = !it.showNodePalette
            it.copy(
                showNodePalette = willShow,
                showNodeConfig = if (willShow) false else it.showNodeConfig,
                showEdgeConfig = if (willShow) false else it.showEdgeConfig
            )
        }
    }

    fun dismissNodeConfig() {
        _state.update { it.copy(showNodeConfig = false) }
    }

    fun finishNodeConfig(nodeId: String) {
        if (FlowOverlaySession.finish(nodeId, ::saveOverlayResult)) dismissNodeConfig()
    }

    fun dismissEdgeConfig() {
        _state.update { it.copy(showEdgeConfig = false) }
    }

    fun renameFlow(newName: String) {
        _state.update { it.copy(graph = it.graph.copy(name = newName), isDirty = true) }
    }

    // ─── Execution ───────────────────────────────────────────────────────

    fun validateFlow(): List<String> = state.value.graph.validationErrors()

    fun executeFlow(resultCode: Int? = null, resultData: android.content.Intent? = null) {
        // Validate first
        val errors = validateFlow()
        if (errors.isNotEmpty()) {
            _validationErrors.value = errors
            return
        }

        saveFlow()
        
        val context = getApplication<android.app.Application>()
        val flowId = _state.value.graph.id

        // Check if any reachable node in the flow needs MediaProjection (screen capture)
        // Only nodes connected to the StartNode via edges are considered
        val needsMediaProjection = _state.value.graph.reachableNodes().any {
            it is VisualTriggerNode || (it is ScreenMLNode && it.needsMediaProjection())
        }

        if (!needsMediaProjection || (resultCode != null && resultData != null)) {
            FlowExecutionService.start(context, flowId, resultCode, resultData)
        } else {
            // Needs MP but no consent yet → go via FlowMediaProjectionActivity to get consent
            val runIntent = android.content.Intent(context, com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity::class.java).apply {
                action = com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.ACTION_RUN_FLOW
                putExtra(com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.EXTRA_FLOW_ID, flowId)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(runIntent)
        }
    }

    fun stopExecution() {
        val context = getApplication<android.app.Application>()
        FlowExecutionService.stop(context, state.value.graph.id)
    }

    // ─── Flow Mode Overlay Handling ─────────────────────────────────────

    private fun handleOverlayResult(nodeId: String, action: String, json: String, intent: android.content.Intent) {
        val isChoice = state.value.recordedNodeDraft?.id == nodeId
        if (action == FlowOverlayContract.ACTION_FLOW_VISION_DONE) repository.retainVisionAssets(json)
        if (!isChoice) pushUndo()
        _state.update { state ->
            val draft = state.recordedNodeDraft?.takeIf { it.id == nodeId }
            val node = draft ?: state.graph.nodeById(nodeId) ?: return@update state
            val updatedNode = when (action) {
                com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_GESTURE_DONE -> {
                    var updated = (node as? GestureNode)?.copy(recordedActionsJson = json) ?: node
                    if (updated is GestureNode) {
                        try {
                            val actions = kotlinx.serialization.json.Json.decodeFromString<List<com.autonion.automationcompanion.features.gesture_recording_playback.models.Action>>(json)
                            val firstAction = actions.firstOrNull { it.points.isNotEmpty() }
                            if (actions.isEmpty()) {
                                updated = updated.copy(recordedActionsJson = "")
                            } else if (firstAction != null) {
                                val pt = firstAction.points.first()
                                val newGestureType = when (firstAction.type) {
                                    com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType.CLICK -> GestureType.TAP
                                    com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType.LONG_CLICK -> GestureType.LONG_PRESS
                                    com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType.SWIPE -> GestureType.SWIPE
                                    else -> GestureType.TAP
                                }
                                val swipeEndX = if (firstAction.type == com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType.SWIPE) firstAction.points.lastOrNull()?.x else null
                                val swipeEndY = if (firstAction.type == com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType.SWIPE) firstAction.points.lastOrNull()?.y else null
                                
                                updated = updated.copy(
                                    recordedSwipe = null,
                                    coordinateSource = CoordinateSource.Static(pt.x, pt.y),
                                    gestureType = newGestureType,
                                    durationMs = firstAction.duration,
                                    swipeEndX = swipeEndX,
                                    swipeEndY = swipeEndY
                                )
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed parsing gesture JSON for fallback updates", e)
                        }
                    }
                    updated
                }
                com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_VISION_DONE -> {
                    // The full preset already owns its screenshot and region templates.
                    (node as? VisualTriggerNode)?.copy(visionPresetJson = json, templateImagePath = "", recordedImage = null,
                        assistedPackage = node.assistedPackage ?: node.recordedImage?.packageName) ?: node
                }
                com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.ACTION_FLOW_ML_DONE -> {
                    val imgPath = intent.getStringExtra(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.EXTRA_RESULT_IMAGE_PATH) ?: ""
                    // Read which tab (Elements/Text/A11yOnly) was active in the Screen ML editor
                    val editorMode = intent.getStringExtra(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.EXTRA_RESULT_ML_MODE)
                    val mlMode = when (editorMode) {
                        "TEXT" -> ScreenMLMode.OCR
                        "A11Y_ONLY" -> ScreenMLMode.UI_ATTRIBUTE
                        else -> ScreenMLMode.OBJECT_DETECTION
                    }
                    (node as? ScreenMLNode)?.copy(
                        automationStepsJson = json,
                        captureImagePath = imgPath,
                        mode = mlMode
                    ) ?: node
                }
                else -> node
            }
            if (draft != null) return@update state.copy(recordedNodeDraft = updatedNode)
            val newGraph = state.graph.withNode(updatedNode)
            state.copy(graph = newGraph, isDirty = true)
        }
        if (!isChoice) saveFlow()
    }

    fun launchOverlayForNode(node: FlowNode, taskId: Int? = null) {
        val app = getApplication<Application>()
        
        when (node) {
            is GestureNode -> {
                val intent = android.content.Intent()
                intent.setClass(app, com.autonion.automationcompanion.features.gesture_recording_playback.overlay.OverlayService::class.java)
                intent.action = "com.autonion.ACTION_START_OVERLAY"
                intent.putExtra(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.EXTRA_FLOW_MODE, true)
                intent.putExtra(com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract.EXTRA_FLOW_NODE_ID, node.id)
                taskId?.let { intent.putExtra(FlowOverlayContract.EXTRA_EDITOR_TASK, it) }
                if (node.recordedActionsJson.isNotEmpty()) {
                    intent.putExtra("EXTRA_FLOW_GESTURE_JSON", node.recordedActionsJson)
                } else {
                    intent.putExtra("EXTRA_CLEAR_ON_START", true)
                }
                app.startService(intent)
                
                val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                    addCategory(android.content.Intent.CATEGORY_HOME)
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                }
                app.startActivity(homeIntent)
            }
            is VisualTriggerNode -> {
                val intent = android.content.Intent(app, com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity::class.java).apply {
                    action = com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.ACTION_START_VISUAL_OVERLAY
                    putExtra(com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.EXTRA_NODE_ID, node.id)
                    if (node.visionPresetJson.isNotEmpty()) {
                        putExtra("EXTRA_FLOW_VISION_JSON", node.visionPresetJson)
                    } else {
                        putExtra("EXTRA_CLEAR_ON_START", true)
                    }
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                }
                app.startActivity(intent)
            }
            is ScreenMLNode -> {
                val intent = android.content.Intent(app, com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity::class.java).apply {
                    action = com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.ACTION_START_SCREEN_ML
                    putExtra(com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity.EXTRA_NODE_ID, node.id)
                    putExtra(FlowOverlayContract.EXTRA_FLOW_NODE_MODE, node.mode.name)
                    if (node.automationStepsJson.isNotEmpty()) {
                        putExtra("EXTRA_FLOW_ML_JSON", node.automationStepsJson)
                    } else {
                        putExtra("EXTRA_CLEAR_ON_START", true)
                    }
                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                }
                app.startActivity(intent)
            }
            else -> return
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────

    private fun updateNodePosField(node: FlowNode, pos: NodePosition) = node.atPosition(pos)
}

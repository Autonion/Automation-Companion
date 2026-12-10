package com.autonion.automationcompanion.features.flow_automation.engine

import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.flow_automation.engine.executors.*
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "FlowExecutionEngine"
private val DBG_CATEGORY = LogCategory.FLOW_BUILDER

/**
 * State emitted during flow execution for UI updates.
 */
sealed class FlowExecutionState {
    object Idle : FlowExecutionState()
    data class Running(val currentNodeId: String, val currentNodeLabel: String) : FlowExecutionState()
    data class NodeCompleted(val nodeId: String) : FlowExecutionState()
    data class Error(val nodeId: String?, val message: String) : FlowExecutionState()
    object Completed : FlowExecutionState()
    object Stopped : FlowExecutionState()
}

/**
 * Core graph-traversal execution engine.
 *
 * Walks the directed graph from the StartNode, executing each node via its
 * [NodeExecutor] and following edges based on [EdgeConditionEvaluator].
 */
class FlowExecutionEngine(
    private val appContext: Context,
    private val screenCaptureProvider: ScreenCaptureProvider? = null
) {

    private val _state = MutableStateFlow<FlowExecutionState>(FlowExecutionState.Idle)
    val state: StateFlow<FlowExecutionState> = _state.asStateFlow()

    private var executionJob: Job? = null
    @Volatile
    private var isPaused = false

    // Executor registry — wire real implementations when ScreenCaptureProvider is available
    private val executors = mapOf<FlowNodeType, NodeExecutor>(
        FlowNodeType.START to StartNodeExecutor(appContext),
        FlowNodeType.GESTURE to GestureNodeExecutor(),
        FlowNodeType.VISUAL_TRIGGER to VisualTriggerNodeExecutor(screenCaptureProvider),
        FlowNodeType.SCREEN_ML to ScreenMLNodeExecutor(appContext, screenCaptureProvider),
        FlowNodeType.DELAY to DelayNodeExecutor(),
        FlowNodeType.LAUNCH_APP to LaunchAppNodeExecutor(appContext),
        FlowNodeType.REPEAT to RepeatNodeExecutor(),
        FlowNodeType.CLIPBOARD to ClipboardExecutor(appContext),
        FlowNodeType.INPUT to InputExecutor()
    )

    /**
     * Execute the given flow graph in a coroutine scope.
     */
    fun execute(graph: FlowGraph, scope: CoroutineScope) {
        if (executionJob?.isActive == true) {
            Log.w(TAG, "Flow already executing — stop first before starting a new one")
            DebugLogger.warning(appContext, DBG_CATEGORY, "Flow Already Running", "Attempted to start a new flow while one is already executing", TAG)
            return
        }

        val flowContext = FlowContext(graph)
        prefillClipboardReadNodes(graph, flowContext)
        isPaused = false

        executionJob = scope.launch(Dispatchers.Default) {
            try {
                executeGraph(graph, flowContext)
            } catch (e: CancellationException) {
                Log.d(TAG, "Flow execution cancelled")
                DebugLogger.info(appContext, DBG_CATEGORY, "Flow Cancelled", "Flow execution was cancelled by user", TAG)
                if (executionJob === currentCoroutineContext()[Job]) _state.value = FlowExecutionState.Stopped
            } catch (e: Exception) {
                Log.e(TAG, "Flow execution error: ${e.message}", e)
                DebugLogger.error(appContext, DBG_CATEGORY, "Flow Error", "Execution error: ${e.message}", TAG)
                _state.value = FlowExecutionState.Error(null, e.message ?: "Unknown error")
            }
        }
    }

    private fun prefillClipboardReadNodes(graph: FlowGraph, flowContext: FlowContext) {
        val readNodes = graph.nodes
            .filterIsInstance<ClipboardNode>()
            .filter { it.operation == ClipboardOperation.READ && !it.requireCurrentText }

        if (readNodes.isEmpty()) return

        try {
            val clipboardManager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (clipboardManager == null) {
                Log.w(TAG, "ClipboardManager not available for start-of-flow prefill")
                return
            }

            val clipData = clipboardManager.primaryClip
            val text = if (clipData != null && clipData.itemCount > 0) {
                clipData.getItemAt(0).coerceToText(appContext)?.toString() ?: ""
            } else {
                ""
            }

            readNodes.forEach { node ->
                flowContext.put(node.contextKey, text)
            }
            Log.d(TAG, "Prefilled clipboard context for ${readNodes.size} read node(s)")
        } catch (e: Exception) {
            Log.w(TAG, "Could not prefill clipboard context before flow launch: ${e.message}")
        }
    }

    private suspend fun executeGraph(graph: FlowGraph, flowContext: FlowContext) {
        val startNode = graph.findStartNode()
        if (startNode == null) {
            _state.value = FlowExecutionState.Error(null, "No Start node found in flow")
            DebugLogger.error(appContext, DBG_CATEGORY, "No Start Node", "Flow has no Start node — cannot execute", TAG)
            return
        }

        DebugLogger.info(appContext, DBG_CATEGORY, "Flow Started", "Starting flow '${graph.name}' with ${graph.nodes.size} nodes", TAG)
        val traversal = FlowGraphTraversal(graph, flowContext,
            executeNode = { node -> executeNode(node, flowContext) },
            onRetry = { node, attempt, limit ->
                DebugLogger.info(appContext, DBG_CATEGORY, "Node Retry", "Retrying '${node.label}' ($attempt/$limit)", TAG)
            },
            onIteration = { node, iteration ->
                DebugLogger.info(appContext, DBG_CATEGORY, "Repeat Iteration", "'${node.label}' iteration $iteration", TAG)
            }
        )
        val outcome = traversal.run(startNode)
        currentCoroutineContext().ensureActive()
        _state.value = outcome
        if (outcome == FlowExecutionState.Completed) {
            DebugLogger.success(appContext, DBG_CATEGORY, "Flow Completed", "Flow '${graph.name}' finished successfully", TAG)
        }
    }

    private suspend fun executeNode(node: FlowNode, context: FlowContext): NodeResult {
        while (isPaused) delay(200)
        currentCoroutineContext().ensureActive()
        _state.value = FlowExecutionState.Running(node.id, node.label)
        val executor = executors.getValue(node.nodeType)
        val result = try {
            // A recorded condition can require another protected-window check and a fresh frame per attempt.
            val recoveryMs = (node.missingTargetCondition?.attempts ?: 0) * 7_000L
            val timeout = node.timeoutMs.coerceAtMost(Long.MAX_VALUE - recoveryMs) + recoveryMs
            withTimeoutOrNull(timeout) { executor.execute(node, context) }
                ?: NodeResult.Failure("Timed out after ${timeout}ms", allowRecovery = node !is VisualTriggerNode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTapRunner.MissingTarget) {
            context.graph?.missKey(node)?.let { NodeResult.NoImageMatch(it) } ?: NodeResult.Failure(e.message.orEmpty())
        } catch (e: Exception) {
            NodeResult.Failure(e.message ?: "Could not execute ${node.label}")
        }
        currentCoroutineContext().ensureActive()
        when (result) {
            is NodeResult.Failure ->
                DebugLogger.error(appContext, DBG_CATEGORY, "Node Failed", "'${node.label}' failed: ${result.reason}", TAG)
            else -> {
                _state.value = FlowExecutionState.NodeCompleted(node.id)
                val detail = if (result is NodeResult.NoImageMatch) "found no image match" else "completed successfully"
                DebugLogger.success(appContext, DBG_CATEGORY, "Node Completed", "'${node.label}' $detail", TAG)
            }
        }
        return result
    }

    fun pause() {
        isPaused = true
        Log.d(TAG, "Flow paused")
        DebugLogger.info(appContext, DBG_CATEGORY, "Flow Paused", "Flow execution paused by user", TAG)
    }

    fun resume() {
        isPaused = false
        Log.d(TAG, "Flow resumed")
        DebugLogger.info(appContext, DBG_CATEGORY, "Flow Resumed", "Flow execution resumed", TAG)
    }

    fun stop() {
        executionJob?.cancel()
        executionJob = null
        isPaused = false
        _state.value = FlowExecutionState.Stopped
        Log.d(TAG, "Flow stopped")
        DebugLogger.info(appContext, DBG_CATEGORY, "Flow Stopped", "Flow execution stopped", TAG)
    }

    fun isRunning(): Boolean = executionJob?.isActive == true
}

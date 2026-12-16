package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

/** The swipe and the following scan share one interval. Only the recheck sees this clock. */
internal class RetryInterval(private val intervalMs: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RetryInterval>
    private val start = TimeSource.Monotonic.markNow()
    fun remainingMs(): Long = (intervalMs - start.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L)
}

/** A single walk uses the same outcome and edge rules inside and outside Repeat. */
internal class FlowGraphTraversal(
    private val graph: FlowGraph,
    private val context: FlowContext,
    private val executeNode: suspend (FlowNode) -> NodeResult,
    private val onRetry: (FlowNode, Int, Int) -> Unit = { _, _, _ -> },
    private val onIteration: (RepeatNode, Long) -> Unit = { _, _ -> }
) {
    private class RepeatPass(val node: RepeatNode, val entry: FlowNode, val entryEdge: FlowEdge) {
        val visited = mutableSetOf(node.id)
        var iteration = 1L
        var startedNs = System.nanoTime()
    }

    suspend fun run(start: FlowNode): FlowExecutionState {
        var current: FlowNode? = start
        var pass: RepeatPass? = null
        var recovering: String? = null
        var interval: RetryInterval? = null
        var attempts = 0L
        while (current != null) {
            currentCoroutineContext().ensureActive()
            val node = current
            if (recovering == null) pass?.visited?.add(node.id)
            val edges = graph.outgoingEdges(node.id)
            val clock = interval
            val result = if (clock != null && node.id == recovering) {
                withContext(clock) { executeWithRetries(node, edges) }
            } else executeWithRetries(node, edges)
            if (result is NodeResult.Failure && (!result.allowRecovery || node.isRecordedInteraction())) {
                return FlowExecutionState.Error(node.id, "${node.executionLabel}: ${result.reason}")
            }
            if (node.conditionTarget != null || node is VisualTriggerNode || node.isRecordedInteraction()) {
                when (result) {
                    NodeResult.Success -> graph.missKey(node)?.let { context.put("${it}_found", true) }
                    is NodeResult.NoImageMatch -> context.put("${result.contextKey}_found", false)
                    else -> Unit
                }
            }
            val edge = when (result) {
                NodeResult.Success -> EdgeConditionEvaluator.resolveNextEdge(edges, context)
                is NodeResult.NoImageMatch -> noMatchEdge(edges, result.contextKey)
                // An explicit miss handler must never run on a blocked or failed scan.
                is NodeResult.Failure -> graph.failureEdge(node.id)?.takeUnless { it.condition is EdgeCondition.IfNotImageFound }
                    ?: return FlowExecutionState.Error(node.id, result.reason)
            }

            if (edge == null && result is NodeResult.NoImageMatch &&
                (node.isRecordedInteraction() || node is VisualTriggerNode && node.visionPresetJson.isNotBlank())) {
                return FlowExecutionState.Error(node.id, "${node.executionLabel}: The selected target is missing.")
            }
            if (edge?.condition is EdgeCondition.StopExecution) return FlowExecutionState.Completed
            if (edge != null) EdgeConditionEvaluator.applyEdgeDelay(edge)
            current = edge?.let { graph.nodeById(it.toNodeId) }

            if (result is NodeResult.NoImageMatch && (edge?.isFailurePath == true || edge?.condition is EdgeCondition.IfNotImageFound) &&
                current is RepeatNode && graph.recoveryReturn(current, node.id) != null) {
                if (current.repeatCount < 0 || current.repeatCount != 0 && attempts >= current.repeatCount) {
                    val exhausted = graph.failureEdge(current.id)?.let { graph.nodeById(it.toNodeId) } as? GestureNode
                    if (current.repeatCount > 0 && exhausted?.recordedBackPackage != null) {
                        val back = executeNode(exhausted)
                        return if (back == NodeResult.Success) FlowExecutionState.Completed
                        else FlowExecutionState.Error(exhausted.id, (back as? NodeResult.Failure)?.reason ?: "Back did not complete.")
                    }
                    val retries = if (attempts == 1L) "1 retry" else "$attempts retries"
                    return FlowExecutionState.Error(node.id, "${node.executionLabel}: Target missing after $retries.")
                }
                if (attempts > 0) delay(interval?.remainingMs() ?: current.delayBetweenMs)
                interval = if (current.fixedInterval && current.delayBetweenMs > 0) RetryInterval(current.delayBetweenMs) else null
                recovering = node.id
                onIteration(current, ++attempts)
            } else if (result is NodeResult.NoImageMatch && edge?.isFailurePath == true &&
                current != null && graph.recoveryReturn(current, node.id) != null) {
                recovering = node.id
            } else if (node.id == recovering) {
                recovering = null
                interval = null
                attempts = 0
            }
            if (recovering != null) continue
            if (pass == null) {
                // Repeat owns its downstream chain. As in saved flows, Repeat nodes within
                // that chain are traversed as ordinary nodes.
                if (node is RepeatNode && edge != null && current != null && result == NodeResult.Success) {
                    if (node.repeatCount < 0) return FlowExecutionState.Error(node.id, "Invalid repeat count")
                    pass = RepeatPass(node, current, edge)
                    onIteration(node, pass.iteration)
                }
            } else if (current == null || current.id in pass.visited) {
                if (pass.node.repeatCount != 0 && pass.iteration >= pass.node.repeatCount) break
                val elapsedMs = (System.nanoTime() - pass.startedNs) / 1_000_000L
                delay(pass.node.pauseAfter(elapsedMs))
                EdgeConditionEvaluator.applyEdgeDelay(pass.entryEdge)
                pass.startedNs = System.nanoTime()
                pass.iteration++
                pass.visited.clear()
                pass.visited.add(pass.node.id)
                current = pass.entry
                onIteration(pass.node, pass.iteration)
            }
        }
        return FlowExecutionState.Completed
    }

    private suspend fun executeWithRetries(node: FlowNode, edges: List<FlowEdge>): NodeResult {
        val retry = edges.firstNotNullOfOrNull { it.condition as? EdgeCondition.Retry }
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val result = executeNode(node)
            if (result is NodeResult.Failure && !result.allowRecovery || node.isRecordedInteraction() || result == NodeResult.Success || retry == null || retries >= retry.maxAttempts) return result
            retries++
            onRetry(node, retries, retry.maxAttempts)
            delay(retry.delayMs)
        }
    }

    private fun noMatchEdge(edges: List<FlowEdge>, key: String): FlowEdge? {
        // A plain success edge can perform a gesture using match coordinates. Only
        // select an explicit miss handler, a legacy failure port, or a fallback.
        return edges.firstOrNull { !it.isFailurePath && it.condition == EdgeCondition.IfNotImageFound(key) }
            ?: edges.firstOrNull { it.isFailurePath }
            ?: edges.firstOrNull { it.condition is EdgeCondition.Else }
            ?: edges.firstOrNull { it.condition is EdgeCondition.StopExecution }
    }
}

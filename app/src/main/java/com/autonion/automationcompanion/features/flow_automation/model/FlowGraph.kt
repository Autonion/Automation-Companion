package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedMessage
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSelector
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Complete flow graph — the top-level serializable container.
 *
 * A flow is a directed graph of [FlowNode]s connected by [FlowEdge]s.
 * It is serialized to JSON for persistence and supports schema versioning
 * for future migration.
 */
@Serializable
data class FlowGraph(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val version: Int = 1,
    val nodes: List<FlowNode> = emptyList(),
    val edges: List<FlowEdge> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    /** Find the single Start node, or null if missing. */
    fun findStartNode(): StartNode? = nodes.filterIsInstance<StartNode>().firstOrNull()

    /** Get a node by its ID. */
    fun nodeById(id: String): FlowNode? = nodes.firstOrNull { it.id == id }

    /** Get an edge by its ID. */
    fun edgeById(id: String): FlowEdge? = edges.firstOrNull { it.id == id }

    /** Get all edges originating from a given node. */
    fun outgoingEdges(nodeId: String): List<FlowEdge> =
        edges.filter { it.fromNodeId == nodeId }

    internal fun missKey(node: FlowNode) = outgoingEdges(node.id).firstNotNullOfOrNull {
        (it.condition as? EdgeCondition.IfNotImageFound)?.contextKey
    } ?: if (failureEdge(node.id) != null || outgoingEdges(node.id).any { it.condition is EdgeCondition.IfImageFound }) resultKey(node) else null

    private fun FlowEdge.isContinuation() = !isFailurePath && (condition == null ||
        condition is EdgeCondition.Always || condition is EdgeCondition.WaitSeconds)

    internal fun hasOpenSuccessPort(id: String) = outgoingEdges(id).none { it.isContinuation() || it.condition is EdgeCondition.Else || it.condition is EdgeCondition.StopExecution }

    /** A miss branch can use an ordinary Repeat whose body explicitly reconnects to the check. */
    internal fun recoveryReturn(repeat: FlowNode, checkId: String): FlowEdge? {
        val seen = mutableSetOf(repeat.id)
        var cursor: FlowNode = repeat
        while (true) {
            val edge = successEdge(cursor) ?: return null
            val next = nodeById(edge.toNodeId) ?: return null
            if (next.id == checkId) return edge
            if (!seen.add(next.id) || next !is GestureNode && next !is DelayNode) return null
            cursor = next
        }
    }

    private fun resultKey(target: FlowNode) = when (target) {
        is VisualTriggerNode -> target.outputContextKey
        is ScreenMLNode -> target.outputContextKey
        is ClipboardNode -> target.contextKey
        else -> target.id
    }

    internal fun addRecovery(target: FlowNode, pkg: String, action: MissingTargetAction, attempts: Int? = null): FlowGraph {
        val body = if (action == MissingTargetAction.WAIT) DelayNode(label = "Wait", delayMs = 1000)
            else GestureNode(label = "Swipe up", gestureType = GestureType.SWIPE, recordedSwipe = RecordedSwipe(pkg, "up"))
        return addBranch(target, AssistedBranch(body, recheck = true, attempts = attempts))
    }

    internal fun addBranch(target: FlowNode, branch: AssistedBranch): FlowGraph {
        require(nodeById(target.id) == target) { "The source step changed." }
        val key = resultKey(target)
        if (branch.whenResult !in setOf(BranchWhen.MISSING, BranchWhen.FOUND)) {
            require(target is ScreenMLNode && (target.recordedTextSource != null || target.mode == ScreenMLMode.OCR) ||
                target is ClipboardNode && target.operation == ClipboardOperation.READ) { "Choose a step that produces text for this condition." }
        }
        val condition = when (branch.whenResult) {
            BranchWhen.MISSING -> null
            BranchWhen.FOUND -> EdgeCondition.IfImageFound(key)
            BranchWhen.CONTAINS -> EdgeCondition.IfTextContains(key, branch.value)
            BranchWhen.EQUALS -> EdgeCondition.IfContextEquals(key, branch.value)
            BranchWhen.NOT_CONTAINS -> EdgeCondition.IfNotTextContains(key, branch.value)
            BranchWhen.NOT_EQUALS -> EdgeCondition.IfNotContextEquals(key, branch.value)
        }
        val missing = branch.whenResult == BranchWhen.MISSING
        val outgoing = outgoingEdges(target.id)
        require(if (missing) outgoing.none { it.isFailurePath || it.condition is EdgeCondition.IfNotImageFound }
            else outgoing.none { !it.isFailurePath && it.condition == condition }) { "This branch already exists. Edit its connection on the canvas." }
        val pos = target.position.copy(x = target.position.x + 420f)
        val repeat = branch.attempts?.let {
            require(it > 0 && missing && branch.recheck)
            RepeatNode(label = "Repeat if missing", repeatCount = it, delayBetweenMs = 0, position = pos)
        }
        val dest = branch.destination
        val bodyPos = if (repeat == null) pos else pos.copy(y = pos.y + 175f)
        val body = dest.atPosition(bodyPos)
        val first = FlowEdge(fromNodeId = target.id, toNodeId = repeat?.id ?: body.id, condition = condition, isFailurePath = missing)
        // Evaluate the approved conditional route before any existing unconditional continuation.
        var graph = withNode(body).copy(edges = listOf(first) + edges)
        if (repeat != null) graph = graph.withNode(repeat).withEdge(FlowEdge(fromNodeId = repeat.id, toNodeId = body.id))
        if (branch.recheck) graph = graph.withEdge(FlowEdge(fromNodeId = body.id, toNodeId = target.id))
        return graph
    }

    /** Get the failure edge for a node, if any. */
    fun failureEdge(nodeId: String): FlowEdge? =
        edges.firstOrNull { it.fromNodeId == nodeId && it.isFailurePath }

    private fun successEdge(node: FlowNode) = outgoingEdges(node.id).singleOrNull { it.isContinuation() }

    private fun next(node: FlowNode) = successEdge(node)?.let { nodeById(it.toNodeId) }

    internal fun incomingSteps(id: String): List<FlowEdge> {
        val returns = outgoingEdges(id).filter { it.isFailurePath || it.condition is EdgeCondition.IfNotImageFound }.mapNotNull {
            nodeById(it.toNodeId)?.let { repeat -> recoveryReturn(repeat, id) }
        }
        return edges.filter { it.toNodeId == id && it !in returns }
    }

    internal fun searchFieldAfter(opener: ScreenMLNode): RecordedSelector? {
        val target = opener.recordedSelector ?: return null
        if (opener.recordedSearchQuery != null || opener.recordedMessage != null ||
            !target.title.equals("Search", ignoreCase = true)) return null
        val successor = next(opener)
        if (successor is InputNode && successor.submitAfterInput) return successor.recordedField?.takeIf { it.packageName == target.packageName }
        val query = successor as? ScreenMLNode ?: return null
        return query.recordedSelector?.takeIf { query.recordedSearchQuery != null && it.packageName == target.packageName }
    }

    /** Only an unambiguous recorded text step can establish that a chat tap has already reached its destination. */
    internal fun messageAfterChat(row: ScreenMLNode): RecordedMessage? {
        val selector = row.recordedSelector ?: return null
        val name = selector.chatRowName ?: return null
        val successor = next(row)
        val entry = (if (successor is RepeatNode) next(successor) else successor) as? ScreenMLNode ?: return null
        return entry.recordedMessage?.takeIf {
            !it.send && it.field == entry.recordedSelector && it.field.packageName == selector.packageName && it.title.label == name
        }
    }

    /**
     * Return all nodes reachable from the StartNode by following directed edges (BFS).
     * Disconnected / island nodes that have no edge path from Start are excluded.
     */
    fun reachableNodes(): List<FlowNode> {
        val start = findStartNode() ?: return emptyList()
        val visited = mutableSetOf(start.id)
        val queue = ArrayDeque<String>()
        queue.add(start.id)

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (edge in edges.filter { it.fromNodeId == current }) {
                if (visited.add(edge.toNodeId)) {
                    queue.add(edge.toNodeId)
                }
            }
        }

        return nodes.filter { it.id in visited }
    }

    /** Full-display capture is needed when automation can leave the initially shared app. */
    fun requiresFullDisplayCapture(): Boolean {
        val reachable = reachableNodes()
        val switchesApps = reachable.any { it is LaunchAppNode }
        val capturesScreen = reachable.any {
            it is VisualTriggerNode || (it is ScreenMLNode && it.needsMediaProjection())
        }
        return (switchesApps && capturesScreen) || reachable.any { it is VisualTriggerNode && (it.recordedImage != null || it.assistedPackage != null) }
    }

    /** Create an updated copy with a new/replaced node. */
    fun withNode(node: FlowNode): FlowGraph {
        val updated = nodes.toMutableList()
        val idx = updated.indexOfFirst { it.id == node.id }
        val oldKey = updated.getOrNull(idx)?.let(::resultKey)
        val newKey = resultKey(node)
        if (idx >= 0) updated[idx] = node else updated.add(node)
        val connected = if (oldKey == null || oldKey == newKey) edges else edges.map { edge ->
            if (edge.fromNodeId != node.id) edge else when (edge.condition) {
                EdgeCondition.IfNotImageFound(oldKey) -> edge.copy(condition = EdgeCondition.IfNotImageFound(newKey))
                EdgeCondition.IfImageFound(oldKey) -> edge.copy(condition = EdgeCondition.IfImageFound(newKey))
                is EdgeCondition.IfTextContains -> if (edge.condition.contextKey == oldKey) edge.copy(condition = edge.condition.copy(contextKey = newKey)) else edge
                is EdgeCondition.IfNotTextContains -> if (edge.condition.contextKey == oldKey) edge.copy(condition = edge.condition.copy(contextKey = newKey)) else edge
                is EdgeCondition.IfContextEquals -> if (edge.condition.key == oldKey) edge.copy(condition = edge.condition.copy(key = newKey)) else edge
                is EdgeCondition.IfNotContextEquals -> if (edge.condition.key == oldKey) edge.copy(condition = edge.condition.copy(key = newKey)) else edge
                else -> edge
            }
        }
        return copy(nodes = updated, edges = connected, updatedAt = System.currentTimeMillis())
    }

    /** Create an updated copy with a new/replaced edge. */
    fun withEdge(edge: FlowEdge): FlowGraph {
        val updated = edges.toMutableList()
        val idx = updated.indexOfFirst { it.id == edge.id }
        if (idx >= 0) updated[idx] = edge else updated.add(edge)
        return copy(edges = updated, updatedAt = System.currentTimeMillis())
    }

    /** Remove a node and all its connected edges. Clean up dangling references. */
    fun withoutNode(nodeId: String): FlowGraph {
        // Collect IDs of edges that touch the deleted node
        val deletedEdgeIds = edges
            .filter { it.fromNodeId == nodeId || it.toNodeId == nodeId }
            .map { it.id }
            .toSet()

        // Bug #12 fix: Clear onFailureEdgeId on remaining nodes if it points to a deleted edge
        val cleanedNodes = nodes
            .filter { it.id != nodeId }
            .map { node ->
                if (node.onFailureEdgeId != null && node.onFailureEdgeId in deletedEdgeIds) {
                    clearOnFailureEdgeId(node)
                } else {
                    node
                }
            }

        return copy(
            nodes = cleanedNodes,
            edges = edges.filter { it.fromNodeId != nodeId && it.toNodeId != nodeId },
            updatedAt = System.currentTimeMillis()
        )
    }

    /** Remove an edge by ID. */
    fun withoutEdge(edgeId: String): FlowGraph {
        return copy(
            edges = edges.filter { it.id != edgeId },
            updatedAt = System.currentTimeMillis()
        )
    }

    /** Create a copy of a node with onFailureEdgeId cleared. */
    private fun clearOnFailureEdgeId(node: FlowNode): FlowNode = when (node) {
        is StartNode -> node.copy(onFailureEdgeId = null)
        is GestureNode -> node.copy(onFailureEdgeId = null)
        is VisualTriggerNode -> node.copy(onFailureEdgeId = null)
        is ScreenMLNode -> node.copy(onFailureEdgeId = null)
        is DelayNode -> node.copy(onFailureEdgeId = null)
        is LaunchAppNode -> node.copy(onFailureEdgeId = null)
        is RepeatNode -> node.copy(onFailureEdgeId = null)
        is ClipboardNode -> node.copy(onFailureEdgeId = null)
        is InputNode -> node.copy(onFailureEdgeId = null)
    }
}

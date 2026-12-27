package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedMessage
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe
import com.autonion.automationcompanion.features.flow_automation.recorder.hasSearchActionId
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSearchField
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

    /** Bind a check to its own output. An unrelated context comparison cannot retarget a scan. */
    internal fun missKey(node: FlowNode): String? {
        val key = resultKey(node)
        return key.takeIf {
            outgoingEdges(node.id).any { edge ->
                edge.isFailurePath || edge.condition == EdgeCondition.IfNotImageFound(key) ||
                    edge.condition == EdgeCondition.IfImageFound(key)
            }
        }
    }

    private fun FlowEdge.isContinuation() = !isFailurePath && (condition == null ||
        condition is EdgeCondition.Always || condition is EdgeCondition.WaitSeconds)

    private fun FlowEdge.coversSuccess(key: String?) = !isFailurePath && (isContinuation() ||
        key != null && condition == EdgeCondition.IfImageFound(key))

    internal fun hasOpenSuccessPort(id: String): Boolean {
        if (nodeById(id)?.targetWatch?.untilStopped == true) return false
        val key = nodeById(id)?.let(::resultKey)
        return outgoingEdges(id).none {
            it.coversSuccess(key) || it.condition is EdgeCondition.Else || it.condition is EdgeCondition.StopExecution
        }
    }

    /** Structural reachability alone cannot detect two routes that consume the same outcome. */
    internal fun branchWarnings(): List<String> = reachableNodes().mapNotNull { node ->
        branchWarning(node)
    }

    internal fun branchWarning(node: FlowNode): String? {
        val routes = outgoingEdges(node.id)
        val key = resultKey(node)
        return when {
            node.targetWatch?.untilStopped == true && routes.isNotEmpty() ->
                "Choose a tap limit for “${node.label}” before adding another step."
            node.targetWatch != null && routes.any { !it.isContinuation() } ->
                "A watched step waits for its target. Remove its competing condition."
            routes.count { it.isFailurePath || it.condition == EdgeCondition.IfNotImageFound(key) } > 1 ->
                "“${node.label}” has two missing or failure paths. Keep only one."
            routes.count { it.coversSuccess(key) } > 1 ->
                "“${node.label}” has competing success paths. Continue from the last step on the chosen path."
            routes.any { it.isFailurePath && it.condition is EdgeCondition.IfImageFound } ->
                "Review the conflicting Found condition on the failure path from “${node.label}”."
            node.isRecordedInteraction() && routes.any { it.condition is EdgeCondition.Retry } ->
                "Use a missing-target branch on “${node.label}” instead of Retry on Failure."
            else -> null
        }
    }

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

    internal fun resultKey(target: FlowNode) = when (target) {
        is VisualTriggerNode -> target.outputContextKey
        is ScreenMLNode -> target.outputContextKey
        is ClipboardNode -> target.contextKey
        else -> target.id
    }

    internal fun addRecovery(target: FlowNode, pkg: String, action: MissingTargetAction, attempts: Int? = null): FlowGraph {
        val body = if (action == MissingTargetAction.WAIT) DelayNode(label = "Wait", delayMs = 1000)
            else GestureNode(label = "Swipe up", gestureType = GestureType.SWIPE, recordedSwipe = RecordedSwipe(pkg, "up"))
        // null is an explicit unlimited loop, zero means perform the action once with no return edge.
        return addBranch(target, AssistedBranch(body, recheck = attempts != 0, attempts = attempts?.takeUnless { it == 0 }))
    }

    internal fun addBranch(target: FlowNode, branch: AssistedBranch): FlowGraph {
        require(nodeById(target.id) == target) { "The source step changed." }
        val key = resultKey(target)
        if (branch.whenResult !in setOf(BranchWhen.MISSING, BranchWhen.FOUND)) {
            require(target is ScreenMLNode && (target.recordedTextSource != null ||
                target.mode == ScreenMLMode.OCR && target.recordedOcr == null) ||
                target is ClipboardNode && target.operation == ClipboardOperation.READ) { "Choose a step that produces text for this condition." }
        }
        val condition = when (branch.whenResult) {
            BranchWhen.MISSING -> EdgeCondition.IfNotImageFound(key)
            BranchWhen.FOUND -> EdgeCondition.IfImageFound(key)
            BranchWhen.CONTAINS -> EdgeCondition.IfTextContains(key, branch.value)
            BranchWhen.EQUALS -> EdgeCondition.IfContextEquals(key, branch.value)
            BranchWhen.NOT_CONTAINS -> EdgeCondition.IfNotTextContains(key, branch.value)
            BranchWhen.NOT_EQUALS -> EdgeCondition.IfNotContextEquals(key, branch.value)
        }
        val missing = branch.whenResult == BranchWhen.MISSING
        require(!branch.recheck || missing) { "Only a missing target can be rechecked." }
        require(branch.whenResult != BranchWhen.FOUND || hasOpenSuccessPort(target.id)) {
            "This step already has a success path. Continue from its last step or edit its connection."
        }
        val outgoing = outgoingEdges(target.id)
        require(if (missing) outgoing.none { it.isFailurePath || it.condition is EdgeCondition.IfNotImageFound }
            else outgoing.none { !it.isFailurePath && it.condition == condition }) { "This branch already exists. Edit its connection on the canvas." }
        // Keep a branch below the failure port and clear of the main path and any earlier branch.
        val row = NodeDimensions.ROW_STEP
        require(branch.intervalMs == 0L || branch.intervalMs > 0L && missing && branch.recheck)
        // A timed unlimited loop needs a Repeat node to carry the interval. The existing
        // untimed unlimited loop still reconnects the action directly to the target.
        val repeatCount = branch.attempts ?: 0.takeIf { branch.intervalMs > 0 }
        val rows = 1 + (if (repeatCount != null) 1 else 0) + (if (branch.nextStep != null) 1 else 0)
        val rightmost = nodes.filter { it.position.y > target.position.y && it.position.y <= target.position.y + rows * row }
            .maxOfOrNull { it.position.x } ?: target.position.x
        val pos = NodePosition(maxOf(target.position.x, rightmost) + NodeDimensions.COLUMN_STEP, target.position.y + row)
        val repeat = repeatCount?.let {
            require((branch.attempts == null || it > 0) && missing && branch.recheck)
            RepeatNode(label = "Repeat if missing", repeatCount = it, delayBetweenMs = branch.intervalMs,
                fixedInterval = branch.intervalMs > 0, position = pos)
        }
        val dest = branch.destination
        val bodyPos = if (repeat == null) pos else pos.copy(y = pos.y + row)
        val body = dest.atPosition(bodyPos)
        val first = FlowEdge(fromNodeId = target.id, toNodeId = repeat?.id ?: body.id, condition = condition, isFailurePath = missing)
        // Evaluate the approved conditional route before any existing unconditional continuation.
        var graph = withNode(body).copy(edges = listOf(first) + edges)
        if (repeat != null) graph = graph.withNode(repeat).withEdge(FlowEdge(fromNodeId = repeat.id, toNodeId = body.id))
        if (branch.backAfterLimit) {
            requireNotNull(repeat)
            val swipe = requireNotNull((body as? GestureNode)?.recordedSwipe)
            val back = GestureNode(label = "Back after ${repeat.repeatCount} retries", recordedBackPackage = swipe.packageName,
                position = pos.copy(x = pos.x + NodeDimensions.COLUMN_STEP))
            graph = graph.withNode(back).withEdge(FlowEdge(fromNodeId = repeat.id, toNodeId = back.id, isFailurePath = true))
        }
        val tail = branch.nextStep?.atPosition(bodyPos.copy(y = bodyPos.y + row))
        if (tail != null) graph = graph.withNode(tail).withEdge(FlowEdge(fromNodeId = body.id, toNodeId = tail.id))
        if (branch.recheck) graph = graph.withEdge(FlowEdge(fromNodeId = tail?.id ?: body.id, toNodeId = target.id))
        return graph
    }

    /** Keep full playback controls for watches, unlimited repeats and open-ended graph cycles.
     * A missing-target branch can reconnect directly without a Repeat node. */
    internal fun hasPlaybackEnd(reachable: List<FlowNode> = reachableNodes()): Boolean {
        if (reachable.any { it is RepeatNode && it.repeatCount <= 0 || it.targetWatch?.untilStopped == true }) return false
        val incoming = reachable.associate { it.id to 0 }.toMutableMap()
        val routes = edges.filter { it.fromNodeId in incoming && it.toNodeId in incoming }.groupBy { it.fromNodeId }
        for (list in routes.values) for (route in list) incoming[route.toNodeId] = incoming.getValue(route.toNodeId) + 1
        val ready = ArrayDeque(incoming.filterValues { it == 0 }.keys)
        var remaining = incoming.size
        while (ready.isNotEmpty()) {
            val id = ready.removeFirst()
            remaining--
            for (edge in routes[id].orEmpty()) {
                val count = incoming.getValue(edge.toNodeId) - 1
                incoming[edge.toNodeId] = count
                if (count == 0) ready.addLast(edge.toNodeId)
            }
        }
        return remaining == 0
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

    private fun FlowNode?.submittedSearch(): RecordedSearchField? = when (this) {
        is InputNode -> if (submitAfterInput) recordedField?.let {
            RecordedSearchField(it, (inputSource as? InputSource.Static)?.text)
        } else null
        is ScreenMLNode -> recordedSearchQuery?.let { text -> recordedSelector?.let { RecordedSearchField(it, text) } }
        else -> null
    }

    /** Resolve the nearest submitted query on this unambiguous path inside the selected app. */
    internal fun searchBranchSteps(anchor: String, pkg: String, query: String): Pair<ScreenMLNode, InputNode> {
        fun previous(node: FlowNode) = incomingSteps(node.id).singleOrNull()?.takeIf { it.isContinuation() }?.let { nodeById(it.fromNodeId) }
        val visited = mutableSetOf<String>()
        var cursor = nodeById(anchor)
        while (cursor != null && visited.add(cursor.id) && cursor !is LaunchAppNode) {
            val search = cursor.submittedSearch()
            if (search != null) {
                val (field, previousQuery) = search
                if (field.packageName != pkg || previousQuery.isNullOrBlank() || !field.identifiable || field.requiresFocus) break
                val opener = previous(cursor) as? ScreenMLNode
                val selector = opener?.recordedSelector?.takeIf { searchFieldAfter(opener)?.field == field } ?: field
                return ScreenMLNode(label = "Reopen search", mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector,
                    reopenSearch = RecordedSearchField(field, previousQuery)) to
                    InputNode(label = "Search for “$query”", inputSource = InputSource.Static(query), submitAfterInput = true,
                        recordedField = field, replaceSearchQuery = previousQuery, timeoutMs = 12_000)
            }
            cursor = previous(cursor)
        }
        error("I couldn’t identify a previously submitted search on this path in this app. Record the search field first or choose a destination node.")
    }

    /** Recording can start with the search editor open, although the launcher later opens the app's home screen. */
    internal fun withLaunchSearchOpener(input: InputNode): FlowGraph {
        val field = input.recordedField ?: return this
        val query = input.inputSource
        if (!input.submitAfterInput || (query !is InputSource.FromContext && (query as? InputSource.Static)?.text?.length !in 1..200) ||
            field.requiresFocus || !field.identifiable ||
            input.replaceSearchQuery != null || input.ifMissing != null || missKey(input) != null) return this
        val edge = incomingSteps(input.id).singleOrNull()?.takeIf { it.isContinuation() } ?: return this
        val launch = nodeById(edge.fromNodeId)
        val pkg = when (launch) {
            is StartNode -> launch.appPackageName
            is LaunchAppNode -> launch.appPackageName
            else -> return this
        }
        if (pkg != field.packageName) return this
        val id = UUID.nameUUIDFromBytes(("open-search:" + input.id).toByteArray(Charsets.UTF_8)).toString()
        if (nodeById(id) != null) return this
        val middle = NodePosition((launch.position.x + input.position.x) / 2, (launch.position.y + input.position.y) / 2)
        val position = if (nodes.none {
                kotlin.math.abs(it.position.x - middle.x) < NodeDimensions.COLUMN_STEP &&
                    kotlin.math.abs(it.position.y - middle.y) < NodeDimensions.ROW_STEP
            }) middle else NodePosition(nodes.maxOf { it.position.x } + NodeDimensions.COLUMN_STEP, launch.position.y)
        val opener = ScreenMLNode(id = id, position = position, label = "Open search if needed", mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedSelector = field, reopenSearch = RecordedSearchField(field))
        return withNode(opener).withEdge(edge.copy(toNodeId = id)).withEdge(FlowEdge(fromNodeId = id, toNodeId = input.id))
            .copy(version = maxOf(2, version))
    }

    /** Early assisted branches saved the field as a tap but omitted the query to reopen.
     * Only recover a direct, unambiguous search → missing image → same field → new search. */
    private fun restoreSearchBranch(open: ScreenMLNode): FlowGraph {
        if (open.label != "Reopen search" || open.mode != ScreenMLMode.UI_ATTRIBUTE || open.reopenSearch != null ||
            open.recordedSearchQuery != null || open.recordedMessage != null || open.ifMissing != null) return this
        val field = open.recordedSelector?.takeIf { it.identifiable && !it.requiresFocus } ?: return this
        val failure = incomingSteps(open.id).singleOrNull()?.takeIf { it.isFailurePath } ?: return this
        val target = nodeById(failure.fromNodeId) as? VisualTriggerNode ?: return this
        if (target.assistedPackage != field.packageName) return this
        val before = incomingSteps(target.id).singleOrNull()?.takeIf { it.isContinuation() } ?: return this
        val search = nodeById(before.fromNodeId).submittedSearch() ?: return this
        if (search.field != field || search.previousQuery.isNullOrBlank()) return this
        val input = next(open) as? InputNode ?: return this
        val query = (input.inputSource as? InputSource.Static)?.text ?: return this
        if (!input.submitAfterInput || input.recordedField != field || input.label != "Search for “$query”" ||
            input.replaceSearchQuery != null || incomingSteps(input.id).size != 1) return this
        return withNode(open.copy(reopenSearch = search))
            .withNode(input.copy(replaceSearchQuery = search.previousQuery))
    }

    /** Restore older assisted search steps on load without rewriting the user's file. */
    internal fun upgradeLaunchSearches(): FlowGraph {
        if (version !in 1..2) return this
        var graph = this
        for (open in nodes.filterIsInstance<ScreenMLNode>()) graph = graph.restoreSearchBranch(open)
        if (version == 1) for (input in nodes.filterIsInstance<InputNode>()) {
            if (input.label == "Enter and submit search" || input.label == "Search for “${(input.inputSource as? InputSource.Static)?.text}”")
                graph = graph.withLaunchSearchOpener(input)
        }
        return if (graph === this) this else graph.copy(updatedAt = updatedAt)
    }

    /** Results may reopen with the last query in place of the Search icon. Use the current
     * connected input as a lookup hint only. Replacing a draft requires separate approval. */
    internal fun searchFieldAfter(opener: ScreenMLNode): RecordedSearchField? {
        val target = opener.recordedSelector ?: return null
        val saved = opener.reopenSearch
        if (saved?.previousQuery != null) return saved
        if (opener.recordedSearchQuery != null || opener.recordedMessage != null || opener.recordedSearchResult) return null
        val submitted = next(opener).submittedSearch()
        if (saved == null && !opener.recordedSearchOpener && !target.title.equals("Search", ignoreCase = true) && !target.hasSearchActionId() &&
            submitted?.matchesQueryBar(target) != true) return null
        return submitted?.takeIf {
            it.field.packageName == target.packageName && (saved == null || saved.field == it.field)
        } ?: saved
    }

    /** On a later run the app can still be showing the results of this search's failure branch. */
    internal fun fallbackForReplay(opener: ScreenMLNode): SearchFallback? {
        val input = next(opener) as? InputNode ?: return null
        val first = input.submittedSearch() ?: return null
        if (first.previousQuery.isNullOrBlank() || input.replaceSearchQuery != null ||
            incomingSteps(input.id).size != 1 || searchFieldAfter(opener) != first) return null
        val target = next(input) ?: return null
        val failure = outgoingEdges(target.id).singleOrNull { it.isFailurePath } ?: return null
        val reopen = nodeById(failure.toNodeId) as? ScreenMLNode ?: return null
        if (reopen.reopenSearch != first) return null
        val replacement = next(reopen) as? InputNode ?: return null
        val alternative = replacement.submittedSearch() ?: return null
        if (alternative.field != first.field || replacement.replaceSearchQuery != first.previousQuery ||
            alternative.previousQuery.isNullOrBlank() || alternative.previousQuery == first.previousQuery) return null
        return SearchFallback(input.id, alternative.previousQuery)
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
        return (switchesApps && capturesScreen) || reachable.any {
            it is VisualTriggerNode && (it.recordedImage != null || it.assistedPackage != null) ||
                it is ScreenMLNode && it.recordedOcr != null
        }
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
        // Editing the condition must also change the port. Legacy failure edges may have no
        // condition. Keep them intact until the user explicitly changes their outcome.
        val source = nodeById(edge.fromNodeId)
        val routed = when {
            edge.condition is EdgeCondition.IfImageFound -> edge.copy(isFailurePath = false)
            source != null && edge.condition == EdgeCondition.IfNotImageFound(resultKey(source)) ->
                edge.copy(isFailurePath = true)
            else -> edge
        }
        if (idx >= 0) updated[idx] = routed else updated.add(routed)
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

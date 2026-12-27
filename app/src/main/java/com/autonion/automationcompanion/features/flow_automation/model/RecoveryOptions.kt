package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe

internal enum class RecoveryAction(val title: String) {
    Wait("Wait"), SwipeUp("Swipe up"), SwipeDown("Swipe down")
}

/** Only unshared, single-action branches can be safely changed from the compact inspector. */
internal data class RecoveryOptions(
    val action: RecoveryAction, val retries: Int?, val body: FlowNode, val loop: RepeatNode?
)

internal fun FlowGraph.recoveryOptions(source: FlowNode): RecoveryOptions? {
    val edge = failureEdge(source.id) ?: return null
    if (edge.condition != EdgeCondition.IfNotImageFound(resultKey(source))) return null
    val first = nodeById(edge.toNodeId) ?: return null
    val loop = first as? RepeatNode
    val body = if (loop == null) first else {
        val step = outgoingEdges(loop.id).singleOrNull() ?: return null
        if (step.isFailurePath || step.condition != null) return null
        nodeById(step.toNodeId) ?: return null
    }
    if (listOfNotNull(loop, body).any { step -> edges.count { it.toNodeId == step.id } != 1 }) return null
    val outgoing = outgoingEdges(body.id)
    if (outgoing.isNotEmpty() && outgoing.singleOrNull()?.let {
        it.toNodeId == source.id && it.condition == null && !it.isFailurePath
    } != true) return null
    if (loop != null && outgoing.isEmpty()) return null
    val action = when (body) {
        is DelayNode -> RecoveryAction.Wait
        is GestureNode -> {
            val swipe = body.recordedSwipe ?: return null
            if (swipe.untilEnd) return null
            when (swipe.direction) {
                "up" -> RecoveryAction.SwipeUp
                "down" -> RecoveryAction.SwipeDown
                else -> return null
            }
        }
        else -> return null
    }
    val retries = if (outgoing.isEmpty()) 0 else loop?.repeatCount?.takeIf { it > 0 }
    return RecoveryOptions(action, retries, body, loop)
}

/** Preserve the existing interval and positions when changing an authored retry. */
internal fun FlowGraph.configureRecovery(source: FlowNode, pkg: String, action: RecoveryAction, retries: Int?): FlowGraph {
    require(retries == null || retries >= 0)
    val old = recoveryOptions(source)
    val swipePackage = (old?.body as? GestureNode)?.recordedSwipe?.packageName ?: pkg
    val body = when {
        old?.action == action -> old.body
        action == RecoveryAction.Wait -> DelayNode(label = "Wait", delayMs = 1000)
        else -> GestureNode(label = action.title, gestureType = GestureType.SWIPE,
            recordedSwipe = RecordedSwipe(swipePackage, if (action == RecoveryAction.SwipeDown) "down" else "up"))
    }
    if (old == null) return addBranch(source, AssistedBranch(body, recheck = retries != 0,
        attempts = retries?.takeIf { it > 0 }))
    if (old.action == action && old.retries == retries) return this
    val missing = requireNotNull(failureEdge(source.id))
    var graph = withoutNode(old.body.id)
    old.loop?.let { graph = graph.withoutNode(it.id) }
    val loop = when {
        retries == 0 -> null
        old.loop != null -> old.loop.copy(repeatCount = retries ?: 0)
        retries == null -> null
        else -> RepeatNode(label = "Repeat if missing", repeatCount = retries, position = old.body.position)
    }
    var position = old.body.position
    if (loop != null) {
        if (old.loop == null) {
            val lastY = graph.nodes.filter {
                kotlin.math.abs(it.position.x - position.x) < NodeDimensions.WIDTH
            }.maxOfOrNull { it.position.y } ?: position.y
            position = position.copy(y = maxOf(position.y, lastY) + NodeDimensions.ROW_STEP)
        }
        graph = graph.withNode(loop).withEdge(FlowEdge(fromNodeId = loop.id, toNodeId = body.id))
    }
    // Match addBranch's routing precedence over any unconditional continuation.
    val route = missing.copy(toNodeId = loop?.id ?: body.id)
    graph = graph.withNode(body.atPosition(position)).copy(edges = listOf(route) + graph.edges)
    return if (retries == 0) graph else graph.withEdge(FlowEdge(fromNodeId = body.id, toNodeId = source.id))
}

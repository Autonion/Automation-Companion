package com.autonion.automationcompanion.features.flow_automation.model

/** Stage all the nodes for one approval together, including any required app switch. */
internal data class DemonstratedStep(val pkg: String, val target: FlowNode, val prepared: Boolean,
                                     val after: LaunchAppNode? = null, val recovery: AssistedBranch? = null)

internal fun FlowGraph.withDemonstration(anchor: String, step: DemonstratedStep): FlowGraph {
    val start = requireNotNull(findStartNode())
    require(step.pkg.isNotBlank() && step.target.isRecordedInteraction())
    require(hasOpenSuccessPort(anchor)) { "Choose an open endpoint in Flow Builder." }
    require(step.target.targetWatch == null || step.recovery == null)
    require(step.target.targetWatch?.untilStopped != true || step.after == null)
    var graph = this
    var previous = requireNotNull(nodeById(anchor))
    fun append(node: FlowNode) {
        val pos = previous.position.copy(y = previous.position.y + NodeDimensions.ROW_STEP)
        val next = node.atPosition(pos)
        graph = graph.withNode(next).withEdge(FlowEdge(fromNodeId = previous.id, toNodeId = next.id,
            condition = if (previous.isRecordedTap()) EdgeCondition.WaitSeconds(1f) else null))
        previous = next
    }
    if (nodes.size == 1) {
        graph = graph.withNode(start.copy(appPackageName = step.pkg, confirmOpenScreen = step.prepared))
    } else if (appAt(anchor) != step.pkg) {
        append(LaunchAppNode(appPackageName = step.pkg, awaitRecordedWindow = true))
    }
    append(step.target)
    step.recovery?.let { graph = graph.addBranch(previous, it) }
    step.after?.let(::append)
    return graph
}

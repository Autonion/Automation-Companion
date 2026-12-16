package com.autonion.automationcompanion.features.flow_automation.model

/** Transient proposal. Only normal nodes and edges are persisted. */
internal enum class BranchWhen { MISSING, FOUND, CONTAINS, NOT_CONTAINS, EQUALS, NOT_EQUALS }

internal data class AssistedBranch(
    val destination: FlowNode,
    val whenResult: BranchWhen = BranchWhen.MISSING,
    val value: String = "",
    val recheck: Boolean = false,
    val attempts: Int? = null,
    val nextStep: FlowNode? = null,
    val backAfterLimit: Boolean = false,
    val intervalMs: Long = 0L
)

internal fun FlowNode.atPosition(pos: NodePosition): FlowNode = when (this) {
    is StartNode -> copy(position = pos)
    is GestureNode -> copy(position = pos)
    is VisualTriggerNode -> copy(position = pos)
    is ScreenMLNode -> copy(position = pos)
    is InputNode -> copy(position = pos)
    is DelayNode -> copy(position = pos)
    is RepeatNode -> copy(position = pos)
    is LaunchAppNode -> copy(position = pos)
    is ClipboardNode -> copy(position = pos)
}

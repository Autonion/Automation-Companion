package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSelector

/** Re-selection changes the target only. Keep inputs, output keys, guards and edges intact. */
internal fun FlowGraph.replaceRecordedTarget(previous: FlowNode, selection: FlowNode): FlowGraph {
    require(previous.id == selection.id && previous == nodeById(previous.id))
    val target = (selection as? ScreenMLNode)?.recordedSelector
    val updated = when {
        previous is InputNode -> previous.copy(recordedField = requireNotNull(target))
        previous is ScreenMLNode && previous.recordedTextSource != null ->
            previous.copy(recordedTextSource = requireNotNull((selection as? ScreenMLNode)?.recordedTextSource))
        previous is ScreenMLNode && target != null && previous.recordedOcr == null -> {
            val message = previous.recordedMessage
            previous.copy(recordedSelector = target,
                recordedMessage = if (message != null && !message.send) message.copy(field = target) else message)
        }
        previous is ScreenMLNode && selection is ScreenMLNode &&
            (selection.recordedOcr != null || previous.recordedOcr != null && target != null) -> {
            require(previous.recordedMessage == null && previous.recordedSearchQuery == null && previous.reopenSearch == null)
            previous.copy(mode = selection.mode, recordedSelector = target, recordedOcr = selection.recordedOcr)
        }
        previous is ScreenMLNode && selection is VisualTriggerNode -> {
            require(previous.recordedMessage == null && previous.recordedSearchQuery == null && previous.reopenSearch == null) {
                "Select a UI element to keep the original action."
            }
            selection.copy(outputContextKey = previous.outputContextKey, ifMissing = previous.ifMissing,
                recordedSearchResult = previous.recordedSearchResult, watch = previous.watch)
        }
        previous is VisualTriggerNode && selection is ScreenMLNode && (target != null || selection.recordedOcr != null) ->
            selection.copy(outputContextKey = previous.outputContextKey, ifMissing = previous.ifMissing,
                recordedSearchResult = previous.recordedSearchResult, watch = previous.watch)
        previous is VisualTriggerNode && selection is VisualTriggerNode ->
            previous.copy(visionPresetJson = selection.visionPresetJson, recordedImage = selection.recordedImage,
                assistedPackage = selection.assistedPackage, templateImagePath = "")
        else -> error("Choose a compatible replacement target.")
    }
    var result = withNode(updated)
    val oldField = when (previous) {
        is InputNode -> previous.recordedField
        is ScreenMLNode -> previous.recordedSelector?.takeIf { previous.recordedSearchQuery != null ||
            previous.recordedMessage?.send == false }
        else -> null
    }
    if (oldField != null && target != null) result = result.updateLinkedField(previous, oldField, target)
    return result
}

private fun FlowGraph.updateLinkedField(node: FlowNode, old: RecordedSelector, target: RecordedSelector): FlowGraph {
    val sendId = outgoingEdges(node.id).singleOrNull { !it.isFailurePath }?.toNodeId
    val openerId = incomingSteps(node.id).singleOrNull()?.fromNodeId
    return copy(nodes = nodes.map { candidate ->
        if (candidate !is ScreenMLNode) return@map candidate
        val message = candidate.recordedMessage
        val opener = candidate.reopenSearch
        when {
            candidate.id == sendId && message?.send == true && message.field == old &&
                (node as? ScreenMLNode)?.recordedMessage == message.copy(send = false) ->
                candidate.copy(recordedMessage = message.copy(field = target))
            candidate.id == openerId && opener?.field == old -> candidate.copy(
                recordedSelector = if (candidate.recordedSelector == old) target else candidate.recordedSelector,
                reopenSearch = opener.copy(field = target))
            else -> candidate
        }
    })
}

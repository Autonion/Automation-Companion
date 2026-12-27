package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import kotlinx.serialization.json.Json

internal fun GestureNode.singleRecordedSwipe(): Action? {
    if (recordedActionsJson.isBlank() || recordedSwipe != null) return null
    val action = try { Json.decodeFromString<List<Action>>(recordedActionsJson).singleOrNull() }
        catch (_: IllegalArgumentException) { null }
    return action?.takeIf { it.type == ActionType.SWIPE && it.points.size >= 2 && it.isEnabled }
}

internal fun GestureNode.reversedSwipe(): GestureNode {
    val swipe = singleRecordedSwipe() ?: return this
    val reversed = swipe.copy(points = swipe.points.reversed())
    val start = reversed.points.first()
    val end = reversed.points.last()
    return copy(recordedActionsJson = Json.encodeToString(listOf(reversed)), gestureType = GestureType.SWIPE,
        coordinateSource = CoordinateSource.Static(start.x, start.y), swipeEndX = end.x, swipeEndY = end.y)
}

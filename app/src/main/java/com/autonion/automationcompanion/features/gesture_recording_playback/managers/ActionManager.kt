package com.autonion.automationcompanion.features.gesture_recording_playback.managers

import android.graphics.PointF
import androidx.annotation.MainThread
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen

/** The recorder and Accessibility playback share snapshots, never service views or callbacks. */
@MainThread
object ActionManager {
    private val actions = mutableListOf<Action>()

    fun getActions(): List<Action> = actions.toList()

    internal fun loadActions(saved: List<Action>) {
        actions.clear()
        actions.addAll(saved)
    }

    internal fun add(type: ActionType, points: List<PointF>, screen: GestureScreen) {
        actions += Action(
            id = (actions.maxOfOrNull { it.id } ?: 0) + 1,
            type = type,
            points = points,
            duration = if (type == ActionType.LONG_CLICK) 1500L else 100L,
            screen = screen
        )
    }

    internal fun undo() {
        actions.removeLastOrNull()
    }

    internal fun move(index: Int, point: Int, position: PointF) {
        val action = actions[index]
        actions[index] = action.copy(points = action.points.toMutableList().apply { set(point, position) })
    }

    internal fun setTiming(index: Int, hold: Long?, delay: Long) {
        val action = actions[index]
        actions[index] = action.copy(duration = hold ?: action.duration, delayAfter = delay)
    }

    /** Return true only when a recorded point actually needs review on a new display. */
    internal fun fit(screen: GestureScreen): Boolean {
        var changed = false
        actions.forEachIndexed { index, action ->
            val fitted = screen.fit(action)
            if (action.screen != null && fitted !== action) changed = true
            actions[index] = fitted
        }
        return changed
    }
}

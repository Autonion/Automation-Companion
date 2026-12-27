package com.autonion.automationcompanion.features.gesture_recording_playback.models

import kotlin.math.abs

/** The finger moves opposite the direction of travel through a normal list. */
internal enum class SwipeDirection(val hint: String) {
    UP("Finger ↑ up  ·  Scroll ↓ down"),
    DOWN("Finger ↓ down  ·  Scroll ↑ up"),
    LEFT("Finger ← left  ·  Scroll → right"),
    RIGHT("Finger → right  ·  Scroll ← left");

    companion object {
        fun fromDelta(dx: Float, dy: Float): SwipeDirection? = when {
            !dx.isFinite() || !dy.isFinite() || dx == 0f && dy == 0f -> null
            abs(dy) >= abs(dx) -> if (dy < 0) UP else DOWN
            else -> if (dx < 0) LEFT else RIGHT
        }
    }
}

internal fun Action.swipeDirection(): SwipeDirection? {
    if (type != ActionType.SWIPE || points.size < 2) return null
    return SwipeDirection.fromDelta(points.last().x - points.first().x, points.last().y - points.first().y)
}

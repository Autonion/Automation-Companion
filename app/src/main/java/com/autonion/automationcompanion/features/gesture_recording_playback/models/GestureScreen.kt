package com.autonion.automationcompanion.features.gesture_recording_playback.models

import android.content.Context
import android.graphics.Point
import android.graphics.PointF
import android.os.Build
import android.view.WindowManager
import kotlinx.serialization.Serializable

/** Gesture dispatch uses absolute display pixels, independent of the keyboard and overlay insets. */
@Serializable
data class GestureScreen(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }

    fun fit(action: Action): Action {
        val from = action.screen
        if (from == this || action.points.isEmpty()) return action
        if (from == null) return action.copy(screen = this)
        return action.copy(screen = this, points = action.points.map {
            PointF(
                (it.x / from.width * width).coerceIn(0f, width - 1f),
                (it.y / from.height * height).coerceIn(0f, height - 1f)
            )
        })
    }

    companion object {
        @Suppress("DEPRECATION")
        fun current(context: Context): GestureScreen {
            val manager = context.getSystemService(WindowManager::class.java)
            if (Build.VERSION.SDK_INT >= 30) {
                val bounds = manager.maximumWindowMetrics.bounds
                return GestureScreen(bounds.width(), bounds.height())
            }
            val size = Point()
            manager.defaultDisplay.getRealSize(size)
            return GestureScreen(size.x, size.y)
        }
    }
}

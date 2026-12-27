package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import kotlin.math.roundToInt

/** Absolute display coordinates. Markers can occupy either pane, but controls never straddle a fold. */
internal class RecorderLayout(val safe: Rect, val hinge: Rect, private val density: Float) {
    private fun dp(n: Int) = (n * density).roundToInt()
    private val split = !hinge.isEmpty && Rect.intersects(safe, hinge)
    private val vertical = split && hinge.height() > hinge.width()
    val panes = when {
        vertical -> listOf(Rect(safe).apply { right = hinge.left }, Rect(safe).apply { left = hinge.right })
        split -> listOf(Rect(safe).apply { bottom = hinge.top }, Rect(safe).apply { top = hinge.bottom })
        else -> listOf(safe)
    }.filter { it.width() >= dp(100) && it.height() >= dp(100) }.ifEmpty { listOf(safe) }

    // A drag can overshoot a display edge or enter the hinge. Pick the nearest
    // pane along the fold axis before clamping the bar within that pane.
    fun paneAt(x: Int, y: Int): Rect = when {
        panes.size == 1 -> panes.first()
        vertical -> if (x < hinge.centerX()) panes.first() else panes.last()
        else -> if (y < hinge.centerY()) panes.first() else panes.last()
    }
    fun dock(pane: Rect) = pane.width() > pane.height() * 1.08f || pane.height() < dp(350) && pane.width() > pane.height()
    fun anchor(relative: PointF?): Rect = relative?.let {
        paneAt((it.x * safe.width()).roundToInt() + safe.left, (it.y * safe.height()).roundToInt() + safe.top)
    } ?: panes.last()

    fun relative(x: Int, y: Int) = PointF((x - safe.left).toFloat() / safe.width(), (y - safe.top).toFloat() / safe.height())

    fun clamp(pane: Rect, w: Int, h: Int, x: Int, y: Int): Point = Point(
        x.coerceIn(pane.left, maxOf(pane.left, pane.right - w)),
        y.coerceIn(pane.top, maxOf(pane.top, pane.bottom - h))
    )

    fun toolbar(pane: Rect, w: Int, h: Int, relative: PointF?, mini: Boolean): Point {
        val dock = dock(pane) && !mini
        val cx = relative?.let { safe.left + (safe.width() * it.x).roundToInt() }
        val cy = relative?.let { safe.top + (safe.height() * it.y).roundToInt() }
        val x = when {
            dock -> (cx ?: pane.centerX()) - w / 2
            cx != null && cx < pane.centerX() -> pane.left + dp(if (mini) 5 else 12)
            else -> pane.right - w - dp(if (mini) 5 else 12)
        }
        val y = when {
            !dock -> (cy ?: pane.centerY()) - h / 2
            cy != null && cy < pane.centerY() -> pane.top + dp(10)
            else -> pane.bottom - h - dp(if (pane.height() < dp(450)) 4 else 16)
        }
        return clamp(pane, w, h, x, y)
    }

    /** Do not start a recorded gesture on the floating Stop button. */
    fun playback(w: Int, h: Int, points: List<PointF>): Point {
        val candidates = panes.asReversed().flatMap { pane ->
            listOf(pane.top + dp(16), pane.bottom - h - dp(16), pane.centerY() - h / 2).flatMap { y ->
                listOf(pane.centerX() - w / 2, pane.left, pane.right - w).map { x -> clamp(pane, w, h, x, y) }
            }
        }
        return candidates.minBy { pos ->
            val area = Rect(pos.x, pos.y, pos.x + w, pos.y + h).apply { inset(-dp(4), -dp(4)) }
            points.count { area.contains(it.x.toInt(), it.y.toInt()) }
        }
    }

    fun more(pane: Rect, toolbar: Rect, w: Int, h: Int): Point {
        val dock = dock(pane)
        val x = when {
            dock -> pane.centerX() - w / 2
            toolbar.centerX() < pane.centerX() -> toolbar.right + dp(10)
            else -> toolbar.left - w - dp(10)
        }
        val y = when {
            !dock -> toolbar.centerY() - h / 2
            toolbar.centerY() < pane.centerY() -> toolbar.bottom + dp(10)
            else -> toolbar.top - h - dp(10)
        }
        return clamp(pane, w, h, x, y)
    }
}

package com.autonion.automationcompanion.features.gesture_recording_playback.views

import com.autonion.automationcompanion.features.gesture_recording_playback.models.swipeDirection

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Each touch window contains one visible handle. Taps elsewhere still reach the app. */
internal class MarkerLayer(context: Context) : FrameLayout(context) {
    init { layoutDirection = LAYOUT_DIRECTION_LTR }
}

internal class MarkerWindows(
    private val context: Context,
    private val edit: (Int) -> Unit,
    private val remove: (View) -> Unit,
    private val place: (View, Rect, Boolean) -> Unit
) {
    private val density get() = context.resources.displayMetrics.density
    private val safe = Rect()
    private val hinge = Rect()
    private val handles = mutableListOf<MarkerLayer>()
    private val guides = mutableMapOf<Int, SwipeGuide>()
    private val coordinates = TextView(context).apply {
        setTextColor(-1)
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(0xFF111526.toInt())
            cornerRadius = 14 * density
        }
    }

    fun clear() {
        remove(coordinates)
        handles.forEach(remove)
        guides.values.forEach(remove)
        handles.clear()
        guides.clear()
    }

    /** Reuse existing windows when adding or undoing actions. */
    fun render(area: Rect, gap: Rect, active: Boolean): Boolean {
        remove(coordinates)
        safe.set(area)
        hinge.set(gap)
        val actions = ActionManager.getActions()
        val size = (58 * density).roundToInt()
        var added = false
        var used = 0
        guides.keys.toList().forEach { i ->
            val action = actions.getOrNull(i)
            if (action?.type != ActionType.SWIPE || action.points.size < 2) guides.remove(i)?.let(remove)
        }
        actions.forEachIndexed { index, action ->
            val guide = if (action.type == ActionType.SWIPE && action.points.size >= 2) {
                guides.getOrPut(index) { added = true; SwipeGuide(context) }.also {
                    place(it, it.update(action.points[0], action.points[1], safe), false)
                }
            } else null
            action.points.forEachIndexed { pointIndex, position ->
                val layer = handles.getOrNull(used++) ?: MarkerLayer(context).also {
                    handles.add(it)
                    added = true
                }
                layer.removeAllViews()
                val end = pointIndex > 0
                val marker = ActionMarker(context, action.type, index + 1, end, active && index == actions.lastIndex) { target ->
                    if (target == null) remove(coordinates)
                    else {
                        val pt = constrain(target.x, target.y)
                        ActionManager.move(index, pointIndex, pt)
                        positionHandle(layer, pt, size)
                        if (guide != null) {
                            val points = ActionManager.getActions()[index].points
                            place(guide, guide.update(points[0], points[1], safe), false)
                        }
                        showCoordinates(pt, if (guide != null) ActionManager.getActions()[index].swipeDirection()?.hint else null)
                    }
                }
                marker.contentDescription = when (action.type) {
                    ActionType.CLICK -> "Tap"
                    ActionType.LONG_CLICK -> "Long tap"
                    ActionType.SWIPE -> if (end) "Swipe end" else "Swipe start"
                    ActionType.WAIT -> "Wait"
                } + " ${index + 1}"
                marker.setOnClickListener { edit(index) }
                marker.setOnLongClickListener { edit(index); true }
                layer.addView(marker, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.LEFT))
                positionHandle(layer, position, size)
            }
        }
        while (handles.size > used) remove(handles.removeAt(handles.lastIndex))
        return added
    }

    private fun positionHandle(layer: MarkerLayer, point: PointF, size: Int) {
        // Clip at the display edge without shifting the saved centre or the grab point.
        val x = (point.x - size / 2f).roundToInt()
        val y = (point.y - size / 2f).roundToInt()
        val bounds = Rect(x, y, x + size, y + size)
        if (!bounds.intersect(safe)) {
            remove(layer)
            return
        }
        val handle = layer.getChildAt(0)
        handle.translationX = point.x - size / 2f - bounds.left
        handle.translationY = point.y - size / 2f - bounds.top
        place(layer, bounds, true)
    }

    private fun showCoordinates(pt: PointF, hint: String?) {
        val position = "X ${pt.x.roundToInt()}   Y ${pt.y.roundToInt()}"
        coordinates.text = if (hint == null) position else "$hint\n$position"
        val w = minOf(safe.width(), (coordinates.paint.measureText(hint ?: position) + 24 * density).roundToInt())
        coordinates.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val h = maxOf((34 * density).roundToInt(), coordinates.measuredHeight + (10 * density).roundToInt())
        val x = (pt.x - w / 2).roundToInt().coerceIn(safe.left, safe.right - w)
        val offset = if (pt.y < safe.top + 68 * density) 48 else -48
        val y = (pt.y + offset * density - h / 2).roundToInt().coerceIn(safe.top, safe.bottom - h)
        place(coordinates, Rect(x, y, x + w, y + h), false)
    }

    private fun constrain(x: Float, y: Float): PointF {
        val pt = PointF(x.coerceIn(safe.left.toFloat(), safe.right - 1f),
            y.coerceIn(safe.top.toFloat(), safe.bottom - 1f))
        if (hinge.contains(pt.x.toInt(), pt.y.toInt())) {
            if (hinge.height() > hinge.width()) {
                pt.x = if (pt.x < hinge.centerX()) hinge.left - 1f else hinge.right.toFloat()
            } else pt.y = if (pt.y < hinge.centerY()) hinge.top - 1f else hinge.bottom.toFloat()
        }
        return pt
    }

    /** Choose a free spot in display pixels, including markers placed before the next layout pass. */
    fun freePoint(area: Rect, toolbar: Rect, first: PointF? = null): PointF {
        val step = 50 * density
        val taken = ActionManager.getActions().flatMap { it.points } + listOfNotNull(first)
        val center = PointF(area.exactCenterX(), area.exactCenterY())
        val preferred = first?.let { PointF(it.x + 2 * step, it.y + 2 * step) } ?: center
        fun crossesMarker(x: Float, y: Float): Boolean {
            if (first == null) return false
            val dx = x - first.x
            val dy = y - first.y
            val lengthSquared = dx * dx + dy * dy
            if (lengthSquared == 0f) return true
            return taken.any {
                if (it === first) return@any false
                val t = (((it.x - first.x) * dx + (it.y - first.y) * dy) / lengthSquared).coerceIn(0f, 1f)
                hypot(first.x + t * dx - it.x, first.y + t * dy - it.y) < step / 2
            }
        }
        val avoid = Rect(toolbar).apply { inset(-(step / 2).toInt(), -(step / 2).toInt()) }
        var best = center
        var distance = Float.MAX_VALUE
        val cols = (area.width() / step).toInt() / 2
        val rows = (area.height() / step).toInt() / 2
        for (r in -rows..rows) for (c in -cols..cols) {
            val x = center.x + c * step
            val y = center.y + r * step
            val d = hypot(x - preferred.x, y - preferred.y) + if (crossesMarker(x, y)) area.width() + area.height() else 0
            if (d >= distance || avoid.contains(x.toInt(), y.toInt())) continue
            if (x - area.left < step / 2 || area.right - x < step / 2 ||
                y - area.top < step / 2 || area.bottom - y < step / 2) continue
            if (taken.none { hypot(x - it.x, y - it.y) < step - 0.5f }) {
                best = PointF(x, y)
                distance = d
            }
        }
        return best
    }
}

/** Only the swipe segment and its arrow are drawn here. This window never takes input. */
private class SwipeGuide(context: Context) : View(context) {
    private val density get() = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val start = PointF()
    private val end = PointF()

    fun update(a: PointF, b: PointF, safe: Rect): Rect {
        val pad = (8 * density).roundToInt()
        val bounds = Rect(minOf(a.x, b.x).roundToInt() - pad, minOf(a.y, b.y).roundToInt() - pad,
            maxOf(a.x, b.x).roundToInt() + pad, maxOf(a.y, b.y).roundToInt() + pad)
        if (!bounds.intersect(safe)) bounds.set(safe.left, safe.top, safe.left + 1, safe.top + 1)
        start.set(a.x - bounds.left, a.y - bounds.top)
        end.set(b.x - bounds.left, b.y - bounds.top)
        invalidate()
        return bounds
    }

    override fun onDraw(canvas: Canvas) {
        val dx = end.x - start.x
        val dy = end.y - start.y
        val length = hypot(dx, dy) / density
        canvas.save()
        canvas.translate(start.x, start.y)
        canvas.rotate(Math.toDegrees(atan2(dy, dx).toDouble()).toFloat())
        canvas.scale(density, density)
        paint.strokeWidth = 6f
        paint.color = 0xCC101226.toInt()
        canvas.drawLine(0f, 0f, length, 0f, paint)
        paint.strokeWidth = 3f
        paint.color = 0xFFA4E6FF.toInt()
        canvas.drawLine(0f, 0f, length, 0f, paint)
        if (length > 42) repeat(if (length > 57) 2 else 1) {
            val x = length - 16 - 12 * it
            canvas.drawLine(x - 6, -6f, x, 0f, paint)
            canvas.drawLine(x - 6, 6f, x, 0f, paint)
        }
        canvas.restore()
    }
}

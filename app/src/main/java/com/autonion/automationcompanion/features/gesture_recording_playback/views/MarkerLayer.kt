package com.autonion.automationcompanion.features.gesture_recording_playback.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Gravity
import android.widget.FrameLayout
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Draw every swipe in one pass behind the markers. Only the toolbar owns a second touch window. */
internal class MarkerLayer(context: Context, private val edit: (Int) -> Unit) : FrameLayout(context) {
    private val density get() = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val origin = IntArray(2)
    private var dragging: PointF? = null
    private val safe = Rect()
    private val hinge = Rect()

    init {
        setWillNotDraw(false)
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    fun render(area: Rect, gap: Rect, visible: Boolean, active: Boolean, dark: Boolean) {
        removeAllViews()
        dragging = null
        safe.set(area)
        hinge.set(gap)
        getLocationOnScreen(origin)
        setBackgroundColor(if (!visible) 0 else if (dark) 0x20090C18 else 0x141A1531)
        if (!visible) return
        val actions = ActionManager.getActions()
        val size = (58 * density).roundToInt()
        actions.forEachIndexed { index, action ->
            action.points.forEachIndexed { pointIndex, position ->
                val end = pointIndex > 0
                lateinit var marker: ActionMarker
                marker = ActionMarker(context, action.type, index + 1, end, active && index == actions.lastIndex) { local ->
                    dragging = local?.let {
                        val pt = constrain(it.x + origin[0], it.y + origin[1])
                        marker.x = pt.x - origin[0] - size / 2f
                        marker.y = pt.y - origin[1] - size / 2f
                        ActionManager.move(index, pointIndex, pt)
                        pt
                    }
                    invalidate()
                }
                marker.contentDescription = when (action.type) {
                    ActionType.CLICK -> "Tap"
                    ActionType.LONG_CLICK -> "Long tap"
                    ActionType.SWIPE -> if (end) "Swipe end" else "Swipe start"
                    ActionType.WAIT -> "Wait"
                } + " ${index + 1}"
                marker.setOnClickListener { edit(index) }
                marker.setOnLongClickListener { edit(index); true }
                addView(marker, LayoutParams(size, size, Gravity.TOP or Gravity.LEFT))
                marker.x = position.x - origin[0] - size / 2f
                marker.y = position.y - origin[1] - size / 2f
            }
        }
        invalidate()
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

    override fun onDraw(canvas: Canvas) {
        if (childCount == 0) return
        for (action in ActionManager.getActions()) {
            if (action.type != ActionType.SWIPE || action.points.size < 2) continue
            val (start, end) = action.points
            val dx = end.x - start.x
            val dy = end.y - start.y
            val length = hypot(dx, dy) / density
            canvas.save()
            canvas.translate(start.x - origin[0], start.y - origin[1])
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

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val pt = dragging ?: return
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = 12 * density
        paint.textAlign = Paint.Align.CENTER
        val text = "X ${pt.x.roundToInt()}   Y ${pt.y.roundToInt()}"
        val half = paint.measureText(text) / 2 + 12 * density
        val x = (pt.x - origin[0]).coerceIn(half, maxOf(half, width - half))
        val y = pt.y - origin[1] + (if (pt.y < safe.top + 68 * density) 48 else -48) * density
        paint.color = 0xEE111526.toInt()
        canvas.drawRoundRect(x - half, y - 17*density, x + half, y + 17*density, 14*density, 14*density, paint)
        paint.color = -1
        canvas.drawText(text, x, y + 4*density, paint)
    }
}

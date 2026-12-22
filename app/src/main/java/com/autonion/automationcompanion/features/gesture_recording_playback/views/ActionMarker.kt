package com.autonion.automationcompanion.features.gesture_recording_playback.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import kotlin.math.hypot

/** The visible target is smaller than its touch area. Its centre is the dispatch point. */
internal class ActionMarker(
    context: Context,
    type: ActionType,
    number: Int,
    private val endpoint: Boolean,
    private val active: Boolean,
    private val move: (PointF?) -> Unit
) : View(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val label = number.toString()
    private val hold = type == ActionType.LONG_CLICK
    private val color = when (type) {
        ActionType.SWIPE -> Color.rgb(142, 223, 255)
        ActionType.LONG_CLICK -> Color.rgb(135, 239, 206)
        else -> Color.rgb(203, 184, 255)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        fun circle(radius: Float, tint: Int) {
            paint.color = tint
            canvas.drawCircle(0f, 0f, radius, paint)
        }
        if (active || isPressed) circle(29f, color and 0xffffff or 0x48000000)
        circle(if (endpoint) 11f else 22f, color)
        circle(if (endpoint) 10f else 21f, 0xE6101527.toInt())
        circle(if (endpoint) 5f else 16f, color)
        if (endpoint) return
        if (hold) {
            circle(13.5f, 0x80123538.toInt())
            circle(12.5f, color)
        }
        paint.textSize = 15f
        paint.textSize *= minOf(1f, 24f / paint.measureText(label))
        paint.color = 0xFF121A2C.toInt()
        canvas.drawText(label, 0f, -(paint.ascent() + paint.descent()) / 2, paint)
    }

    private val down = PointF()
    private val start = PointF()
    private var dragged = false
    private var held = false
    private val longPress = Runnable {
        if (isPressed && !dragged) held = performLongClick()
    }

    private fun updateDrag(event: MotionEvent) {
        if (held) return
        val dx = event.rawX - down.x
        val dy = event.rawY - down.y
        if (!dragged) {
            if (hypot(dx, dy) <= slop) return
            dragged = true
            removeCallbacks(longPress)
        }
        move(PointF(start.x + dx + width / 2f, start.y + dy + height / 2f))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (hypot(event.x - width / 2f, event.y - height / 2f) > 24 * density) return false
                down.set(event.rawX, event.rawY)
                // The marker's own window moves while dragging. Derive its original
                // screen position once, including the user's off-centre grab.
                start.set(event.rawX - event.x, event.rawY - event.y)
                dragged = false
                held = false
                isPressed = true
                bringToFront()
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> updateDrag(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                isPressed = false
                // A resampled MOVE can overshoot. Commit the release with the original grab offset.
                if (event.actionMasked == MotionEvent.ACTION_UP) updateDrag(event)
                if (dragged) move(null)
                else if (!held && event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        invalidate()
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }
}

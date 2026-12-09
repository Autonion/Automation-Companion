package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import com.autonion.automationcompanion.core.vision.VisionCaptureGeometry
import kotlin.math.roundToInt

/** Draw in display space, keep the approved rectangle in source bitmap pixels. */
internal class CropSelectionView(context: Context, private val frame: Bitmap, val crop: Rect) : View(context) {
    val display = Rect()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var startX = 0
    private var startY = 0
    var onChanged: () -> Unit = {}

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width.toFloat() / frame.width, height.toFloat() / frame.height)
        val w = (scale * frame.width).roundToInt().coerceAtLeast(1)
        val h = (scale * frame.height).roundToInt().coerceAtLeast(1)
        display.set((width-w)/2, (height-h)/2, (width+w)/2, (height+h)/2)
        paint.style = Paint.Style.FILL
        canvas.drawBitmap(frame, null, display, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.CYAN
        paint.strokeWidth = 3f
        canvas.drawRect(display.left + crop.left * scale, display.top + crop.top * scale,
            display.left + crop.right * scale, display.top + crop.bottom * scale, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (display.isEmpty) return false
        val map = VisionCaptureGeometry(display.width(), display.height(), frame.width, frame.height)
        val x = map.captureX(event.x.toInt() - display.left).coerceAtMost(frame.width - 1)
        val y = map.captureY(event.y.toInt() - display.top).coerceAtMost(frame.height - 1)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                startX = x
                startY = y
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                crop.set(minOf(x,startX), minOf(y,startY), maxOf(x,startX)+1, maxOf(y,startY)+1)
                invalidate()
                onChanged()
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    parent.requestDisallowInterceptTouchEvent(false)
                    performClick()
                }
            }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

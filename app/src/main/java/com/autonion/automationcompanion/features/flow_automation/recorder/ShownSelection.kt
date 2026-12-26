package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Button
import android.widget.FrameLayout
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.surface
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.toolStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.px
import kotlinx.coroutines.CompletableDeferred

/** The entire touch sequence belongs to the picker. Never dispatch it into the demonstrated app. */
internal suspend fun pickScreenPoint(context: Context, wm: WindowManager): Point? {
    val result = CompletableDeferred<Point?>()
    val panel = FrameLayout(context).apply {
        setBackgroundColor(Color.argb(32, 0, 0, 0))
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP)
                result.complete(Point(event.rawX.toInt(), event.rawY.toInt()))
            true
        }
        // Leave the bottom navigation reachable. A long press moves the banner away from a target.
        addView(LinearLayout(context).apply {
            background = surface()
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(12), px(12), px(12))
            addView(TraceOrbView(context).apply { show(TraceExpression.SEARCHING) }, px(46), px(46))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(10), 0, px(4), 0)
                addView(TextView(context).apply {
                    text = "Point to a target"
                    setTextColor(RecorderViews.palette(context).ink)
                    textSize = 15f
                })
                addView(TextView(context).apply {
                    text = "This won’t tap the app."
                    setTextColor(RecorderViews.palette(context).sub)
                    textSize = 12f
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Button(context).apply {
                text = "Cancel"
                toolStyle()
                setOnClickListener { result.complete(null) }
            })
            elevation = px(6).toFloat()
            androidx.core.view.ViewCompat.replaceAccessibilityAction(this,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                "Move picker to the opposite edge") { _, _ -> performLongClick() }
            setOnLongClickListener {
                val params = layoutParams as FrameLayout.LayoutParams
                params.gravity = Gravity.CENTER_HORIZONTAL or
                    if (params.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.TOP) Gravity.BOTTOM else Gravity.TOP
                layoutParams = params
                true
            }
        }, FrameLayout.LayoutParams(minOf(px(336), resources.displayMetrics.widthPixels - px(24)), -2,
            Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
            topMargin = px(12)
            bottomMargin = px(48)
        })
    }
    val params = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
    wm.addView(panel, params)
    try { return result.await() } finally { if (panel.parent != null) wm.removeViewImmediate(panel) }
}

internal fun RecorderSnapshot.shownControl(point: Point?, words: String, orbY: Int, field: Boolean): RecorderControl? {
    val pool = if (field) fields else (fields + controls).distinctBy { it.bounds }
    if (point != null) return pool.filter { it.bounds.contains(point.x, point.y) }
        .minByOrNull { it.bounds.width().toLong() * it.bounds.height() }
    val query = words.lowercase()
    val options = pool.filter {
        when {
            Regex("""\b(above|over the orb)\b""").containsMatchIn(query) -> it.bounds.bottom <= orbY
            Regex("""\b(below|under the orb)\b""").containsMatchIn(query) -> it.bounds.top >= orbY
            else -> true
        }
    }
    val named = options.filter { option ->
        val name = option.selector.title.trim().lowercase()
        name.length >= 2 && Regex("""(?<!\w)""" + Regex.escape(name) + """(?!\w)""").containsMatchIn(query)
    }
    return if (named.isNotEmpty()) named.singleOrNull() else options.singleOrNull()
}

internal suspend fun ShownTarget.revalidate(request: ShownIntent?, returning: Boolean = false): ShownTarget {
    val scan = if (returning) RecorderWindow.scan(pkg, readText = text != null)
        else RecorderWindow.reviewedScan(pkg, stamp, readText = text != null)
    if (image != null || ocr != null) return copy(stamp = scan.stamp)
    if (text != null) {
        val live = scan.textAt(text.source)
        check(live != null && live.text == text.text) { "The text changed. Select it again." }
        return copy(stamp = scan.stamp, text = live.copy(source = text.source))
    }
    val old = requireNotNull(control)
    val field = request?.action in setOf(ShownAction.TYPE, ShownAction.PASTE)
    val live = if (field || request == null && old.isTextField) scan.field(old.selector)
        else scan.matchingControls(old.selector).singleOrNull()
    check(live != null && live.selector.identifiable && (returning || live.bounds == old.bounds)) {
        "This target moved or is not unique. Point again or use Image Match."
    }
    if (field) check(live.draft.isEmpty()) { "Choose an empty field. I won’t overwrite its contents." }
    return copy(stamp = scan.stamp, control = live)
}

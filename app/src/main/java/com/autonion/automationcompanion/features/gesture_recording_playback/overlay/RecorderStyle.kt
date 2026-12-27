package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.content.Context
import com.autonion.automationcompanion.core.ui.OverlayPalette
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import kotlin.math.roundToInt

/** The same paths and 24-unit grid as the recorder components in Figma. */
internal enum class Glyph(data: String, val cx: Float = 0f, val cy: Float = 0f, val radius: Float = 0f) {
    Scan("M8 3H5a2 2 0 0 0-2 2v3m13-5h3a2 2 0 0 1 2 2v3M3 16v3a2 2 0 0 0 2 2h3m8 0h3a2 2 0 0 0 2-2v-3M8 9h8v6H8Z"),
    Image("M4 4h16q1 0 1 1v14q0 1-1 1H4q-1 0-1-1V5Q3 4 4 4ZM3 16l5-5 4 4 3-3 6 6M14 8a1.5 1.5 0 1 0 3 0 1.5 1.5 0 1 0-3 0"),
    Camera("M4 5h4l2-2h4l2 2h4q2 0 2 2v11q0 2-2 2H4q-2 0-2-2V7Q2 5 4 5ZM8 12a4 4 0 1 0 8 0 4 4 0 1 0-8 0"),
    Pause("M8 5v14M16 5v14"),
    Add("M5 12h14M12 5v14"),
    Min("M5 12h14"),
    Expand("M14 4h6v6M20 4l-7 7M10 20H4v-6M4 20l7-7"),
    Close("M6 6l12 12M6 18L18 6"),
    Check("M4 12l5 5L20 6"),
    Hand("M8 11V4a1.6 1.6 0 1 1 3.2 0v6.2-7.4a1.6 1.6 0 1 1 3.2 0V10 4.5a1.6 1.6 0 0 1 3.2 0v6.4-3.5a1.6 1.6 0 0 1 3.2 0v6.1C20.8 19 18 22 13 22c-3 0-4.7-1.1-6.5-3.4L2.8 14a1.75 1.75 0 0 1 2.5-2.4L8 14Z", 14f, 13f, 7f),
    Play("M6 4.8Q6 2.7 8 3.7L20 11q1.5 1 0 2L8 20.3q-2 1-2-1.1Z"),
    Stop("M6 4h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Z"),
    Save("M5 3h10l6 6v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2Z M8 3v6h7V3M7 20v-6h10v6", 12f, 16f, 7f),
    Repeat("M3 11V9a4 4 0 0 1 4-4h12M16 2l3 3-3 3M21 13v2a4 4 0 0 1-4 4H5M8 16l-3 3 3 3", 12f, 12f, 8f),
    Undo("M8 5l-5 5 5 5M4 10h10q7 0 7 8"),
    Edit("M4 16L16 4q1-1 2 0l2 2q1 1 0 2L8 20l-5 1ZM13 7l4 4", 11f, 15f, 6f),
    Tap("M12 11v3l4 1q3 1 2 4l-1 3H9l-4-5q-1-2 1-2l3 1V9a1.5 1.5 0 1 1 3 0v2M10.5 1v2M4 4l1.7 1.7M2 10h2m13-6-1.7 1.7M17 10h2", 10.5f, 8f, 6f),
    Hold("M7.2 11V6.5a1.7 1.7 0 1 1 3.4 0v6.2L15 14q3 1 2 4l-1 4H7l-4-5q-1-2 1-2l3.2 1ZM14 6a4.3 4.3 0 1 0 8.6 0A4.3 4.3 0 1 0 14 6ZM18.3 4v2l1 1", 18f, 6f, 5f),
    Swipe("M4 16a4 4 0 1 1 8 0 4 4 0 1 1-8 0M11 13l9-9m-7 0h7v7", 8f, 16f, 5f),
    More("M4.5 12h.1M12 12h.1M19.5 12h.1"),
    Eye("M2 12q10-16 20 0-10 16-20 0ZM9 12a3 3 0 1 0 6 0 3 3 0 1 0-6 0"),
    Tag("M3 5h11l7 7-7 7H3ZM7 12h.2"),
    Trash("M4 6h16M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7M14 10v7"),
    Alert("M12 8v5m0 3v.2M2 12a10 10 0 1 0 20 0 10 10 0 1 0-20 0"),
    Flow("M3 3h7v7H3ZM14 14h7v7h-7ZM6.5 10v7.5H14", 8f, 7f, 6f),
    Erase("M9 5h12v14H9l-7-7ZM12 9l6 6m0-6-6 6"),
    Move("M12 2v20M2 12h20M9 5l3-3 3 3M9 19l3 3 3-3M5 9l-3 3 3 3M19 9l3 3-3 3");
    val path: Path = PathParser.createPathFromPathData(data)
}

internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
internal const val FILL = ViewGroup.LayoutParams.MATCH_PARENT

internal fun LinearLayout.put(child: View, w: Int = FILL, h: Int = WRAP, weight: Float = 0f) {
    addView(child, LinearLayout.LayoutParams(w, h, weight))
}

internal fun FrameLayout.place(child: View, w: Int, h: Int, x: Int = 0, y: Int = 0, gravity: Int = Gravity.LEFT or Gravity.TOP) {
    addView(child, FrameLayout.LayoutParams(w, h, gravity).apply { leftMargin = x; topMargin = y })
}

internal open class RecorderStyle(val context: Context) : OverlayPalette(context) {
    val density = context.resources.displayMetrics.density
    val scale = context.resources.configuration.fontScale
    fun dp(value: Int) = (density * value).roundToInt()
    fun fade(color: Int, alpha: Int) = ColorUtils.setAlphaComponent(color, alpha)
    fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    fun primary(r: Int = 18) = rounded(0, r).apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = primaryColors
    }
    fun panel(r: Int = 26) = rounded(0, r, edge).apply {
        orientation = GradientDrawable.Orientation.TL_BR
        colors = panelColors
    }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun text(value: String, size: Int, color: Int = ink, bold: Boolean = true, center: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = if (center) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.START
            ellipsize = TextUtils.TruncateAt.END
        }

    fun View.action(id: Int, label: String, enabled: Boolean = true, click: () -> Unit) {
        this.id = id
        contentDescription = label
        isFocusable = true
        foreground = RippleDrawable(ColorStateList.valueOf(fade(accent, 65)), null, rounded(-1, 16))
        setOnClickListener { click() }
        isEnabled = enabled
        alpha = if (enabled) 1f else .45f
    }

    fun icon(glyph: Glyph, color: Int, size: Int = 22) = object : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = when (glyph) {
                Glyph.More -> 3.5f
                Glyph.Add -> 2.4f
                else -> 1.8f
            }
        }
        override fun onDraw(canvas: Canvas) {
            val px = minOf(dp(size), width, height).toFloat()
            canvas.translate((width - px) / 2, (height - px) / 2)
            canvas.scale(px / 24, px / 24)
            pen.style = Paint.Style.FILL
            if (glyph.radius > 0) {
                pen.color = fade(color, 51)
                canvas.drawCircle(glyph.cx, glyph.cy, glyph.radius, pen)
            }
            pen.color = color
            if (glyph != Glyph.Play && glyph != Glyph.Stop) pen.style = Paint.Style.STROKE
            canvas.drawPath(glyph.path, pen)
        }
    }

    fun grip(horizontal: Boolean, contour: Boolean = true) = object : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            canvas.scale(density, density)
            val w = width / density
            val h = height / density
            if (contour) {
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = .9f
                repeat(7) { i ->
                    pen.color = fade(if (i < 3) blue else accent, 70)
                    path.rewind()
                    path.moveTo(-5f, 26f + 2.7f * i)
                    path.quadTo(w * .2f, 2f * i - 5, w * .55f, 18f + 2 * i)
                    path.quadTo(w * .9f, 41f + 2 * i, w + 10, 2f + i * 3.7f)
                    canvas.drawPath(path, pen)
                }
            }
            pen.style = Paint.Style.FILL
            pen.color = dim
            for (i in -1..1) for (j in listOf(-3, 3)) {
                canvas.drawCircle(w / 2 + (if (horizontal) j else i * 6), h / 2 + (if (horizontal) i * 6 else j), 1.6f, pen)
            }
        }
    }
}

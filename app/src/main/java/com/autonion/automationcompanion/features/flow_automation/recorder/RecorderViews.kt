package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.autonion.automationcompanion.R
import kotlin.math.roundToInt

/** Fixed contrast over arbitrary apps. The service context can inherit a light system theme. */
internal object RecorderViews {
    val ink = Color.rgb(247, 246, 255)
    val muted = Color.rgb(185, 188, 209)
    val accent = Color.rgb(200, 188, 255)
    val mint = Color.rgb(128, 236, 223)
    val coral = Color.rgb(255, 179, 185)
    val divider = Color.rgb(56, 57, 80)
    private val edge = Color.rgb(75, 75, 103)
    private val base = Color.rgb(20, 20, 32)
    private val tile = Color.rgb(39, 40, 61)
    private val field = Color.rgb(16, 17, 28)

    fun View.px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

    private fun View.shape(radius: Int, color: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radius).toFloat()
        if (border != null) setStroke(px(1), border)
    }

    fun View.surface(radius: Int = 25) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(34, 34, 55), base, base)
    ).apply {
        cornerRadius = px(radius).toFloat()
        setStroke(px(1), edge)
    }

    fun TextView.copyStyle(lead: Boolean = false, progress: Boolean = false) {
        textSize = when { progress -> 11f; lead -> 18f; else -> 13f }
        setTextColor(when { progress -> mint; lead -> ink; else -> muted })
        typeface = Typeface.create(if (lead || progress) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        setLineSpacing(0f, 1.09f)
        includeFontPadding = false
        letterSpacing = if (progress) .09f else 0f
        setPadding(px(1), px(4), px(1), px(6))
    }

    fun View.inputBackground() = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(15, field, accent))
        addState(intArrayOf(), shape(15, field, edge))
    }

    fun EditText.inputStyle() {
        setTextColor(ink)
        setHintTextColor(muted)
        textSize = 15f
        background = inputBackground()
        setPadding(px(13), px(10), px(13), px(10))
        minimumHeight = px(48)
        if (android.os.Build.VERSION.SDK_INT >= 29) textCursorDrawable?.setTint(accent)
    }

    fun View.actionBackground() = RippleDrawable(
        ColorStateList.valueOf(0x36A792FF), shape(15, tile, divider), shape(15, Color.WHITE)
    )

    fun View.iconTile(image: Boolean) = shape(12, if (image) 0xff393459.toInt() else 0xff1f4343.toInt())

    fun View.previewBackground() = shape(15, 0xff171827.toInt(), divider)

    fun Button.stopStyle() {
        toolStyle(coral)
        textSize = 12f
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(0x36FFAAAA),
            shape(18, 0xff392937.toInt()), shape(18, Color.WHITE)), 0, px(8), 0, px(8))
        setPadding(px(10), 0, px(10), 0)
        val square = shape(1, coral).apply { setBounds(0, 0, px(8), px(8)) }
        setCompoundDrawablesRelative(square, null, null, null)
        compoundDrawablePadding = px(4)
    }

    fun Button.sendStyle() {
        toolStyle()
        contentDescription = text
        text = null
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(0x36A792FF),
            shape(12, 0xff322e4d.toInt()), shape(12, Color.WHITE)), px(8))
        setPadding(px(14), 0, px(14), 0)
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.flow_send, 0, 0, 0)
    }

    fun Button.actionStyle(primary: Boolean = false) {
        val foreground = if (primary) Color.rgb(33, 22, 72) else ink
        style(foreground, if (primary) accent else tile, 15)
        if (primary) {
            val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xffc4b6ff.toInt(), 0xffaaa3ff.toInt())).apply { cornerRadius = px(15).toFloat() }
            background = RippleDrawable(ColorStateList.valueOf(0x400E0830), fill, shape(15, Color.WHITE))
        }
        textSize = 14f
        setPadding(px(16), px(10), px(16), px(10))
    }

    fun Button.endIcon(icon: Int) {
        val drawable = requireNotNull(context.getDrawable(icon)).mutate()
        drawable.setTint(currentTextColor)
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, drawable, null)
        compoundDrawablePadding = px(6)
        setPaddingRelative(paddingEnd + drawable.intrinsicWidth + compoundDrawablePadding, paddingTop, paddingEnd, paddingBottom)
        gravity = Gravity.CENTER
    }

    fun Button.toolStyle(foreground: Int = accent, filled: Boolean = false) {
        style(foreground, if (filled) tile else Color.TRANSPARENT, 16)
        textSize = 14f
        setPadding(px(8), px(4), px(8), px(4))
    }

    private fun Button.style(foreground: Int, fill: Int, radius: Int) {
        isAllCaps = false
        letterSpacing = 0f
        isSingleLine = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minWidth = px(48)
        minimumWidth = px(48)
        minHeight = px(48)
        minimumHeight = px(48)
        stateListAnimator = null
        elevation = 0f
        backgroundTintList = null
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(Color.argb(140, Color.red(foreground), Color.green(foreground), Color.blue(foreground)), foreground)))
        background = RippleDrawable(ColorStateList.valueOf(0x36A792FF), shape(radius, fill), shape(radius, Color.WHITE))
    }

    fun View.rowParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = px(9) }
}

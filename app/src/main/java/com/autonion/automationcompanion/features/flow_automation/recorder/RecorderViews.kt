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

import com.autonion.automationcompanion.core.ui.OverlayPalette

internal object RecorderViews {
    private val day = OverlayPalette(false)
    private val night = OverlayPalette(true)
    fun palette(context: android.content.Context): OverlayPalette =
        if (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES) night else day

    private val View.colors get() = palette(context)
    private val View.ink get() = colors.ink
    private val View.muted get() = colors.sub
    private val View.accent get() = colors.accent
    private val View.divider get() = colors.line
    private val View.tile get() = colors.field
    private val View.field get() = colors.base
    private val View.edge get() = colors.edge

    fun View.px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

    private fun View.shape(radius: Int, color: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radius).toFloat()
        if (border != null) setStroke(px(1), border)
    }

    fun View.surface(radius: Int = 25) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, colors.panelColors
    ).apply {
        cornerRadius = px(radius).toFloat()
        setStroke(px(1), edge)
    }

    fun TextView.copyStyle(lead: Boolean = false, progress: Boolean = false) {
        textSize = when { progress -> 11f; lead -> 18f; else -> 13f }
        setTextColor(when { progress -> colors.mint; lead -> ink; else -> muted })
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

    fun View.iconTile(image: Boolean) = shape(12, if (image) colors.tint else colors.field)

    fun View.previewBackground() = shape(15, colors.field, divider)

    fun Button.stopStyle() {
        toolStyle(colors.bad)
        text = null
        val square = shape(3, colors.bad).apply { setBounds(0, 0, px(14), px(14)) }
        setCompoundDrawablesRelative(square, null, null, null)
        setPadding(px(17), 0, px(17), 0)
    }

    fun Button.sendStyle() {
        toolStyle()
        contentDescription = text
        text = null
        background = InsetDrawable(RippleDrawable(ColorStateList.valueOf(0x36A792FF),
            shape(16, colors.accent), shape(12, Color.WHITE)), px(8))
        setPadding(px(14), 0, px(14), 0)
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.flow_send, 0, 0, 0)
        compoundDrawablesRelative.firstOrNull()?.mutate()?.setTint(colors.base)
    }

    fun Button.actionStyle(primary: Boolean = false) {
        val foreground = if (primary) colors.onPrimary else ink
        style(foreground, if (primary) accent else tile, 15)
        if (primary) {
            val fill = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                colors.primaryColors).apply { cornerRadius = px(15).toFloat() }
            background = RippleDrawable(ColorStateList.valueOf(0x400E0830), fill, shape(15, Color.WHITE))
        }
        textSize = 14f
        setPadding(px(11), px(10), px(11), px(10))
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

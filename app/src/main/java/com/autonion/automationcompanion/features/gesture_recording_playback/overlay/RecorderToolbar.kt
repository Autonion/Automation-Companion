package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.content.Context
import android.os.Build
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import androidx.appcompat.widget.TooltipCompat
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType

internal class RecorderToolbar(context: Context, private val select: (Int) -> Unit) : RecorderStyle(context) {
    private data class Tool(
        val id: Int, val name: String, val glyph: Glyph, val color: Int,
        val enabled: Boolean = true, val selected: Boolean = false
    )

    fun tools(
        dock: Boolean, available: Int, count: Int, loops: Int, adding: Boolean,
        labels: Boolean, editing: Boolean, last: ActionType?, canSave: Boolean, canPlay: Boolean
    ): View {
        val items = if (adding) listOf(
            Tool(R.id.btnAddClick, "Tap", Glyph.Tap, accent, selected = last == ActionType.CLICK),
            Tool(R.id.btnAddLongClick, "Long tap", Glyph.Hold, mint, selected = last == ActionType.LONG_CLICK),
            Tool(R.id.btnAddSwipe, "Swipe", Glyph.Swipe, blue, selected = last == ActionType.SWIPE),
            Tool(R.id.btnUndoMarker, "Undo", Glyph.Undo, ink, count > 0),
            Tool(R.id.btnBack, context.getString(R.string.gesture_done), Glyph.Check, onPrimary)
        ) else listOf(
            Tool(R.id.btnAdd, "Add", Glyph.Add, onPrimary),
            if (editing) Tool(R.id.btnToggleInput, "Interact", Glyph.Hand, blue)
            else Tool(R.id.btnToggleInput, "Edit", Glyph.Edit, blue),
            Tool(R.id.btnPlay, "Play", Glyph.Play, mint, canPlay),
            Tool(R.id.layoutLoopCount, when (loops) { 0 -> "∞ loops"; 1 -> "1 loop"; else -> "$loops loops" }, Glyph.Repeat, accent),
            Tool(R.id.btnSave, "Save", Glyph.Save, blue, canSave),
            Tool(R.id.btnRecorderMore, "More", Glyph.More, ink)
        )
        val pinned = listOf(
            Tool(R.id.btnMinimizeOverlay, "Minimize", Glyph.Min, ink),
            Tool(R.id.btnClose, context.getString(R.string.close), Glyph.Close, bad)
        )
        // Reserve the exit controls before measuring the scrollable gesture tools.
        // In a very small pane, use a second row/column instead of shrinking touch targets.
        val touch = dp(48)
        val minSlots = pinned.size + 1
        val stacked = available < dp(38) + dp(8) + minSlots * touch
        val gripSize = dp(if (stacked) 40 else 38)
        val space = available - gripSize - dp(8)
        val labelMin = dp(if (dock) 68 else 52)
        val showText = (labels || adding) && space >= minSlots * labelMin
        val extra = ((scale - 1).coerceIn(0f, 1f) * 30).toInt()
        val across = dp(if (stacked) 48 else if (!showText) 64 else if (dock) 78 + extra / 2 else 84 + extra)
        val ideal = if (showText) { if (dock) 81 + extra else 62 + extra / 2 } else if (dock) 54 else 48
        // Fit whole tools between the grip and divider, even on a short cover display.
        val minSlot = if (showText) labelMin else touch
        val visibleItems = if (stacked) 1 else minOf(items.size, space / minSlot - pinned.size)
        val slot = if (stacked) touch else minOf(dp(ideal), space / (visibleItems + pinned.size))
        val width = if (dock) slot else across
        val height = if (dock) across else slot
        fun button(tool: Tool): View {
            val button = FrameLayout(context)
            val main = tool.glyph == Glyph.Add || tool.glyph == Glyph.Check
            val shape = when {
                main -> primary(if (showText) 18 else 20)
                tool.selected -> rounded(tint, 17)
                tool.glyph == Glyph.Play && !showText && canPlay -> rounded(fade(mint, 28), 17)
                else -> null
            }
            if (shape != null) {
                val circle = main && !showText
                button.place(View(context).apply { background = shape },
                    if (circle) dp(40) else width - dp(if (dock) 10 else 14),
                    if (circle) dp(40) else height - dp(if (dock) 14 else 6), gravity = Gravity.CENTER)
            }
            if (tool.glyph == Glyph.Min && !stacked) {
                button.place(View(context).apply { setBackgroundColor(line) },
                    if (dock) dp(1) else width - dp(28), if (dock) height - dp(28) else dp(1),
                    if (dock) 0 else dp(14), if (dock) dp(14) else 0)
            }
            val cy = height / 2 - if (showText) dp(9 + extra / 8) else 0
            button.place(icon(tool.glyph, tool.color, if (main) 24 else 22), dp(24), dp(24),
                width / 2 - dp(12), cy - dp(12))
            if (showText) {
                val labelColor = if (main || tool.glyph == Glyph.Close) tool.color else ink
                button.place(text(tool.name, 12, labelColor, center = true).apply {
                    maxLines = 1
                    if (Build.VERSION.SDK_INT >= 26) setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                }, width - dp(8), height - cy - dp(12), dp(4), cy + dp(11))
            } else if (tool.glyph == Glyph.Add && count > 0 || tool.glyph == Glyph.Repeat) {
                val add = tool.glyph == Glyph.Add
                val label = if (add) count.toString() else if (loops == 0) "∞" else "$loops×"
                val badgeWidth = dp((11 + label.length * 6).coerceIn(18, 34))
                val badge = text(label, 10, if (add) ink else accent, center = true).apply {
                    background = rounded(base, 9, if (add) edge else null)
                    maxLines = 1
                }
                button.place(badge, badgeWidth, dp(18), width / 2 + dp(25) - badgeWidth, cy + dp(if (add) -23 else -1))
            }
            val description = when (tool.id) {
                R.id.btnAdd -> "Add gesture, $count recorded"
                R.id.btnToggleInput -> if (editing) "Use the app" else "Edit markers"
                R.id.btnBack -> context.getString(R.string.done_adding_markers)
                R.id.btnClose -> context.getString(R.string.close_recorder)
                R.id.layoutLoopCount -> if (loops == 0) "Repeat until stopped" else "Repeat gestures, ${tool.name}"
                else -> tool.name
            }
            button.action(tool.id, description, tool.enabled) { select(tool.id) }
            button.isSelected = tool.selected
            if (!showText) TooltipCompat.setTooltipText(button, description)
            return button
        }
        val strip = if (dock) row() else column()
        items.forEach { strip.put(button(it), width, height) }
        val viewport: FrameLayout = if (dock) HorizontalScrollView(context) else ScrollView(context)
        viewport.id = R.id.toolScroll
        if (visibleItems < items.size) viewport.isScrollbarFadingEnabled = false
        viewport.addView(strip, WRAP, WRAP)
        val track = (if (dock) row() else column()).apply {
            val grip = grip(dock).apply {
                id = R.id.ivDragHandle
                contentDescription = "Move toolbar"
            }
            val length = slot * visibleItems
            if (dock) {
                put(grip, gripSize, across)
                put(viewport, length, across)
                setPadding(0, 0, dp(8), 0)
            } else {
                put(grip, across, gripSize)
                put(viewport, across, length)
                setPadding(0, 0, 0, dp(8))
            }
        }
        val end = if (!stacked) track else if (dock) row() else column()
        pinned.forEach { end.put(button(it), width, height) }
        val toolbar = if (!stacked) track else {
            (if (dock) column() else row()).apply {
                put(track, WRAP, WRAP)
                put(end, WRAP, WRAP)
            }
        }
        return toolbar.apply {
            id = R.id.controlPanel
            background = panel()
            clipToOutline = true
        }
    }

    fun mini(count: Int) = FrameLayout(context).apply {
        background = panel(23)
        place(icon(Glyph.Expand, blue), dp(56), dp(45))
        place(text(count.toString(), 11, accent, center = true), dp(56), dp(20), 0, dp(39))
        action(R.id.btnMinimizedOverlay, "Restore recorder, $count gestures") { select(id) }
    }

    fun progress(compact: Boolean) = row().apply {
        background = panel(25)
        put(grip(true, false).apply { id = R.id.ivDragHandle; contentDescription = "Move playback controls" }, dp(36), dp(64))
        if (!compact) put(column().apply {
            put(text("", 15).apply { id = R.id.recorderLoop; maxLines = 1 })
            put(row().apply {
                put(text("", 12, sub, false).apply { id = R.id.recorderStep; maxLines = 1 }, WRAP)
                put(StepProgress(this@RecorderToolbar).apply { id = R.id.recorderProgress }, 0, dp(8), 1f)
            })
        }, dp(120))
        put(row().apply {
            gravity = Gravity.CENTER
            background = rounded(bad, 18)
            put(icon(Glyph.Stop, onBad, 15), dp(22), dp(30))
            put(text("Stop", 14, onBad), WRAP)
            action(R.id.btnStop, "Stop playback") { select(id) }
        }, dp(78), dp(48))
        setPadding(0, dp(1), dp(8), dp(1))
    }

    fun notice(title: String, detail: String?, symbol: Glyph, width: Int) = row().apply {
        background = panel(19)
        setPadding(dp(12), dp(10), dp(14), dp(10))
        val color = if (symbol == Glyph.Check) mint else blue
        put(icon(symbol, color, 18).apply { background = rounded(fade(color, 32), 15) }, dp(30), dp(30))
        put(column().apply {
            setPadding(dp(10), 0, 0, 0)
            put(text(title, 14).apply { maxLines = 2 })
            if (detail != null) put(text(detail, 12, sub, false).apply { maxLines = 2 })
        }, width - dp(56))
    }
}

internal class StepProgress(private val style: RecorderStyle) : View(style.context) {
    private var count = 0
    private var filled = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun update(step: Int, total: Int) {
        count = minOf(total, 5)
        filled = if (total == 0) 0 else kotlin.math.ceil(step.toDouble() * count / total).toInt()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (count <= 1) return
        val gap = style.dp(3).toFloat()
        val step = minOf(style.dp(11).toFloat(), (width - gap * 2) / count)
        if (step <= gap) return
        val radius = style.dp(2).toFloat()
        for (i in 0 until count) {
            paint.color = if (i < filled) style.accent else style.edge
            val x = gap + step * i
            canvas.drawRoundRect(x, height / 2f - radius, x + step - gap, height / 2f + radius, radius, radius, paint)
        }
    }
}

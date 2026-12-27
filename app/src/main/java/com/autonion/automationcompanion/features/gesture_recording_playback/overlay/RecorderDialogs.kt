package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.accessibilityservice.GestureDescription
import android.content.Context
import com.autonion.automationcompanion.core.ui.PlaybackPreferences
import android.graphics.Rect
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.widget.doAfterTextChanged
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType

/** Stored independently from the views so a theme or display change preserves unconfirmed values. */
internal class TimingDraft(val index: Int?, action: Action?, loops: Int) {
    val isRepeat = index == null
    val hold = action?.type == ActionType.LONG_CLICK
    val swipe = action?.type == ActionType.SWIPE
    var infinite = loops == 0
    val fields = mutableMapOf(
        R.id.etLoopCount to maxOf(loops, 1).toString(),
        R.id.etActionDuration to action?.duration.toString(),
        R.id.etDelayMin to ((action?.delayAfter ?: 0) / 60000).toString(),
        R.id.etDelaySec to ((action?.delayAfter ?: 0) / 1000 % 60).toString(),
        R.id.etDelayMs to ((action?.delayAfter ?: 0) % 1000).toString()
    )

    fun loopCount(): Int? = if (infinite) 0 else fields[R.id.etLoopCount]?.toIntOrNull()?.takeIf { it > 0 }
    fun duration() = fields[R.id.etActionDuration]?.toLongOrNull()
    fun delay(): Long? {
        fun read(id: Int) = fields.getValue(id).ifBlank { "0" }.toLongOrNull()?.takeIf { it >= 0 }
        return try {
            val mins = Math.multiplyExact(read(R.id.etDelayMin) ?: return null, 60000L)
            val secs = Math.multiplyExact(read(R.id.etDelaySec) ?: return null, 1000L)
            Math.addExact(Math.addExact(mins, secs), read(R.id.etDelayMs) ?: return null)
        } catch (_: ArithmeticException) { null }
    }

    fun error(): String? = when {
        isRepeat && loopCount() == null -> "Enter a positive loop count or choose Until I stop it."
        hold && (duration() ?: 0) !in 100L..GestureDescription.getMaxGestureDuration() ->
            "Hold for 100 to ${GestureDescription.getMaxGestureDuration()} ms."
        !isRepeat && delay() == null -> "Enter a shorter delay."
        else -> null
    }
}

internal enum class Sheet { MORE, TIMING, CLEAR, CLOSE, ERROR, REVIEW, FLOW }

internal class RecorderDialogs(context: Context, private val select: (Int) -> Unit) : RecorderStyle(context) {
    private fun close() = icon(Glyph.Close, sub, 20).apply {
        action(R.id.recorderCloseSheet, "Close dialog") { select(id) }
    }

    private fun toggle(checked: Boolean) = FrameLayout(context).apply {
        background = rounded(if (checked) accent else edge, 12)
        place(View(context).apply { background = rounded(if (checked) onPrimary else base, 9) },
            dp(18), dp(18), dp(if (checked) 21 else 3), dp(3))
    }

    fun more(labels: Boolean, markers: Boolean, hasActions: Boolean, wide: Boolean): LinearLayout = column().apply {
        setPadding(dp(12), dp(4), dp(8), dp(8))
        put(row().apply {
            put(text("More options", 17), 0, WRAP, 1f)
            put(close(), dp(48), dp(48))
        })
        fun LinearLayout.item(id: Int, name: String, glyph: Glyph, checked: Boolean? = null, enabled: Boolean = true) {
            val color = if (id == R.id.btnClear) bad else ink
            put(row().apply {
                minimumHeight = dp(48)
                put(icon(glyph, if (id == R.id.btnClear) bad else blue, 19), dp(32), dp(36))
                put(text(name, 14, color, bold = false), 0, WRAP, 1f)
                if (checked != null) put(toggle(checked), dp(42), dp(24))
                action(id, name + when (checked) { true -> ", on"; false -> ", off"; null -> "" }, enabled) { select(id) }
            })
        }
        val switches = column().apply {
            item(R.id.btnToggleLayout, "Show labels", Glyph.Tag, labels)
            item(R.id.btnToggleGestures, "Show markers", Glyph.Eye, markers)
            if (android.os.Build.VERSION.SDK_INT >= 36)
                item(R.id.btnLivePlayback, "Live playback updates", Glyph.Play, PlaybackPreferences.enabled(context))
        }
        val edits = column().apply {
            item(R.id.btnUndoMarker, "Undo last", Glyph.Undo, enabled = hasActions)
            item(R.id.btnClear, "Clear all", Glyph.Trash, enabled = hasActions)
        }
        if (wide) {
            put(row().apply {
                put(switches, 0, WRAP, 1.15f)
                put(View(context), dp(24), dp(1))
                put(edits, 0, WRAP, 1f)
            })
        } else {
            put(switches)
            put(View(context).apply { setBackgroundColor(line) }, FILL, dp(1))
            put(edits)
        }
    }

    private fun buttons(no: String, yes: String, danger: Boolean = false) = row().apply {
        fun button(id: Int, label: String, primaryAction: Boolean) = text(label, 14,
            if (!primaryAction) ink else if (danger) onBad else onPrimary, center = true).apply {
            minimumHeight = dp(48)
            setPadding(dp(4), dp(6), dp(4), dp(6))
            background = when {
                !primaryAction -> rounded(field, 16)
                danger -> rounded(bad, 16)
                else -> primary(16)
            }
            action(id, label) { select(id) }
        }
        put(button(R.id.btnCancel, no, false), 0, WRAP, 1f)
        put(View(context), dp(10), dp(1))
        put(button(R.id.btnConfirm, yes, true), 0, WRAP, 1f)
    }

    fun decision(sheet: Sheet, count: Int, preset: String?): LinearLayout {
        val gestures = if (count == 1) "1 gesture" else "$count gestures"
        val markers = if (count == 1) "1 marker" else "$count markers"
        val content = column().apply { setPadding(dp(20), dp(12), dp(18), dp(18)) }
        fun message(glyph: Glyph, title: String, body: String, no: String, yes: String) = with(content) {
            val color = if (sheet == Sheet.ERROR || sheet == Sheet.CLEAR) bad else accent
            put(row().apply {
                put(icon(glyph, color).apply { background = rounded(fade(color, 31), 22) }, dp(44), dp(44))
                put(View(context), 0, dp(1), 1f)
                put(close(), dp(48), dp(48))
            })
            put(text(title, 19).apply { setPadding(0, dp(12), 0, dp(8)) })
            put(text(body, 14, sub, false).apply { setPadding(0, 0, 0, dp(20)) })
            put(buttons(no, yes, sheet == Sheet.CLEAR))
        }
        when (sheet) {
            Sheet.CLEAR -> message(Glyph.Trash, "Clear all $markers?",
                "This clears the current recording. Your saved ${if (preset == null) "flow" else "preset"} stays unchanged.", "Cancel", "Clear all")
            Sheet.CLOSE -> {
                message(Glyph.Save, "Save your changes?",
                    if (preset == null) "Save the changes to your flow step?" else "You have unsaved changes in “$preset”.",
                    context.getString(R.string.keep_editing), "Save & close")
                content.put(View(context), FILL, dp(6))
                val discard = context.getString(R.string.discard_changes)
                content.put(text(discard, 14, bad, center = true).apply {
                    minimumHeight = dp(48)
                    action(R.id.btnDiscardChanges, discard) { select(id) }
                })
            }
            Sheet.ERROR -> message(Glyph.Alert, if (preset == null) "Step didn’t save" else "Preset didn’t save",
                "Check available storage and try again. Your edits are still here.", "Keep editing", "Retry")
            Sheet.REVIEW -> message(Glyph.Move, "Check marker positions",
                "The screen size changed. Review the markers before you play.", "Minimize", "Review")
            Sheet.FLOW -> message(Glyph.Flow, "Add to Flow Builder?",
                if (count == 0) "Clear the recorded gestures from this step?" else "Save $gestures as one step and return to your flow.",
                "Keep editing", if (count == 0) "Clear step" else "Add to flow")
            else -> error("Expected a confirmation")
        }
        return content
    }

    private fun scroll(content: View) = ScrollView(context).apply {
        background = panel()
        clipToOutline = true
        addView(content, FILL, WRAP)
    }

    fun present(host: FrameLayout, content: View, pane: Rect, width: Int, at: (Int, Int) -> android.graphics.Point): Rect {
        val box = scroll(content)
        val w = minOf(width, pane.width() - dp(12))
        box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(pane.height() - dp(12), View.MeasureSpec.AT_MOST))
        val pos = at(w, box.measuredHeight)
        host.place(box, w, box.measuredHeight)
        return Rect(pos.x, pos.y, pos.x + w, pos.y + box.measuredHeight)
    }

    private lateinit var errorLabel: android.widget.TextView
    private var updateLayout: (() -> Unit)? = null
    fun showError(message: String) {
        errorLabel.text = message
        errorLabel.visibility = View.VISIBLE
        updateLayout?.invoke()
        errorLabel.post { errorLabel.requestRectangleOnScreen(Rect(0, 0, errorLabel.width, errorLabel.height)) }
    }

    /** A small local number pad avoids resizing the display-coordinate canvas under an IME.
     * In short windows it goes alongside the fields. Hardware keyboards still use EditText. */
    fun timing(host: FrameLayout, pane: Rect, draft: TimingDraft, show: (Rect) -> Unit) {
        val short = pane.height() < dp(600)
        val content = column().apply {
            setPadding(dp(18), dp(if (short) 2 else 10), dp(18), dp(if (short) 8 else 16))
        }
        val box = scroll(content)
        val glyph = when {
            draft.isRepeat -> Glyph.Repeat
            draft.hold -> Glyph.Hold
            draft.swipe -> Glyph.Swipe
            else -> Glyph.Tap
        }
        val name = if (draft.hold) "long tap" else if (draft.swipe) "swipe" else "tap"
        val title = if (draft.isRepeat) "Repeat gestures" else "${name.replaceFirstChar { it.uppercase() }} ${draft.index!! + 1}"
        content.put(row().apply {
            put(icon(glyph, accent).apply { background = rounded(tint, 19) }, dp(38), dp(38))
            put(text(title, 18).apply { setPadding(dp(10), 0, 0, 0) }, 0, WRAP, 1f)
            put(close(), dp(48), dp(48))
        })
        var active: EditText? = null
        val pad = keypad { key ->
            val editor = active ?: return@keypad
            if (key == "Done") {
                editor.clearFocus()
                return@keypad
            }
            val a = minOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
            val b = maxOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
            // A replacement can leave its new text selected. Collapse the selection
            // so the next digit appends, including after replacing a whole value.
            if (key == "Delete") {
                val start = if (a == b && a > 0) a - 1 else a
                editor.text.delete(start, b)
                editor.setSelection(start)
            } else {
                editor.text.replace(a, b, key)
                editor.setSelection(minOf(a + key.length, editor.length()))
            }
        }
        pad.visibility = View.GONE
        host.place(box, WRAP, WRAP)
        host.place(pad, WRAP, WRAP)

        fun layout() {
            val open = active != null
            val side = open && pane.width() >= dp(570) && pane.height() < dp(590)
            val gap = dp(if (short) 6 else 10)
            val padH = if (side) minOf(dp(248), pane.height() - 2 * gap) else {
                val space = pane.height() - dp(if (short) 258 else 300) - 3 * gap
                minOf(pane.height() / 2, space.coerceIn(dp(192), dp(248)))
            }
            val padW = minOf(dp(440), if (side) (pane.width() - gap * 3) / 2 else pane.width() - gap * 2)
            val w = minOf(dp(352), pane.width() - gap * 2 - if (side) padW + gap else 0)
            val available = pane.height() - gap * 2 - if (open && !side) padH + gap else 0
            box.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST))
            val h = box.measuredHeight
            val x = pane.centerX() - (w + (if (side) padW + gap else 0)) / 2
            val padY = if (side) pane.centerY() - padH / 2 else pane.bottom - padH - gap
            fun locate(view: View, width: Int, height: Int, left: Int, top: Int) {
                view.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = left
                    topMargin = top
                }
            }
            val boxX = if (side) x + padW + gap else x
            val boxY = if (open && !side) padY - gap - h else pane.centerY() - h / 2
            val padX = if (side) x else pane.centerX() - padW / 2
            val bounds = Rect(boxX, boxY, boxX + w, boxY + h)
            if (open) bounds.union(padX, padY, padX + padW, padY + padH)
            locate(box, w, h, boxX - bounds.left, boxY - bounds.top)
            pad.visibility = if (open) View.VISIBLE else View.GONE
            locate(pad, padW, padH, padX - bounds.left, padY - bounds.top)
            show(bounds)
            active?.let { input ->
                input.post { input.requestRectangleOnScreen(Rect(0, -dp(25), input.width, input.height)) }
            }
        }

        updateLayout = ::layout

        fun caption(value: String) = content.put(text(value, 13, sub).apply { setPadding(dp(2), dp(if (short) 2 else 9), 0, dp(if (short) 2 else 7)) })
        fun number(fieldId: Int, label: String, unit: String = ""): LinearLayout {
            val container = row().apply { background = rounded(field, 14, line) }
            val input = EditText(context).apply {
                id = fieldId
                contentDescription = label
                inputType = InputType.TYPE_CLASS_NUMBER
                showSoftInputOnFocus = false
                isSingleLine = true
                setTextColor(ink)
                setHintTextColor(sub)
                background = null
                textSize = if (draft.isRepeat) 21f else 16f
                filters = arrayOf(InputFilter.LengthFilter(19))
                gravity = if (draft.isRepeat) Gravity.CENTER else Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(3), 0)
                setText(draft.fields.getValue(id))
                setSelectAllOnFocus(true)
                doAfterTextChanged { draft.fields[id] = it.toString() }
                setOnFocusChangeListener { _, focused ->
                    active = if (focused) this else null
                    container.background = rounded(field, 14, if (focused) accent else line)
                    layout()
                }
                setOnEditorActionListener { _, _, _ -> clearFocus(); true }
            }
            container.put(input, 0, dp(50), 1f)
            if (unit.isNotEmpty()) container.put(text(unit, 12, sub, false).apply { setPadding(0, 0, dp(7), 0) }, WRAP)
            return container
        }

        if (draft.isRepeat) {
            caption("Number of loops")
            val value = number(R.id.etLoopCount, "Number of loops")
            val input = value.findViewById<EditText>(R.id.etLoopCount)
            val counter = row().apply { background = rounded(field, 15) }
            fun step(up: Boolean): View = icon(if (up) Glyph.Add else Glyph.Min, accent, 19).apply {
                action(if (up) R.id.recorderPlus else R.id.recorderMinus, if (up) "Add a loop" else "Remove a loop", !draft.infinite) {
                    val n = draft.loopCount() ?: 1
                    input.setText((if (up) n.coerceAtMost(Int.MAX_VALUE - 1) + 1 else maxOf(1, n - 1)).toString())
                    input.selectAll()
                }
            }
            counter.put(step(false), dp(48), dp(50))
            if (draft.infinite) counter.put(text("∞", 23, center = true), 0, dp(50), 1f)
            else counter.put(value, 0, dp(50), 1f)
            counter.put(step(true), dp(48), dp(50))
            content.put(counter)
            content.put(row().apply {
                minimumHeight = dp(54)
                put(text("Until I stop it", 14, bold = false), 0, WRAP, 1f)
                put(toggle(draft.infinite), dp(42), dp(24))
                action(R.id.cbInfinite, "Until I stop it, ${if (draft.infinite) "on" else "off"}") { select(id) }
            })
        } else {
            if (draft.hold) {
                caption("Hold for")
                content.put(number(R.id.etActionDuration, "Hold duration in milliseconds", "ms"))
            }
            caption("Wait after $name")
            content.put(row().apply {
                put(number(R.id.etDelayMin, "Minutes", "min"), 0, WRAP, 1f)
                put(View(context), dp(6), dp(1))
                put(number(R.id.etDelaySec, "Seconds", "sec"), 0, WRAP, 1f)
                put(View(context), dp(6), dp(1))
                put(number(R.id.etDelayMs, "Milliseconds", "ms"), 0, WRAP, 1f)
            })
        }
        errorLabel = text("", 13, bad).apply { visibility = View.GONE }
        content.put(errorLabel)
        content.put(View(context), FILL, dp(if (short) 6 else 14))
        content.put(buttons("Cancel", "Apply"))
        layout()
    }

    private fun keypad(press: (String) -> Unit) = column().apply {
        background = rounded(field, 19)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Delete", "0", "Done")
        keys.chunked(3).forEach { keysInRow ->
            put(row().apply {
                keysInRow.forEach { key ->
                    val id = when (key) {
                        "Done" -> R.id.recorderPadDone
                        "Delete" -> R.id.recorderPadDelete
                        else -> View.generateViewId()
                    }
                    val tile = when (key) {
                        "Done" -> icon(Glyph.Check, onPrimary)
                        "Delete" -> icon(Glyph.Erase, ink)
                        else -> text(key, 19, center = true)
                    }
                    tile.background = if (key == "Done") primary(14) else rounded(base, 14)
                    tile.action(id, key) { press(key) }
                    addView(tile, LinearLayout.LayoutParams(0, FILL, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
            }, FILL, 0, 1f)
        }
    }
}

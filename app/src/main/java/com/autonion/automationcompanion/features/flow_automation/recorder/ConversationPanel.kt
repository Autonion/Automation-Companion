package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.actionStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.inputStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.px
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.rowParams
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.toolStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.sendStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.stopStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.inputBackground
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.endIcon
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.widget.doAfterTextChanged

/** The dock becomes focusable on demand. Android serves its new input connection after
 * the window gains focus, which can be several frames after the tap. */
internal fun EditText.showRecorderKeyboard(stillEditing: () -> Boolean) {
    val keyboard = context.getSystemService(InputMethodManager::class.java)
    val deadline = android.os.SystemClock.uptimeMillis() + 1500L
    post {
        if (!isAttachedToWindow || !stillEditing()) return@post
        requestFocus()
        fun showWhenReady() {
            if (!isAttachedToWindow || !isFocused || !stillEditing()) return
            if (hasWindowFocus() && keyboard.isActive(this) && keyboard.showSoftInput(this, 0)) return
            if (android.os.SystemClock.uptimeMillis() < deadline) postDelayed({ showWhenReady() }, 40L)
        }
        showWhenReady()
    }
}

/** The recording cursor and the pending question belong to the recorder, not a chat backend. */
internal class ConversationPanel(
    private val context: Context,
    initial: RecorderModel?,
    private val resize: () -> Unit,
    private val rerender: () -> Unit,
    private val submit: (String) -> Unit,
    stop: () -> Unit,
    undo: () -> Unit
) {
    private val session = initial?.let { RecorderSession(it) { selected, explicit, system, input ->
        selected.reply(context, system, input, sessionChoice = explicit)
    } }
    init {
        if (initial != null && initial != RecorderModel.selected(context)) {
            session?.confirmSwitch(initial, RecorderModel.configured(context, initial.mode))
        }
    }
    val model get() = requireNotNull(session).model
    val assistant get() = session?.assistant
    fun prefill(value: String) { draft = value; retry = false }
    var editing = false
        private set
    var switching = false
        private set
    private var proposed: RecorderModel? = null
    private var changeFailed = false
    private var draft = ""
    private var retry = false
    fun restoreReply(value: String) {
        draft = value
        retry = true
    }
    private var input: EditText? = null
    private var open = false
    private var onToggle: (() -> Unit)? = null
    val hasTools get() = onToggle != null
    private val keyboard = context.getSystemService(InputMethodManager::class.java)

    private fun textButton(title: String, action: () -> Unit) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        text = title
        toolStyle()
        setOnClickListener { action() }
    }
    val more = textButton("") { toggle() }.apply {
        contentDescription = "More"
        setTextColor(RecorderViews.palette(context).sub)
        setPadding(px(13), 0, px(13), 0)
    }
    val showingTools get() = open
    val hasDraft get() = draft.isNotBlank()
    val undoButton = ImageButton(context, null, android.R.attr.borderlessButtonStyle).apply {
        setImageResource(R.drawable.flow_undo)
        setColorFilter(RecorderViews.palette(context).sub)
        contentDescription = "Undo"
        minimumWidth = px(48)
        minimumHeight = px(48)
        setPadding(px(12), px(12), px(12), px(12))
        setOnClickListener { undo() }
    }
    val stopButton = textButton("Stop", stop).apply {
        stopStyle()
        contentDescription = "Stop and review recording"
    }

    fun refreshColors() {
        undoButton.setColorFilter(RecorderViews.palette(context).sub)
        stopButton.stopStyle()
        updateMore()
    }

    fun resetHeader() {
        closeKeyboard()
        more.visibility = View.GONE
        undoButton.visibility = View.GONE
        open = false
        onToggle = null
        input = null
    }

    fun closeKeyboard() {
        if (editing) {
            input?.let { keyboard.hideSoftInputFromWindow(it.windowToken, 0) }
            editing = false
        }
    }

    fun toggle() {
        if (more.visibility != View.VISIBLE) return
        open = !open
        updateMore()
        if (open) closeKeyboard()
        onToggle?.invoke()
        resize()
    }

    private fun updateMore() {
        more.contentDescription = if (open) "Less" else "More"
        more.text = ""
        more.setCompoundDrawablesRelativeWithIntrinsicBounds(if (open) R.drawable.ic_close else R.drawable.flow_more, 0, 0, 0)
        more.compoundDrawablesRelative[0]?.mutate()?.setTint(RecorderViews.palette(context).sub)
    }

    fun startSwitch() {
        if (session == null) return
        switching = true
        changeFailed = false
        proposed = null
        rerender()
    }

    fun showModels(label: (String) -> Unit, action: (String, () -> Unit) -> Unit) {
        val next = proposed
        if (next == null) {
            label("Assistant for this recording")
            label("Using ${model.name}. Your steps, corrections and pending question stay on this device.")
            if (changeFailed) label("That model’s settings changed. Choose the destination again.")
            val options = RecorderModel.available(context).filter { it != model }
            options.forEach { candidate ->
                action(candidate.name) { proposed = candidate; rerender() }
            }
            if (options.isEmpty()) label("Configure other models in Assistant settings before recording.")
        } else {
            label("Switch to ${next.name}?")
            label(if (next.endpoint.isBlank()) "Future suggestions will use the on-device model."
                else "Future requests can send your words, current step type, targets and visible control labels, positions and IDs to ${next.destination}. Labels may contain personal data.")
            label("No chat history, screenshots or saved graph will be transferred. This does not change the app default.")
            action("Use for this recording") {
                changeFailed = !requireNotNull(session).confirmSwitch(next, RecorderModel.configured(context, next.mode))
                switching = changeFailed
                proposed = null
                rerender()
            }
        }
        action("Cancel") { switching = false; proposed = null; rerender() }
    }

    /** Condition editors have their own input, but use the same compact action layout. */
    fun arrangeEditor(panel: LinearLayout, primary: Button, shortcut: Button? = null, back: Button? = null) {
        if (primary.parent === panel) primary.actionStyle(primary = true) else primary.sendStyle()
        val tools = (0 until panel.childCount).map(panel::getChildAt)
            .filter { it is Button && it !== primary && it !== shortcut && it !== back }
        hideTools(panel, tools)
    }


    /** Keep the same callbacks for compact and expanded views, including the recorder's version checks. */
    fun arrange(panel: LinearLayout, primary: Button?, canUndo: Boolean, prompt: String,
                secondary: List<Button> = emptyList(), icon: Int? = null, paired: Button? = null, showTools: () -> Unit) {
        val extras = (0 until panel.childCount).map(panel::getChildAt)
            .filter { it is Button && it !== primary && it !== paired && it !in secondary }
        extras.forEach(panel::removeView)
        primary?.actionStyle(primary = true)
        if (icon != null && paired == null) primary?.endIcon(icon)
        secondary.forEach { it.toolStyle() }
        if (paired != null && primary != null && paired !== primary) {
            panel.removeView(paired)
            panel.removeView(primary)
            pairActions(panel, paired, primary)
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setAddStatesFromChildren(true)
            background = inputBackground()
        }
        val field = EditText(context).apply {
            hint = prompt
            inputStyle()
            background = null
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            // Wrap long instructions without changing the keyboard's Send action.
            setHorizontallyScrolling(false)
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(draft)
            setSelection(text.length)
            doAfterTextChanged {
                if (input === this) {
                    draft = it.toString()
                    if (editing) post { if (input === this && isAttachedToWindow) resize() }
                }
            }
        }
        input = field
        fun edit() {
            if (input !== field || !field.isAttachedToWindow) return
            editing = true
            resize()
            field.showRecorderKeyboard { input === field && editing }
        }
        field.setOnTouchListener { _, event -> if (event.action == MotionEvent.ACTION_DOWN) edit(); false }
        field.setOnClickListener { edit() }
        fun send() {
            if (input !== field) return
            val value = field.text.toString().trim()
            if (value.isEmpty()) { edit(); return }
            if (value.length > 2000) { field.error = "Use up to 2,000 characters."; return }
            closeKeyboard()
            retry = false
            field.setText("")
            resize()
            submit(value)
        }
        field.setOnEditorActionListener { _, id, _ ->
            if (id != EditorInfo.IME_ACTION_SEND) false else { send(); true }
        }
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(textButton(if (retry) "Retry" else "Reply", ::send).apply {
            if (retry) toolStyle(filled = true) else sendStyle()
        }, LinearLayout.LayoutParams(-2, -2))
        panel.addView(row, row.rowParams())
        if (retry && session != null) panel.addView(textButton("Switch assistant", ::startSwitch))
        val start = panel.childCount
        showTools()
        extras.forEach { panel.addView(it) }
        undoButton.visibility = if (canUndo) View.VISIBLE else View.GONE
        hideTools(panel, (start until panel.childCount).map(panel::getChildAt))
    }

    fun pairActions(panel: LinearLayout, left: Button, right: Button) {
        val pair = LinearLayout(context)
        left.actionStyle()
        right.actionStyle(primary = true)
        val stack = context.resources.configuration.fontScale >= 1.35f ||
            context.resources.configuration.screenWidthDp < 316
        pair.orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        if (stack) {
            pair.addView(left, left.rowParams())
            pair.addView(right, right.rowParams())
        } else {
            pair.addView(left, LinearLayout.LayoutParams(0, -1, .42f))
            pair.addView(right, LinearLayout.LayoutParams(0, -1, .58f).apply { marginStart = left.px(8) })
        }
        panel.addView(pair, pair.rowParams())
    }

    private fun hideTools(panel: LinearLayout, tools: List<View>) {
        // Keep the same views (and any partially typed answer) while showing tools.
        val front = (0 until panel.childCount).map(panel::getChildAt).filter { it !in tools }
        var visibility = emptyList<Int>()
        tools.forEach { it.visibility = View.GONE }
        updateMore()
        more.visibility = if (tools.isEmpty()) View.GONE else View.VISIBLE
        if (tools.isEmpty()) return
        onToggle = {
            if (open) {
                visibility = front.map { it.visibility }
                front.forEach { it.visibility = View.GONE }
                keyboard.hideSoftInputFromWindow(panel.windowToken, 0)
            } else front.forEachIndexed { index, view -> view.visibility = visibility[index] }
            tools.forEach { it.visibility = if (open) View.VISIBLE else View.GONE }
            (panel.parent as? ScrollView)?.scrollTo(0, 0)
        }
    }
}

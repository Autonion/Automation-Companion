package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.widget.doAfterTextChanged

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
    private var secondary = emptyList<View>()
    private var open = false
    private var onToggle: (() -> Unit)? = null
    val hasTools get() = onToggle != null
    private val keyboard = context.getSystemService(InputMethodManager::class.java)

    private fun textButton(title: String, action: () -> Unit) = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
        text = title
        setTextColor(Color.rgb(211, 205, 255))
        textSize = 14f
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        val padding = (8 * resources.displayMetrics.density).toInt()
        setPadding(padding, 0, padding, 0)
        setOnClickListener { action() }
    }
    val more = textButton("More") { toggle() }
    val undoButton = textButton("Undo", undo)
    val stopButton = textButton("Stop", stop).apply { contentDescription = "Stop and review recording" }

    fun resetHeader() {
        closeKeyboard()
        more.visibility = View.GONE
        undoButton.visibility = View.GONE
        open = false
        secondary = emptyList()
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
        more.text = if (open) "Less" else "More"
        secondary.forEach { it.visibility = if (open) View.VISIBLE else View.GONE }
        onToggle?.invoke()
        resize()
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
                else "Future requests can send your words, current step type, targets and visible control labels, positions and IDs to ${android.net.Uri.parse(next.endpoint).host ?: next.name}. Labels may contain personal data.")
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
    fun arrangeEditor(panel: LinearLayout, primary: Button, shortcut: Button? = null) {
        emphasize(primary)
        val tools = (0 until panel.childCount).map(panel::getChildAt)
            .filter { it is Button && it !== primary && it !== shortcut }
        hideTools(panel, shortcut ?: primary, tools)
    }

    private fun emphasize(primary: Button) {
        primary.setTextColor(Color.WHITE)
        primary.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.rgb(90, 74, 181))
            cornerRadius = 14 * context.resources.displayMetrics.density
        }
    }

    /** Keep the same callbacks for compact and expanded views, including the recorder's version checks. */
    fun arrange(panel: LinearLayout, primary: Button?, canUndo: Boolean, prompt: String, showTools: () -> Unit) {
        val extras = (0 until panel.childCount).map(panel::getChildAt)
            .filter { it is Button && it !== primary }
        extras.forEach(panel::removeView)
        primary?.let(::emphasize)
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val field = EditText(context).apply {
            setSingleLine()
            hint = prompt
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(draft)
            setSelection(text.length)
            doAfterTextChanged { if (input === this) draft = it.toString() }
        }
        input = field
        fun edit() {
            if (input !== field || !field.isAttachedToWindow) return
            editing = true
            resize()
            field.post {
                if (input === field && editing) {
                    field.requestFocus()
                    keyboard.showSoftInput(field, 0)
                }
            }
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
        row.addView(textButton(if (retry) "Retry" else "Reply", ::send))
        panel.addView(row)
        if (retry && session != null) panel.addView(textButton("Switch assistant", ::startSwitch))
        val start = panel.childCount
        showTools()
        extras.forEach { panel.addView(it) }
        undoButton.visibility = if (canUndo) View.VISIBLE else View.GONE
        hideTools(panel, row, (start until panel.childCount).map(panel::getChildAt))
    }

    private fun hideTools(panel: LinearLayout, row: View, tools: List<View>) {
        secondary = tools
        secondary.forEach { it.visibility = View.GONE }
        more.text = "More"
        more.visibility = View.VISIBLE
        onToggle = {
            if (open) panel.post { if (open) (panel.parent as? ScrollView)?.smoothScrollTo(0, row.bottom) }
            else (panel.parent as? ScrollView)?.scrollTo(0, 0)
        }
    }
}

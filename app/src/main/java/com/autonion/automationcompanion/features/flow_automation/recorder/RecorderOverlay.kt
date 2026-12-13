package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.graphics.*
import android.os.SystemClock
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import com.autonion.automationcompanion.AccessibilityFeature
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.ScreenCaptureProvider
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity
import kotlinx.coroutines.*
import com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement
import com.autonion.automationcompanion.features.flow_automation.engine.executors.VisualTriggerNodeExecutor
import java.io.File
import java.util.UUID

/** Owned by one editor. Every capture, write and dispatch starts in a button listener. */
internal class RecorderOverlay(
    private val service: AccessibilityService,
    private var pkg: String,
    private val manualHint: String,
    private val model: RecorderModel?,
    targets: List<String>,
    private val message: MessageRecording?,
    private val search: SearchRecording?,
    steps: List<GuideStep>,
    destinations: Map<String, String>,
    private val onAdd: (FlowNode, AssistedBranch?) -> FlowNode,
    private val onConditionChange: (FlowNode, AssistedBranch) -> FlowNode,
    private val searchBranchSteps: (String?, String, String) -> Pair<ScreenMLNode, InputNode>,
    private val onChooseNode: suspend (Boolean) -> FlowNode?,
    private val onFinish: () -> Unit
) : AccessibilityFeature {
    companion object {
        private var active: RecorderOverlay? = null
        fun forGrant(id: String?) = active?.takeIf { it.id == id && it.requestingGrant }
    }

    private val id = UUID.randomUUID().toString()
    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var capture: ScreenCaptureProvider? = null
    private var requestingGrant = false
    private var snapshot: RecorderSnapshot? = null
    private var selected: RecorderControl? = null
    private var previewTap = false
    private var focusImageId: String? = null
    private var fieldWasFocused = false
    private var saved: Pair<FlowNode, WindowStamp>? = null
    private var editorOpen = false
    private var manualStep: FlowNode? = null
    private var configuredStepPending = false
    private class BranchEditor(val title: String, val sourceId: String?, val suggested: MissingTargetAction, val save: suspend (AssistedBranch) -> Unit) {
        var writing = false
        var description = ""
        var request: BranchDescription? = null
        var options: List<FlowNode> = emptyList()
        var proposed: FlowNode? = null
        var nextStep: FlowNode? = null
    }
    private var branchEditor: BranchEditor? = null
    private var status = ""
    private val assistant = model?.let { RecorderAssistant { system, input -> it.reply(service, system, input) } }
    private val plan = if (steps.isEmpty()) null else GuidedPlanReview(service, steps, destinations,
        { pkg }, { pkg = it }, requireNotNull(assistant), ::appendReviewed, { hidePanel() },
        { node, stamp -> testStep(node, stamp, hidePanel()) }, ::pickElement)
    private val targets = (search?.targets ?: message?.targets ?: targets).toMutableList()
    private var stepIndex = 0
    private var recipient = message?.recipient.orEmpty()
    private var messageText = message?.text.orEmpty()
    private var matchingChoices: List<RecorderControl>? = null
    private var openChat: RecordedChatTitle? = null
    private var previewedRecipient: RecordedSelector? = null
    private var recordedField: RecordedMessage? = null
    private var pending = false
    private var pendingNode: FlowNode? = null
    private var intermediate = false
    private var suggestedHome = false
    private var recoveryAdded = false
    private var lastElement: FlowNode? = null
    private var lastSavedStep: FlowNode? = null
    private var observedRecovery: MissingTargetAction? = null
    private var suggestedRecovery = MissingTargetAction.WAIT
    private var resultAppearedAfterRetry = false
    private var rememberControl = false
    private var userIdentified = false
    private enum class Entry { CHAT_NAME, TARGET, ADD_TARGET, DRAFT }
    private var entry: Entry? = null
    private val choosingRecipient get() = message != null && stepIndex == 0
    private val typing get() = message != null && stepIndex == 1 && stepIndex < targets.size && !intermediate
    private val sending get() = message?.draftOnly == false && stepIndex == 2 && !intermediate
    private val searchField get() = search != null && stepIndex == 1 && !intermediate
    private val searchResult get() = search?.selectResult == true && stepIndex == 2 && !intermediate
    private val needsField get() = typing || searchField
    private val hint get() = if (assistant == null) manualHint else if (choosingRecipient && recipient.isNotBlank()) recipient
        else targets.getOrNull(stepIndex).orEmpty()
    private val nextHint get() = if (intermediate) hint else targets.getOrNull(stepIndex + 1)
    private val candidates: List<RecorderControl> get() = snapshot?.let { if (needsField) it.fields else it.controls }.orEmpty()
    private var searching = false
    private var browse = false
    private var dismissedControls = emptySet<RecordedSelector>()
    private var cropAfterGrant: Pair<RecordedSelector, Rect>? = null
    private var atTop = true
    private var atRight = true
    private var savedBounds: Rect? = null
    private var highlight: View? = null
    private var renderVersion = 0
    private val panel = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setBackgroundColor(Color.rgb(32, 39, 47))
    }
    private val scroll = ScrollView(service).apply { addView(panel) }
    private val displays = service.getSystemService(DisplayManager::class.java)
    @Suppress("DEPRECATION")
    private fun displayGeometry(): Triple<Int, Int, Int> {
        val size = Point()
        wm.defaultDisplay.getRealSize(size)
        return Triple(size.x, size.y, wm.defaultDisplay.rotation)
    }
    private var geometry = displayGeometry()
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || active !== this@RecorderOverlay) return
            val updated = displayGeometry()
            if (geometry == updated) return
            geometry = updated
            requestingGrant = false
            cropAfterGrant = null
            if (capture != null) {
                capture = null
                service.stopService(Intent(service, RecorderProjectionService::class.java))
            }
            reset("Display changed. Find the target again.")
        }
    }

    private var collapsed = model != null
    private val orb = TextView(service).apply {
        text = "✦"
        gravity = Gravity.CENTER
        textSize = 24f
        setTextColor(Color.WHITE)
        background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(91, 103, 226), Color.rgb(58, 52, 127))).apply { shape = 1 }
        isFocusable = true
        setOnClickListener { collapsed = !collapsed; sizePanel() }
    }
    private val cue = TextView(service).apply {
        setTextColor(Color.WHITE)
        textSize = 14f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(8), 0, dp(6), 0)
        setOnClickListener { orb.performClick() }
    }
    private val dock = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(32, 39, 47))
        addView(LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(orb, dp(48), dp(48))
            addView(cue, LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(scroll)
    }

    private fun dp(value: Int) = (service.resources.displayMetrics.density * value).toInt()

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END }

    fun show() {
        check(active == null) { "Finish the other recording first." }
        attachPanel()
        active = this
        displays.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        AccessibilityRouter.register(this)
        render()
    }

    fun onAppOpened() {
        if (assistant == null) return
        if (plan != null) { work { awaitTarget(); plan.inspect() }; return }
        if (targets.isEmpty()) {
            status = "The app is set as Start. Your flow is ready to review."
            render()
        } else if (choosingRecipient && recipient.isBlank()) {
            status = "Which chat should I open? Enter the name or choose a visible chat."
            render()
        } else findWithModel(waitForLaunch = true)
    }

    private suspend fun awaitTarget() = RecorderWindow.awaitForeground(pkg)

    private fun findWithModel(waitForLaunch: Boolean = false) = work { searchScreen(waitForLaunch) }

    private suspend fun continueGuidance(approved: Pair<FlowNode, WindowStamp>?) {
        if (approved != null) {
            clearSelection()
            val after = hidePanel()
            val result = testStep(approved.first, approved.second, after)
            if (result is NodeResult.Failure) error(result.reason)
            if (result is NodeResult.NoImageMatch) error("The selected image was not found.")
        } else if (typing) {
            val recorded = requireNotNull(recordedField)
            val scan = RecorderWindow.scan(pkg, chatTitle = recorded.title.label)
            check(RecordedEditor.draft(scan, recorded) == MessageDraft.APPROVED) {
                "I’m still waiting for the approved text in the selected chat."
            }
        }
        pending = false
        pendingNode = null
        if (!intermediate) { stepIndex++; fieldWasFocused = false }
        intermediate = false
        dismissedControls = emptySet()
        clearSelection()
        if (stepIndex < targets.size) {
            searchScreen(waitForLaunch = true)
        } else status = "Your recorded steps are ready to review."
    }

    private suspend fun searchScreen(waitForLaunch: Boolean = false) {
        val guide = assistant ?: return
        clearSelection()
        browse = false
        searching = true
        status = "I’m looking for $hint…"
        render()
        try {
            if (waitForLaunch) awaitTarget()
            val scan = try {
                RecorderWindow.scan(pkg, chatTitle = recipient.takeIf { typing || sending }, discoverChat = choosingRecipient)
            } catch (changed: RecorderWindowChanged) {
                // A launch animation can replace the window during the protection check.
                // No candidates have been sent or shown at this point.
                if (!waitForLaunch) throw changed
                awaitTarget()
                RecorderWindow.scan(pkg, chatTitle = recipient.takeIf { typing || sending }, discoverChat = choosingRecipient)
            }
            snapshot = scan
            if (search != null && stepIndex == 0 && !intermediate && scan.fields.any { it.isSearchBox() }) {
                stepIndex++
                status = "The search field is already open."
            }
            if (needsField && fieldWasFocused) {
                val field = scan.fieldAfterImageTap()
                if (field != null && field.selector !in dismissedControls) {
                    selected = field
                    previewTap = true
                    status = "The image tap focused this field. Review the text to enter."
                    return
                }
                if (field == null) {
                    status = "Android didn’t expose a focused input after the tap. Open its keyboard or choose the field in Screen Understanding."
                    return
                }
            }
            if (searchResult) {
                fun results() = candidates.filter { !it.isTextField && requireNotNull(search).matchesResult(it.selector) &&
                    it.selector !in dismissedControls }
                var matches = results()
                val initiallyMissing = matches.isEmpty()
                val deadline = SystemClock.elapsedRealtime() + 6000L
                while (matches.isEmpty() && waitForLaunch && SystemClock.elapsedRealtime() < deadline) {
                    delay(400)
                    snapshot = RecorderWindow.scan(pkg)
                    matches = results()
                }
                resultAppearedAfterRetry = initiallyMissing && matches.isNotEmpty()
                matchingChoices = matches.takeIf { it.isNotEmpty() }
                selected = matches.singleOrNull()
                previewTap = selected != null
                status = when (matches.size) {
                    0 -> "I couldn’t find a result matching “${search?.query}” yet. Retry after results load or show me a result."
                    1 -> "I found “${matches.single().selector.title}”. Save this result or add a condition for replay."
                    else -> "Which result should the flow open for “${search?.query}”?"
                }
                return
            }
            val available = candidates.filter { (needsField || !it.isTextField) &&
                (!sending || it.selector.sendControl() != SendControl.INCOMING) &&
                it.selector !in dismissedControls }
            if (search != null && stepIndex == 0 && !intermediate && !suggestedHome &&
                available.none { it.isSearchControl() }) {
                val home = available.singleOrNull { it.selector.title.equals("Home", true) && !it.node.isSelected }
                if (home != null) {
                    intermediate = true
                    suggestedHome = true
                    selected = home
                    previewTap = true
                    status = "I can see Home here. Shall we open it and look for Search there?"
                    return
                }
            }
            if (choosingRecipient) {
                openChat = scan.openChat(recipient)
                if (openChat != null) {
                    status = "“${openChat?.label}” is already open. Is this the chat you meant?"
                    return
                }
                previewedRecipient = null
                if (recipient.isBlank()) {
                    status = "Which chat should I open? Enter the name or choose a visible chat."
                    return
                }
                val matches = available.filter { it.rowName?.let { name -> RecorderHints.nameMatches(recipient, name) } == true }
                android.util.Log.d("RecorderGuide", "Visible recipient matches: ${matches.size}")
                if (matches.isNotEmpty()) {
                    matchingChoices = matches
                    if (matches.size == 1) proposeRecipient(matches.single())
                    else status = "I found ${matches.size} matches for “$recipient”. Which chat did you mean?"
                    return
                }
            }
            val learned = if (choosingRecipient) null else RecorderCorrections.match(service, pkg, hint, available)
            if (sending && learned == null) {
                val outgoing = available.filter { it.selector.sendControl() == SendControl.OUTGOING }
                    .ifEmpty { available.filter { it.selector.sendControl() == SendControl.SEND } }
                if (outgoing.isNotEmpty()) {
                    matchingChoices = outgoing
                    selected = outgoing.singleOrNull()
                    previewTap = selected != null
                    status = if (previewTap) "I found the outgoing Send button. Review it before saving."
                        else "I found several Send buttons. Which one should the flow use?"
                    return
                }
            }
            val candidates = available.sortedByDescending { RecorderHints.score(hint, it.selector) }
            val allOptions = candidates.mapIndexed { index, control ->
                val s = control.selector
                ControlOption(index, s.title, s.role.substringAfterLast('.'),
                    location(control, scan.stamp), s.parentId.orEmpty().substringAfterLast('/'),
                    s.resourceId.orEmpty().substringAfterLast('/'))
            }
            val navigation = if (message == null && !needsField) NavigationControls(hint) else null
            val exact = if (learned == null) navigation?.exact(allOptions).orEmpty() else emptyList()
            if (exact.size > 1) {
                RecorderWindow.verify(pkg, scan.stamp)
                matchingChoices = exact.map { candidates[it.id] }
                status = "I found ${exact.size} controls matching “$hint”. Which one did you mean?"
                android.util.Log.d("RecorderGuide", "Navigation matches require a choice (count=${exact.size})")
                return
            }
            val options = allOptions.asSequence().filter { navigation?.eligible(it) != false }.take(24).map {
                it.copy(label = it.label.take(72), role = it.role.take(32), parent = it.parent.take(40), resource = it.resource.take(40))
            }.toList()
            val namedField = if (searchField) available.filter { it.isSearchBox() }.singleOrNull() else null
            val index = exact.singleOrNull()?.id ?: if (learned == null && namedField == null) guide.locate(hint, options) else null
            if (navigation != null) {
                val result = when {
                    learned != null -> "remembered"
                    exact.isNotEmpty() -> "exact"
                    index == null -> "no match"
                    else -> "model suggestion"
                }
                android.util.Log.d("RecorderGuide", "Navigation step ${stepIndex + 1}/${targets.size}: $result (visible=${available.size}, shortlist=${options.size})")
            }
            RecorderWindow.verify(pkg, scan.stamp)
            val onlyField = namedField ?: if (typing && scan.titles.isNotEmpty()) available.singleOrNull() else null
            if (index == null && learned == null && onlyField == null) {
                status = if (dismissedControls.isNotEmpty()) "I couldn’t verify another match for $hint. Can you show me the right one?"
                    else "I couldn’t find $hint among the visible controls. Can you show me where it is?"
            } else {
                val proposal = learned ?: index?.let(candidates::get) ?: requireNotNull(onlyField)
                val fresh = RecorderWindow.scan(pkg, scan.stamp, recipient.takeIf { typing || sending })
                snapshot = fresh
                if (learned != null) check(RecorderCorrections.match(service, pkg, hint, this.candidates) != null) {
                    "The remembered control is no longer unique. Show me which one to use."
                }
                val live = if (needsField) fresh.matchingFields(proposal.selector) else fresh.matchingControls(proposal.selector)
                selected = live.singleOrNull() ?: live.singleOrNull { it.selector == proposal.selector && it.bounds == proposal.bounds }
                check(selected != null) { "The suggested control changed. Try a fresh search." }
                if (choosingRecipient && selected?.rowName != null) {
                    proposeRecipient(requireNotNull(selected))
                    return
                }
                previewTap = learned != null || exact.isNotEmpty() || index?.let { allOptions[it].supportsName(hint) } == true || onlyField != null
                status = if (learned != null) "I found the $hint control you taught me."
                    else if (previewTap) "I found “${proposal.selector.title}”. Review it before saving."
                    else "I couldn’t find $hint by name. Could the highlighted “${proposal.selector.title}” be what you meant?"
            }
        } finally { if (job === currentCoroutineContext()[Job]) searching = false }
    }

    override fun onServiceDisconnected() { finish() }

    override fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (editorOpen || branchEditor != null || manualStep != null || configuredStepPending) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName != service.packageName &&
            (snapshot != null || saved != null)) reset(if (pending)
                "The screen changed. If you completed this step, continue so I can check the new screen."
                else "Window changed. Check the current screen.", keepRecipientPreview = true)
    }

    private fun clearSelection() {
        savedBounds = null
        matchingChoices = null
        openChat = null
        rememberControl = false
        userIdentified = false
        removeHighlight()
        snapshot = null
        selected = null
        saved = null
        previewTap = false
        panel.removeAllViews()
    }

    private fun reset(message: String, keepRecipientPreview: Boolean = false) {
        job?.cancel()
        job = null
        if (!keepRecipientPreview) previewedRecipient = null
        clearSelection()
        searching = false
        browse = false
        status = message
        if (active === this) {
            dock.visibility = View.VISIBLE
            render()
        }
    }

    fun close() {
        if (active !== this) return
        active = null
        requestingGrant = false
        cropAfterGrant = null
        scope.cancel()
        displays.unregisterDisplayListener(displayListener)
        AccessibilityRouter.unregister(this)
        clearSelection()
        runCatching { wm.removeViewImmediate(dock) }
        service.stopService(Intent(service, RecorderProjectionService::class.java))
    }

    private fun finish() { close(); onFinish() }

    private fun work(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        // Assign the job before executing even a synchronous action.
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (branchEditor == null) clearSelection(); status = e.message ?: "Try a fresh scan." }
            finally {
                if (active === this@RecorderOverlay && currentCoroutineContext().isActive) {
                    job = null
                    if (!requestingGrant) {
                        dock.visibility = View.VISIBLE
                        render()
                    }
                }
            }
        }
        job = task
        for (i in 0 until panel.childCount) {
            val control = panel.getChildAt(i)
            if (control is Button && control.tag != true) control.isEnabled = false
        }
        task.start()
    }

    private fun label(value: String): TextView = TextView(service).apply {
        text = value
        setTextColor(Color.WHITE)
        textSize = 15f
        panel.addView(this)
    }

    private fun button(value: String, allowWhileBusy: Boolean = false, press: () -> Unit) {
        val version = renderVersion
        panel.addView(Button(service).apply {
            text = value
            isAllCaps = false
            tag = allowWhileBusy
            isEnabled = allowWhileBusy || job?.isActive != true
            setOnClickListener { if (active === this@RecorderOverlay && version == renderVersion && (allowWhileBusy || job?.isActive != true)) press() }
        })
    }

    private suspend fun pickElement(stamp: WindowStamp, options: List<Pair<String, Rect>>): Int? {
        check(options.isNotEmpty()) { "This app exposes no matching elements here. Try an image target or open the intended screen." }
        editorOpen = true
        try {
            hidePanel()
            val bitmap = RecorderWindow.editorBitmap(pkg, stamp)
            val elements = options.mapIndexed { index, (title, bounds) ->
                UIElement(index.toString(), title, 1f, RectF(bounds), text = title, source = "accessibility")
            }
            val picked = RecorderNodeEditor.open(service, bitmap, elements, hint.ifBlank { "Select element" })
            awaitTarget()
            return picked?.toIntOrNull()?.takeIf { it in options.indices }
        } finally {
            editorOpen = false
            if (job == null && active === this@RecorderOverlay) render()
        }
    }

    private fun chooseOnScreen(asIntermediate: Boolean = false) = work { selectElement(asIntermediate) }

    private suspend fun selectElement(asIntermediate: Boolean) {
        val oldChoice = selected
        val oldIntermediate = intermediate
        intermediate = asIntermediate
        awaitTarget()
        val chat = recipient.takeIf { typing || sending }
        val current = RecorderWindow.scan(pkg, chatTitle = chat)
        val options = if (needsField) current.fields else current.controls.filter {
            !sending || it.selector.sendControl() != SendControl.INCOMING
        }
        snapshot = current
        val choice = pickElement(current.stamp, options.map { (it.rowName.takeIf { choosingRecipient && !asIntermediate } ?: it.selector.title) to it.bounds })
        val fresh = RecorderWindow.scan(pkg, chatTitle = chat)
        snapshot = fresh
        if (choice == null) {
            intermediate = oldIntermediate
            selected = oldChoice?.let { if (needsField) fresh.field(it.selector) else fresh.matchingControls(it.selector).singleOrNull() }
            saved = saved?.let { it.first to fresh.stamp }
            if (saved != null && selected == null) snapshot = null
            status = "Selection cancelled."
            return
        }
        clearSelection()
        snapshot = fresh
        previewedRecipient = null
        browse = true
        val target = selectorFor(options[choice])
        val chosen = if (needsField) fresh.field(target) else fresh.matchingControls(target).singleOrNull()
        checkNotNull(chosen) { "That element changed or has multiple matches. Select it again or use an image." }
        if (choosingRecipient && !intermediate && chosen.rowName != null) proposeRecipient(chosen)
        else {
            selected = chosen
            userIdentified = true
            previewTap = true
            status = "Use “${chosen.selector.title}” for this step?"
        }
    }

    private fun proposeRecipient(control: RecorderControl) {
        previewedRecipient = null
        selected = control
        intermediate = false
        previewTap = true
        status = "I found “${control.rowName}”. Is this the chat you meant?"
    }

    private fun selectorFor(control: RecorderControl) =
        if (choosingRecipient && !intermediate) control.rowSelector() ?: control.selector else control.selector

    private suspend fun confirmRecipient(control: RecorderControl, scan: RecorderSnapshot) {
        val target = selectorFor(control)
        val fresh = RecorderWindow.scan(pkg, scan.stamp)
        check(fresh.matchingControls(target).size == 1) { "This chat changed or has a duplicate name. Choose it again." }
        commit(ScreenMLNode(label = "Open chat", mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = target),
            fresh.stamp, continueNow = true)
        continueGuidance(requireNotNull(saved))
    }

    private fun inspectOpenChat() = work {
        clearSelection()
        intermediate = false
        awaitTarget()
        val fresh = RecorderWindow.scan(pkg, discoverChat = true)
        openChat = fresh.openChat(recipient.ifBlank { previewedRecipient?.chatRowName.orEmpty() })
        snapshot = fresh
        status = openChat?.let { "“${it.label}” is already open. Is this the chat you meant?" }
            ?: "I couldn’t verify an open chat. Check the displayed name and message field."
    }

    private fun enterTarget(mode: Entry) {
        val input = EditText(service).apply {
            setSingleLine()
            hint = when {
                mode == Entry.DRAFT -> "Draft text for $recipient"
                mode == Entry.CHAT_NAME && choosingRecipient -> "Full or partial chat name"
                mode == Entry.CHAT_NAME -> "Displayed chat title"
                else -> "Visible control to find"
            }
            setText(when (mode) { Entry.CHAT_NAME -> recipient; Entry.TARGET -> this@RecorderOverlay.hint; else -> "" })
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
        }
        panel.addView(input)
        input.post {
            if (entry == mode && input.isAttachedToWindow) {
                input.requestFocus()
                service.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        fun closeInput() {
            entry = null
            service.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(input.windowToken, 0)
        }
        button(when (mode) {
            Entry.CHAT_NAME -> "Use this name"
            Entry.DRAFT -> "Find the message field"
            else -> "Use this target"
        }) {
            val name = input.text.toString().trim()
            val draft = if (mode == Entry.DRAFT) draftReply(name) else null
            if (mode == Entry.DRAFT && draft == null) {
                input.error = "Enter the draft or quote the words to type."
            } else if (draft != null || name.length in 1..120) {
                closeInput()
                when (mode) {
                    Entry.CHAT_NAME -> { previewedRecipient = null; recipient = name }
                    Entry.TARGET -> targets[stepIndex] = name
                    Entry.ADD_TARGET, Entry.DRAFT -> {
                        if (draft != null) messageText = draft
                        targets.add(if (draft != null) "message input" else name)
                        if (pendingNode != null) {
                            stepIndex--
                            pending = true
                        }
                    }
                }
                dismissedControls = emptySet()
                if (pending) { status = "Complete the saved step to look for $nextHint."; render() }
                else findWithModel(waitForLaunch = true)
            } else input.error = "Enter 1–120 characters."
        }
        button("Cancel") { closeInput(); render() }
    }

    private fun attachPanel() {
        if (dock.parent != null) return
        val layout = params(minOf(dp(318), service.resources.displayMetrics.widthPixels), -2)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            layout.setFitInsetsTypes(0)
            layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            layout.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
        dock.setOnApplyWindowInsetsListener { view, insets ->
            view.post { if (dock.isAttachedToWindow) sizePanel(resetScroll = false) }
            view.onApplyWindowInsets(insets)
        }
        wm.addView(dock, layout)
    }

    private fun render() {
        if (editorOpen || requestingGrant) return
        attachPanel()
        renderVersion++
        panel.removeAllViews()
        removeHighlight()
        branchEditor?.let { drawBranch(it); sizePanel(); return }
        manualStep?.let { node ->
            label("Use “${node.label}” for this step?")
            button(if (node is LaunchAppNode) "Save and open app" else "Save node") {
                work {
                    if (node is LaunchAppNode) {
                        val intent = checkNotNull(service.packageManager.getLaunchIntentForPackage(node.appPackageName))
                        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        RecorderWindow.awaitForeground(node.appPackageName)
                    }
                    if (plan != null) plan.acceptConfigured(node) else {
                        appendReviewed(node)
                        if (node is LaunchAppNode) pkg = node.appPackageName
                        if (!intermediate && message == null && stepIndex < targets.size) stepIndex++
                        intermediate = false
                    }
                    manualStep = null
                    clearSelection()
                    dismissedControls = emptySet()
                    configuredStepPending = true
                    status = "Node saved. Continue when the app shows the screen for the next step."
                }
            }
            button("Choose again") { work { manualStep = chooseNativeNode() } }
            button("Cancel") { manualStep = null; render() }
            sizePanel()
            return
        }
        if (configuredStepPending) {
            label(status)
            button("Continue on this screen") { work {
                configuredStepPending = false
                status = ""
                if (plan != null) plan.inspect() else if (assistant != null && stepIndex < targets.size) searchScreen()
            } }
            button("Finish · review graph") { finish() }
            sizePanel()
            return
        }
        val complete = assistant != null && entry == null && !pending && (plan?.complete ?: (stepIndex >= targets.size))
        val finalElement = lastElement.takeIf { complete }
        if (complete && message?.chatOnly == true && messageText.isEmpty() && recipient.isNotBlank()) {
            button("Add an unsent draft for $recipient") { entry = Entry.DRAFT; render() }
        }
        if (finalElement != null) {
            val name = requireNotNull(finalElement.conditionTarget)
            if (recoveryAdded) {
                label("Condition added. You can edit its connection and destination on the graph.")
            } else {
                label("Add a condition for “$name”?")
                label(when (suggestedRecovery) {
                    MissingTargetAction.SWIPE_UP -> "You used a swipe to reach this element. Swipe up and check again if it’s missing?"
                    MissingTargetAction.WAIT -> if (resultAppearedAfterRetry) "This element appeared after a recheck. Wait and try again if it’s missing?"
                        else "If this element is missing on replay, you can wait or swipe and check again."
                })
                button("Add condition") {
                    editCondition(name, suggestedRecovery, finalElement.id) { rule ->
                        lastElement = onConditionChange(finalElement, rule)
                        recoveryAdded = true
                        status = "Condition saved."
                    }
                }
            }
            button("Finish · review graph") { finish() }
        }
        if (!complete && assistant != null && lastElement != null && lastSavedStep?.id == lastElement?.id && !recoveryAdded) {
            val source = requireNotNull(lastElement)
            button("Add condition to " + source.label) {
                editCondition(requireNotNull(source.conditionTarget), suggestedRecovery, source.id) { rule ->
                    lastElement = onConditionChange(source, rule)
                    recoveryAdded = true
                    status = "Condition saved."
                }
            }
        }
        if (assistant != null && stepIndex < targets.size) label("Current step · $hint")
        if (status.isNotEmpty()) label(status)
        val scan = snapshot
        val chosen = selected
        if (!complete && assistant != null && !pending && !searching && entry == null) {
            button("Choose a Flow Builder node") { work {
                val live = plan?.canPickElement ?: (hint.isNotBlank() && !sending)
                val node = chooseNativeNode(live) ?: return@work
                when {
                    live && node is ScreenMLNode && plan != null -> plan.selectOnScreen()
                    // Stay in the same job so the orb stays off screen between the two editors.
                    live && node is ScreenMLNode -> selectElement(intermediate)
                    live && node is VisualTriggerNode -> requestImage(plan?.proposedControl ?: selected, null)
                    else -> manualStep = node
                }
            } }
        }
        if (plan != null) {
            plan.draw({ label(it) }, { title, action -> button(title) { status = ""; work(action) } },
                ::imageButton,
                { title, save -> button("Add condition") { editCondition(title, save = save) } })
            if (finalElement == null) button("Finish · review graph") { finish() }
            button("Move assistant") { atTop = !atTop; atRight = !atRight; render() }
            sizePanel()
            return
        }
        when {
            entry != null -> enterTarget(requireNotNull(entry))
            searching -> button("Cancel search", allowWhileBusy = true) { reset("Search cancelled.") }
            pending -> {
                val next = nextHint.orEmpty()
                saved?.let { approved ->
                    button(if (searchField) "Submit the search and find results" else if (typing) "Enter the text and find $next" else "Test this tap and find $next") {
                        work { continueGuidance(approved) }
                    }
                }
                if (saved == null) pendingNode?.let { node ->
                    button("Retry this step on this screen") {
                        work { continueGuidance(node to RecorderWindow.stamp(pkg)) }
                    }
                }
                if (!searchField) button("I completed this step · continue") { work { continueGuidance(null) } }
            }
            openChat != null && scan != null -> {
                val title = requireNotNull(openChat)
                val row = previewedRecipient?.takeIf { it.chatRowName.equals(title.label, true) }
                label(if (row != null) "Save the previously previewed chat tap for replay."
                    else "Continue from this chat. Replay must reach it before entering text.")
                button(if (row != null) "Save chat step and continue" else "Yes, use this open chat") {
                    work {
                        val fresh = RecorderWindow.scan(pkg, scan.stamp, discoverChat = true)
                        check(fresh.openChat(title.label) == title) { "The open chat changed. Check it again." }
                        if (row != null) appendReviewed(ScreenMLNode(label = "Open chat", mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = row))
                        previewedRecipient = null
                        recipient = title.label
                        intermediate = false
                        continueGuidance(null)
                    }
                }
                button("Choose a different chat") { chooseOnScreen() }
            }
            chosen != null && scan != null -> {
                highlight(chosen.bounds)
                label(detail(chosen, scan.stamp))
                if (!previewTap) button(if (assistant != null && !browse) "Yes, use this control" else "Tap") {
                    userIdentified = true
                    previewTap = true
                    status = ""
                    render()
                }
                else {
                    val target = selectorFor(chosen)
                    val unique = if (needsField) scan.field(target) != null && (target.identifiable || target.requiresFocus)
                        else target.identifiable && scan.matchingControls(target).size == 1
                    if (unique && choosingRecipient && !intermediate && chosen.rowName != null)
                        button("Yes, open this chat") { work { confirmRecipient(chosen, scan) } }
                    if (unique && assistant != null && !needsField && !sending) {
                        button("Save step") { work { saveSelector(chosen, scan) } }
                        button("Add condition") { editCondition(target.title) { rule -> saveSelector(chosen, scan, rule) } }
                    }
                    if (!unique) label("Choose a control with a unique label or ID.")
                    else if (assistant == null) button("Save UI element") { work { saveSelector(chosen, scan) } }
                    else button(if (needsField) "Preview text entry" else "UI element · preview") { selectorPreview(chosen, scan) }
                    if (message == null || typing || intermediate) imageButton(chosen, scan.stamp)
                }
                if (assistant != null && !browse) button("That’s not it · look again") {
                    dismissedControls = dismissedControls + chosen.selector
                    if (search != null && stepIndex == 0) intermediate = false
                    findWithModel()
                } else button("Reject and choose another") {
                    if (assistant != null) {
                        dismissedControls = dismissedControls + chosen.selector
                        findWithModel()
                    } else { previewTap = false; selected = null; render() }
                }
            }
            scan != null && (assistant == null || browse || matchingChoices != null) -> {
                button(if (assistant == null) "Open Screen Understanding" else "Select in Screen Understanding") { chooseOnScreen(intermediate) }
                if (message == null || typing || intermediate) imageButton(null, scan.stamp)
            }
            else -> {
                saved?.takeUnless { message != null && stepIndex >= targets.size }?.let { approved ->
                    val (node, stamp) = approved
                    button("Test this tap") {
                        saved = null
                        work {
                            render()
                            val after = hidePanel()
                            val result = testStep(node, stamp, after)
                            if (result == NodeResult.Success) pendingNode = null
                            status = when (result) {
                                is NodeResult.Failure -> result.reason
                                is NodeResult.NoImageMatch -> "The selected image was not found."
                                else -> "Tap completed."
                            }
                        }
                    }
                }
                if (assistant == null || ((message == null || typing) && hint.isNotBlank())) imageButton(null, null)
            }
        }
        if (entry == null && !pending && !searching && assistant != null && hint.isNotBlank()) {
            if ((choosingRecipient || typing) && !intermediate) button(if (choosingRecipient) "Enter chat name" else "Change expected chat title") {
                clearSelection(); entry = Entry.CHAT_NAME; render()
            }
            if (message == null && search == null && chosen == null && scan != null) button("Describe this control differently") {
                clearSelection(); entry = Entry.TARGET; render()
            }
            if (!choosingRecipient || recipient.isNotEmpty()) button("Find $hint on this screen") {
                intermediate = false
                findWithModel()
            }
            if (!browse && matchingChoices == null) button(if (choosingRecipient) "Choose a visible chat" else "Show me where it is") { chooseOnScreen() }
            if (choosingRecipient && openChat == null) button("I’ve opened the chat") { inspectOpenChat() }
            if (!intermediate && (chosen == null || choosingRecipient)) button("Record a tap to reach $hint") { chooseOnScreen(asIntermediate = true) }
            if (intermediate && !pending) button("Return to $hint") {
                intermediate = false
                reset("Ready to find $hint.")
            }
        }
        if (entry == null && assistant != null && message == null && search == null && stepIndex == targets.size)
            button("Find another control") { entry = Entry.ADD_TARGET; render() }
        if (assistant == null && scan == null) button("Open Screen Understanding") { chooseOnScreen() }
        if (scan != null && !searching) button("Cancel selection") { reset("") }
        if (finalElement == null) button("Finish · review graph", allowWhileBusy = searching) { finish() }
        button("Move assistant") {
            atTop = !atTop
            atRight = !atRight
            render()
        }
        sizePanel()
    }

    private fun usableDisplay(): Rect {
        val area = Rect(0, 0, geometry.first, geometry.second)
        if (android.os.Build.VERSION.SDK_INT < 30) return area
        val metrics = wm.currentWindowMetrics
        area.set(metrics.bounds)
        val bars = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        area.inset(bars.left, bars.top, bars.right, bars.bottom)
        val ime = dock.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        area.bottom = minOf(area.bottom, metrics.bounds.bottom - ime)
        // Non-focusable accessibility overlays do not always receive the app keyboard's insets.
        service.windows.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY &&
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let {
            val keyboard = Rect().also(it::getBoundsInScreen)
            if (keyboard.left <= area.left && keyboard.right >= area.right && keyboard.top > area.top &&
                keyboard.bottom >= area.bottom) area.bottom = minOf(area.bottom, keyboard.top)
        }
        return area
    }

    private fun sizePanel(resetScroll: Boolean = true) {
        val size = dock.layoutParams as WindowManager.LayoutParams
        val area = usableDisplay()
        if (area.isEmpty) return
        val before = WindowManager.LayoutParams().also { it.copyFrom(size) }
        size.width = minOf(dp(if (collapsed) 220 else 318), area.width())
        scroll.visibility = if (collapsed) View.GONE else View.VISIBLE
        cue.text = if (collapsed) ((0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>().firstOrNull { it !is Button && !it.text.startsWith("Current step") }?.text
            ?: hint.ifBlank { "Review step" }) else "Flow assistant"
        orb.contentDescription = if (collapsed) "Show assistant controls" else "Minimize assistant"
        size.flags = if ((entry != null || branchEditor?.writing == true) && !collapsed) size.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else size.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        panel.measure(View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        size.height = minOf(area.height(), dp(48) + if (collapsed) 0 else minOf(panel.measuredHeight, dp(216), area.height() / 3))
        val target = (plan?.proposedBounds ?: selected?.bounds ?: savedBounds)?.let { Rect(it).apply { inset(-dp(8), -dp(8)) } }
        var placement = placeAssistant(area, size.width, size.height, target, atTop, atRight)
        if (collapsed && target != null && Rect.intersects(placement, target)) {
            size.width = minOf(dp(48), area.width())
            placement = placeAssistant(area, size.width, size.height, target, atTop, atRight)
        }
        atTop = placement.top == area.top
        atRight = placement.right == area.right
        size.gravity = Gravity.TOP or Gravity.LEFT
        size.x = placement.left
        size.y = placement.top
        if (before.copyFrom(size) != 0) wm.updateViewLayout(dock, size)
        if (resetScroll) scroll.scrollTo(0, 0)
    }

    private suspend fun chooseNativeNode(liveTarget: Boolean = false): FlowNode? {
        editorOpen = true
        try {
            hidePanel()
            val result = onChooseNode(liveTarget)
            // Wait for the app underneath the picker to become interactive again.
            awaitTarget()
            if (plan != null) plan.restoreSelection() else if (snapshot != null || saved != null) {
                val fresh = RecorderWindow.scan(pkg, chatTitle = recipient.takeIf { typing || sending }, discoverChat = choosingRecipient)
                snapshot = fresh
                selected = selected?.let { control ->
                    if (needsField) fresh.field(control.selector) else fresh.matchingControls(selectorFor(control)).singleOrNull()
                }
                saved = saved?.let { it.first to fresh.stamp }
                if (selected == null) previewTap = false
            }
            return result
        } finally { editorOpen = false }
    }

    private fun editCondition(title: String, suggested: MissingTargetAction = MissingTargetAction.SWIPE_UP,
                              sourceId: String? = null, save: suspend (AssistedBranch) -> Unit) {
        status = ""
        branchEditor = BranchEditor(title, sourceId, suggested, save)
        render()
    }

    private suspend fun proposeBranch(editor: BranchEditor, request: BranchDescription) {
        request.validated()
        editor.nextStep = null
        val nodes = when (request.action) {
            "SEARCH" -> {
                val (open, submit) = searchBranchSteps(editor.sourceId, pkg, request.argument)
                editor.nextStep = submit
                listOf(open)
            }
            "OPEN_APP" -> {
                val apps = com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps(service)
                val exact = apps.filter { it.appName.equals(request.argument, true) || it.packageName == request.argument }
                val matches = exact.ifEmpty { apps.filter { it.appName.contains(request.argument, true) } }
                require(matches.isNotEmpty()) { "I couldn’t find that installed app. Enter its displayed name or choose a node." }
                matches.map { LaunchAppNode(label = "Open " + it.appName, appPackageName = it.packageName, awaitRecordedWindow = true) }
            }
            "SWIPE" -> listOf(GestureNode(label = "Swipe " + request.argument, gestureType = GestureType.SWIPE,
                recordedSwipe = RecordedSwipe(pkg, request.argument)))
            "WAIT" -> {
                val time = request.argument.toLong() * 1000L
                listOf(DelayNode(label = "Wait " + request.argument + " s", delayMs = time, timeoutMs = time + 5000L))
            }
            else -> listOf(chooseNativeNode() ?: return)
        }
        editor.request = request
        editor.options = nodes
        editor.proposed = nodes.singleOrNull()
        editor.writing = false
        status = ""
    }

    private fun drawBranch(editor: BranchEditor) {
        if (status.isNotEmpty()) label(status)
        val request = editor.request
        val proposed = editor.proposed
        when {
            proposed != null && request != null -> {
                label(request.describe(proposed))
                button("Yes, save condition") { work {
                    editor.save(AssistedBranch(proposed, request.whenResult, request.value, request.recheck, request.attempts, editor.nextStep))
                    branchEditor = null
                } }
                button("Change condition") { editor.request = null; editor.proposed = null; editor.options = emptyList(); render() }
            }
            editor.options.isNotEmpty() -> {
                label("Which destination did you mean?")
                editor.options.forEach { node ->
                    button(node.label + if (node is LaunchAppNode) " (" + node.appPackageName + ")" else "") {
                        editor.proposed = node; render()
                    }
                }
            }
            editor.writing -> {
                label("What should happen, and when?")
                val input = EditText(service).apply {
                    hint = "If the image is missing, open Notes"
                    setText(editor.description)
                    setTextColor(Color.WHITE)
                    setHintTextColor(Color.LTGRAY)
                }
                panel.addView(input)
                input.post { input.requestFocus() }
                button("Review condition") {
                    val value = input.text.toString().trim()
                    if (value.isBlank()) input.error = "Describe a condition." else {
                        editor.description = value
                        service.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
                        work { proposeBranch(editor, requireNotNull(assistant).interpretBranch(value)) }
                    }
                }
            }
            else -> {
                label("What should happen if “${editor.title}” is missing?")
                for (action in MissingTargetAction.entries.sortedBy { it != editor.suggested }) {
                    val wait = action == MissingTargetAction.WAIT
                    button(if (wait) "Wait and check again" else "Swipe up and check again") { work {
                        proposeBranch(editor, BranchDescription(BranchWhen.MISSING, if (wait) "WAIT" else "SWIPE", if (wait) "1" else "up", recheck = true))
                    } }
                }
                button("Choose a destination node") { work { proposeBranch(editor, BranchDescription(BranchWhen.MISSING, "CHOOSE_NODE")) } }
                button("Describe another condition") { editor.writing = true; render() }
            }
        }
        button("Cancel") { branchEditor = null; status = ""; render() }
    }

    private fun location(control: RecorderControl, stamp: WindowStamp): String {
        val b = control.bounds
        return when ((3 * (b.centerY() - stamp.bounds.top) / stamp.bounds.height()).coerceIn(0,2)) {
            0 -> "top"; 1 -> "middle"; else -> "bottom"
        }
    }

    private fun detail(control: RecorderControl, stamp: WindowStamp): String {
        val name = if (choosingRecipient) control.rowName ?: control.selector.title else control.selector.title
        return listOfNotNull(name, control.selector.role.substringAfterLast('.'), location(control, stamp),
            control.selector.parentId?.substringAfterLast('/')).joinToString(" · ")
    }

    private fun selectorPreview(control: RecorderControl, scan: RecorderSnapshot) {
        status = ""
        renderVersion++
        panel.removeAllViews()
        val s = selectorFor(control)
        if (choosingRecipient) previewedRecipient = s.takeIf { it.chatRowName != null }
        label(when {
            searchField -> "Enter “${search?.query}” in this search field and submit the search." +
                (if (lastSavedStep == null || lastSavedStep is LaunchAppNode) " If the field is closed after launch, replay will open Search first." else "")
            searchResult -> if (search?.play == true) "Play “${s.title}”" else "Open “${s.title}”"
            s.chatRowName != null -> "Open the chat with ${s.chatRowName}."
            typing -> "Enter “$messageText” in the message field for $recipient."
            sending -> "Save Send for “${message?.text}” in the chat with $recipient. The flow sends it when you press Run."
            else -> "Tap one UI element in $pkg"
        })
        label(s.title)
        if (assistant != null && !choosingRecipient && !intermediate && s.identifiable && (browse || userIdentified)) {
            panel.addView(CheckBox(service).apply {
                text = "Remember this control for $hint on this device"
                setTextColor(Color.WHITE)
                isChecked = rememberControl
                setOnCheckedChangeListener { _, checked -> rememberControl = checked }
            })
        }
        suspend fun save() = saveSelector(control, scan)
        if (assistant != null && nextHint != null) {
            button(if (searchField) "Save, search and find results" else if (typing) "Save, enter the text and continue" else "Save, tap and continue") {
                work { save(); continueGuidance(requireNotNull(saved)) }
            }
        }
        button(if (searchField) "Save search" else if (typing) "Save text entry" else "Yes, save this tap") {
            work {
                save()
            }
        }
        if (previewedRecipient != null) button("I’ve opened the chat") { inspectOpenChat() }
        if (assistant != null && !needsField && !sending) button("Add condition") {
            editCondition(s.title) { rule -> saveSelector(control, scan, rule) }
        }
        if (assistant != null) button("That’s not it · look again") {
            dismissedControls = dismissedControls + control.selector
            if (search != null && stepIndex == 0) intermediate = false
            findWithModel()
        }
        button("Cancel") { reset("") }
        sizePanel()
    }

    private suspend fun saveSelector(control: RecorderControl, scan: RecorderSnapshot, condition: AssistedBranch? = null) {
        val s = selectorFor(control)
        val expected = if (condition == null) scan.stamp else snapshot?.stamp ?: scan.stamp
        val fresh = RecorderWindow.scan(pkg, expected, recipient.takeIf { typing || sending }, discoverChat = typing)
        check(if (needsField) fresh.field(s) != null else fresh.matchingControls(s).size == 1) {
            "The selected control changed. Scan again."
        }
        val guarded = when {
            typing -> {
                val title = fresh.headers.singleOrNull { it.label.equals(recipient, true) }
                    ?.let { header -> fresh.titles.singleOrNull { it.role == header.role && it.resourceId == header.resourceId } }
                    ?: fresh.titles.singleOrNull()
                checkNotNull(title) { "I need one visible title for this chat. Use Change expected chat title to enter its displayed name." }
                RecordedMessage(title, s, messageText)
            }
            sending -> {
                val field = requireNotNull(recordedField)
                check(RecordedEditor.draft(fresh, field) == MessageDraft.APPROVED) {
                    "Enter the approved text in the selected chat before saving Send."
                }
                field.copy(send = true)
            }
            else -> null
        }
        val learn = rememberControl
        val target = hint
        val node = if (searchField) InputNode(label = "Enter and submit search", recordedField = s,
            inputSource = InputSource.Static(requireNotNull(search).query), submitAfterInput = true)
        else ScreenMLNode(label = when {
            searchResult -> if (search?.play == true) "Play selected result" else "Open selected result"
            s.chatRowName != null -> "Open chat"
            typing -> "Enter message"
            sending -> "Send message"
            else -> "Tap " + s.title
        },
            mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = s, recordedMessage = guarded,
            recordedSearchResult = searchResult)
        commit(node, fresh.stamp, condition)
        if (learn) RecorderCorrections.remember(service, target, s)
        if (guarded != null && !guarded.send) recordedField = guarded
    }

    private fun appendReviewed(node: FlowNode, recovery: AssistedBranch? = null) {
        val stored = onAdd(node, recovery)
        lastSavedStep = stored
        if (stored.conditionTarget != null) {
            recoveryAdded = recovery != null
            lastElement = stored
            suggestedRecovery = observedRecovery ?: MissingTargetAction.WAIT
            observedRecovery = null
        } else when (stored) {
            is GestureNode -> observedRecovery = if (stored.recordedSwipe?.direction == "up") MissingTargetAction.SWIPE_UP else null
            is DelayNode -> observedRecovery = MissingTargetAction.WAIT
            is LaunchAppNode -> observedRecovery = null
            else -> Unit
        }
    }

    private fun commit(node: FlowNode, stamp: WindowStamp, recovery: AssistedBranch? = null, continueNow: Boolean = false) {
        val bounds = (plan?.proposedBounds ?: selected?.bounds)?.let(::Rect)
        appendReviewed(node, recovery)
        if (plan != null) {
            clearSelection()
            status = ""
            savedBounds = bounds
            plan.imageSaved(node, stamp)
            return
        }
        previewedRecipient = null
        clearSelection()
        savedBounds = bounds
        saved = node to stamp
        status = "Step added."
        if (assistant != null) {
            if (choosingRecipient && !intermediate) {
                recipient = requireNotNull((node as ScreenMLNode).recordedSelector).title
            }
            dismissedControls = emptySet()
            browse = false
            pending = continueNow || nextHint != null
            pendingNode = node
            if (pending) status = "Step saved. Complete it to continue with the assistant."
            else {
                stepIndex++
                status = "All requested steps are saved. Review the flow when you’re ready."
            }
        }
    }

    private suspend fun testStep(node: FlowNode, stamp: WindowStamp, after: Long): NodeResult {
        return if (node is VisualTriggerNode && node.visionPresetJson.isNotEmpty()) {
            RecorderWindow.verify(pkg, stamp)
            VisualTriggerNodeExecutor(capture).execute(node, FlowContext()).also {
                if (it == NodeResult.Success && focusImageId == node.id) {
                    focusImageId = null
                    fieldWasFocused = true
                    plan?.fieldImageTapped()
                }
            }
        } else if (node is InputNode) {
            RecorderWindow.verify(pkg, stamp)
            com.autonion.automationcompanion.features.flow_automation.engine.executors.InputExecutor().execute(node, FlowContext())
        } else RecordedTapRunner.run(node, capture, stamp, after)
    }

    private fun imageButton(control: RecorderControl?, stamp: WindowStamp?) {
        button("Open Visual Trigger") { work { requestImage(control, stamp) } }
    }

    private suspend fun requestImage(control: RecorderControl?, expected: WindowStamp?) {
        val approved = control?.let { it.selector to Rect(it.bounds) }
        val provider = capture
        clearSelection()
        if (provider == null) {
            cropAfterGrant = approved
            requestingGrant = true
            dock.visibility = View.GONE
            try {
                service.startActivity(Intent(service, FlowMediaProjectionActivity::class.java)
                    .setAction(FlowMediaProjectionActivity.ACTION_RECORD_CROP).putExtra("recorder", id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
            } catch (_: Exception) { projectionEnded() }
            return
        }
        openImageEditor(provider, approved, expected)
    }

    private suspend fun openImageEditor(provider: ScreenCaptureProvider, approvedControl: Pair<RecordedSelector, Rect>?,
                                        expected: WindowStamp?) {
        val after = hidePanel()
        // The picker and the orb may still have accessibility windows after their
        // views disappear, even when sharing was previously granted.
        RecorderWindow.awaitForeground(pkg, forImage = true)
        val scan = RecorderWindow.scan(pkg, expected)
        val proposedBounds = approvedControl?.let { (selector, bounds) ->
            val matches = (scan.controls + scan.fields).distinctBy { it.selector to it.bounds }.filter { it.selector == selector }
            // The app can redraw behind the permission dialog. An outdated suggestion
            // should leave the native editor ready for manual selection.
            (matches.singleOrNull() ?: matches.singleOrNull { it.bounds == bounds })?.bounds
        }
        val appArea = RecorderWindow.imageBounds(pkg, scan.stamp)
        val screen = RecordedTapRunner.displayFrame(provider, pkg, scan.stamp, appArea, after)
        editorOpen = true
        try {
            val path = RecorderNodeEditor.open(service, screen, null, hint.ifBlank { "Image target" },
                proposedBounds?.let(::Rect)?.takeIf { it.intersect(appArea) })
            awaitTarget()
            if (path == null) {
                if (plan != null) {
                    plan.restoreSelection()
                    status = "Image selection cancelled."
                    return
                }
                val live = RecorderWindow.scan(pkg)
                snapshot = live
                selected = approvedControl?.first?.let {
                    if (needsField) live.field(it) else live.matchingControls(it).singleOrNull()
                }
                previewTap = selected != null
                status = "Image selection cancelled."
                return
            }
            val result = File(path)
            val json = try { result.readText() } finally { result.delete() }
            val current = RecorderWindow.scan(pkg)
            val focusField = needsField || plan?.selectingField == true
            if (needsField || choosingRecipient) intermediate = true
            val image = VisualTriggerNode(label = if (focusField) "Focus input field" else hint.ifBlank { "Tap image" },
                visionPresetJson = json, assistedPackage = pkg)
            commit(image, current.stamp)
            savedBounds = kotlinx.serialization.json.Json.decodeFromString<com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset>(json)
                .regions.firstOrNull()?.toRect()
            if (focusField) focusImageId = image.id
        } finally {
            editorOpen = false
            if (job == null && active === this@RecorderOverlay) render()
        }
    }

    private suspend fun hidePanel(): Long {
        removeHighlight()
        val time = SystemClock.uptimeMillis()
        if (dock.parent != null) wm.removeViewImmediate(dock)
        delay(120)
        return time
    }

    fun projectionReady(provider: ScreenCaptureProvider) {
        if (active !== this || !requestingGrant) return
        requestingGrant = false
        capture = provider
        val approved = cropAfterGrant
        cropAfterGrant = null
        work { openImageEditor(provider, approved, null) }
    }
    fun projectionEnded() {
        if (active !== this) return
        cropAfterGrant = null
        requestingGrant = false
        capture = null
        reset("Screen sharing stopped. UI element recording is available.")
    }

    private fun removeHighlight() { highlight?.let { wm.removeViewImmediate(it) }; highlight = null }
    private fun highlight(bounds: Rect) {
        val border = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(3), Color.CYAN)
        }
        val marker = View(service).apply { background = border; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val layout = params(bounds.width(), bounds.height()).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds.left; y = bounds.top
        }
        wm.addView(marker, layout)
        highlight = marker
    }
}

/** Keep the current corner whenever it fits. Use the least covered corner for a large target. */
internal fun placeAssistant(area: Rect, width: Int, height: Int, target: Rect?, top: Boolean, right: Boolean): Rect {
    val corners = listOf(top to right, !top to right, top to !right, !top to !right)
    return corners.map { (above, end) ->
        val x = if (end) area.right - width else area.left
        val y = if (above) area.top else area.bottom - height
        Rect(x, y, x + width, y + height)
    }.minBy { candidate ->
        if (target == null) 0L else
            (minOf(candidate.right, target.right) - maxOf(candidate.left, target.left)).coerceAtLeast(0).toLong() *
                (minOf(candidate.bottom, target.bottom) - maxOf(candidate.top, target.top)).coerceAtLeast(0)
    }
}

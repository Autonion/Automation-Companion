package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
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
import java.io.File
import java.util.UUID

/** Owned by one editor. Every capture, write and dispatch starts in a button listener. */
internal class RecorderOverlay(
    private val service: AccessibilityService,
    private var pkg: String,
    private val manualHint: String,
    private val flowId: String,
    private val model: RecorderModel?,
    targets: List<String>,
    private val message: MessageRecording?,
    private val search: SearchRecording?,
    steps: List<GuideStep>,
    destinations: Map<String, String>,
    private val onAdd: (FlowNode) -> FlowNode,
    private val onConditionChange: (FlowNode, MissingTargetCondition) -> FlowNode,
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
    private var saved: Pair<FlowNode, WindowStamp>? = null
    private var frame: Bitmap? = null
    private var area = Rect()
    private var crop = Rect()
    private var status = ""
    private val assistant = model?.let { RecorderAssistant { system, input -> it.reply(service, system, input) } }
    private val plan = if (steps.isEmpty()) null else GuidedPlanReview(service, steps, destinations,
        { pkg }, { pkg = it }, requireNotNull(assistant), ::appendReviewed, { hidePanel() },
        { node, stamp -> RecordedTapRunner.run(node, capture, stamp, hidePanel()) })
    private val targets = (search?.targets ?: if (message == null) targets else listOf("recipient", "message input", "Send")).toMutableList()
    private var stepIndex = 0
    private var recipient = ""
    private var matchingChoices: List<RecorderControl>? = null
    private var openChat: RecordedChatTitle? = null
    private var previewedRecipient: RecordedSelector? = null
    private var recordedField: RecordedMessage? = null
    private var pending = false
    private var pendingNode: FlowNode? = null
    private var intermediate = false
    private var suggestedHome = false
    private var lastElement: FlowNode? = null
    private var observedRecovery: MissingTargetAction? = null
    private var suggestedRecovery = MissingTargetAction.WAIT
    private var resultAppearedAfterRetry = false
    private var rememberControl = false
    private var userIdentified = false
    private enum class Entry { CHAT_NAME, TARGET, ADD_TARGET }
    private var entry: Entry? = null
    private val choosingRecipient get() = message != null && stepIndex == 0
    private val typing get() = message != null && stepIndex == 1 && !intermediate
    private val sending get() = message != null && stepIndex == 2 && !intermediate
    private val searchField get() = search != null && stepIndex == 1 && !intermediate
    private val searchResult get() = search?.play == true && stepIndex == 2 && !intermediate
    private val needsField get() = typing || searchField
    private val hint get() = if (assistant == null) manualHint else if (choosingRecipient && recipient.isNotBlank()) recipient
        else targets.getOrNull(stepIndex).orEmpty()
    private val nextHint get() = if (intermediate) hint else targets.getOrNull(stepIndex + 1)
    private val candidates: List<RecorderControl> get() = snapshot?.let { if (needsField) it.fields else it.controls }.orEmpty()
    private var searching = false
    private var browse = false
    private var dismissedControls = emptySet<Pair<RecordedSelector, Rect>>()
    private var cropAfterGrant: Pair<RecordedSelector, Rect>? = null
    private var rejected = emptySet<RecorderControl>()
    private var atTop = true
    private var page = 0
    private var highlight: View? = null
    private var renderVersion = 0
    private val panel = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setBackgroundColor(Color.rgb(32, 39, 47))
    }
    private val scroll = object : ScrollView(service) {
        override fun onConfigurationChanged(newConfig: Configuration) {
            super.onConfigurationChanged(newConfig)
            post {
                if (active === this@RecorderOverlay) {
                    requestingGrant = false
                    cropAfterGrant = null
                    if (capture != null) {
                        capture = null
                        service.stopService(Intent(service, RecorderProjectionService::class.java))
                    }
                    reset("Display changed. Find the target again.")
                }
            }
        }
    }.apply { addView(panel) }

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
        AccessibilityRouter.register(this)
        render()
    }

    fun onAppOpened() {
        if (assistant == null) return
        if (plan != null) { work { awaitTarget(); plan.inspect() }; return }
        if (targets.isEmpty()) {
            status = "The app is set as Start. Your flow is ready to review."
            render()
        } else if (choosingRecipient) {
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
            val result = RecordedTapRunner.run(approved.first, capture, approved.second, after)
            if (result is NodeResult.Failure) error(result.reason)
        } else if (typing) {
            val recorded = requireNotNull(recordedField)
            val scan = RecorderWindow.scan(pkg, chatTitle = recorded.title.label)
            check(RecordedEditor.draft(scan, recorded) == MessageDraft.APPROVED) {
                "I’m still waiting for the approved text in the selected chat."
            }
        }
        pending = false
        pendingNode = null
        if (!intermediate) stepIndex++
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
            if (searchResult) {
                fun results() = candidates.filter { !it.isTextField && requireNotNull(search).matchesResult(it.selector) &&
                    (it.selector to it.bounds) !in dismissedControls }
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
                    else -> "Which result should the flow play for “${search?.query}”?"
                }
                return
            }
            val available = candidates.filter { (needsField || !it.isTextField) &&
                (it.selector to it.bounds) !in dismissedControls }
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
                status = "I couldn’t find $hint among the visible controls. Can you show me where it is?"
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
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName != service.packageName &&
            (snapshot != null || saved != null)) reset(if (pending)
                "The screen changed. If you completed this step, continue so I can check the new screen."
                else "Window changed. Check the current screen.", keepRecipientPreview = true)
    }

    private fun clearSelection() {
        matchingChoices = null
        openChat = null
        rememberControl = false
        userIdentified = false
        removeHighlight()
        snapshot = null
        selected = null
        saved = null
        previewTap = false
        rejected = emptySet()
        page = 0
        panel.removeAllViews()
        frame?.recycle()
        frame = null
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
            catch (e: Exception) { clearSelection(); status = e.message ?: "Try a fresh scan." }
            finally {
                if (active === this@RecorderOverlay && currentCoroutineContext().isActive) {
                    job = null
                    dock.visibility = View.VISIBLE
                    render()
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

    private fun chooseOnScreen(asIntermediate: Boolean = false) {
        work {
            previewedRecipient = null
            clearSelection()
            intermediate = asIntermediate
            browse = true
            status = if (asIntermediate) "Choose a tap that will reveal $hint." else "Show me the $hint control."
            awaitTarget()
            snapshot = RecorderWindow.scan(pkg, chatTitle = recipient.takeIf { typing || sending })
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
        commit(ScreenMLNode(label = "Open chat", mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = target), fresh.stamp)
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
            hint = if (mode == Entry.CHAT_NAME && choosingRecipient) "Full or partial chat name" else if (mode == Entry.CHAT_NAME) "Displayed chat title" else "Visible control to find"
            setText(when (mode) { Entry.CHAT_NAME -> recipient; Entry.TARGET -> this@RecorderOverlay.hint; Entry.ADD_TARGET -> "" })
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
        button(if (mode == Entry.CHAT_NAME) "Use this name" else "Use this target") {
            val name = input.text.toString().trim()
            if (name.length in 1..120) {
                closeInput()
                when (mode) {
                    Entry.CHAT_NAME -> { previewedRecipient = null; recipient = name }
                    Entry.TARGET -> targets[stepIndex] = name
                    Entry.ADD_TARGET -> {
                        targets.add(name)
                        if (pendingNode != null) {
                            stepIndex--
                            pending = true
                        }
                    }
                }
                dismissedControls = emptySet()
                if (pending) { status = "Complete the saved step to look for $name."; render() }
                else findWithModel(waitForLaunch = true)
            } else input.error = "Enter 1–120 characters."
        }
        button("Cancel") { closeInput(); render() }
    }

    private fun attachPanel() {
        if (dock.parent == null) wm.addView(dock, params(minOf(dp(318), service.resources.displayMetrics.widthPixels), -2))
    }

    private fun render() {
        attachPanel()
        renderVersion++
        panel.removeAllViews()
        removeHighlight()
        val complete = assistant != null && entry == null && !pending && (plan?.complete ?: (stepIndex >= targets.size))
        val finalElement = lastElement.takeIf { complete }
        if (finalElement != null) {
            val name = requireNotNull(finalElement.conditionTarget)
            val existing = finalElement.missingTargetCondition
            label(if (existing == null) "Add a condition for “$name”?" else "Condition for “$name”")
            label(existing?.description ?: when (suggestedRecovery) {
                MissingTargetAction.SWIPE_UP -> "You used a swipe to reach this element. Swipe up and check again if it’s missing on replay?"
                MissingTargetAction.WAIT -> if (resultAppearedAfterRetry)
                    "This result appeared after a recheck. Wait a second and check again if it’s missing on replay?"
                    else "If the element takes time to appear, wait a second and check again on replay?"
            })
            button(if (existing == null) "Add condition" else "Edit condition") {
                editCondition(name, { render() }, "Save replay condition", existing ?: MissingTargetCondition(suggestedRecovery)) { rule ->
                    lastElement = onConditionChange(finalElement, rule)
                    saved = saved?.let { (savedNode, stamp) -> savedNode.withMissingTargetCondition(rule) to stamp }
                    status = "Condition saved."
                }
            }
            button("Finish · review graph") { finish() }
        }
        if (assistant != null && stepIndex < targets.size) label("Current step · $hint")
        if (status.isNotEmpty()) label(status)
        val image = frame
        val scan = snapshot
        val chosen = selected
        if (plan != null && image == null) {
            plan.draw({ label(it) }, { title, action -> button(title) { status = ""; work(action) } },
                { button("Choose image crop") { requestImage(null, null) } },
                { title, save -> button("Add condition") { editCondition(title, { render() }, "Save and tap", save = save) } })
            if (finalElement == null) button("Finish · review graph") { finish() }
            button(if (atTop) "Move controls to bottom" else "Move controls to top") { atTop = !atTop; render() }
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
            image != null && scan != null -> cropPreview(image, scan)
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
                        stepIndex++
                        dismissedControls = emptySet()
                        searchScreen()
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
                    val unique = if (needsField) scan.field(target) != null && target.identifiable
                        else target.identifiable && scan.matchingControls(target).size == 1
                    if (unique && choosingRecipient && !intermediate && chosen.rowName != null)
                        button("Yes, open this chat") { work { confirmRecipient(chosen, scan) } }
                    if (unique && assistant != null && !needsField && !sending) {
                        button("Save step") { work { saveSelector(chosen, scan) } }
                        button("Add condition") { editCondition(target.title, { render() }) { rule -> saveSelector(chosen, scan, rule) } }
                    }
                    if (unique) button(if (needsField) "Preview text entry" else "UI element · preview") { selectorPreview(chosen, scan) }
                    else label("Choose a control with a unique label or ID.")
                    if (!needsField && (message == null || intermediate)) button("Image crop") { requestImage(chosen.bounds, scan.stamp) }
                }
                if (assistant != null && !browse) button("That’s not it · look again") {
                    dismissedControls = dismissedControls + (chosen.selector to Rect(chosen.bounds))
                    if (search != null && stepIndex == 0) intermediate = false
                    findWithModel()
                } else button("Reject and choose another") {
                    rejected = rejected + chosen
                    previewTap = false
                    selected = null
                    render()
                }
            }
            scan != null && (assistant == null || browse || matchingChoices != null) -> {
                val ordered = (matchingChoices ?: candidates).filterNot { it in rejected }.sortedByDescending { RecorderHints.score(hint, it.selector) }
                label(if (ordered.isEmpty()) "No more controls. Select an image manually or scan again." else "Choose a control")
                ordered.drop(page * 4).take(4).forEach { candidate ->
                    button(detail(candidate, scan.stamp)) {
                        if (choosingRecipient && candidate.rowName != null && (!intermediate || RecorderHints.nameMatches(recipient, candidate.rowName))) {
                            proposeRecipient(candidate)
                        } else {
                            selected = candidate
                            previewTap = searchResult
                            userIdentified = searchResult
                            status = if (searchResult) "Save “${candidate.selector.title}” or add a condition for replay." else ""
                        }
                        render()
                    }
                }
                if (page > 0) button("Previous controls") { page--; render() }
                if ((page + 1) * 4 < ordered.size) button("More controls") { page++; render() }
                if (!needsField && (message == null || intermediate)) button("Select image manually") { requestImage(null, scan.stamp) }
            }
            else -> {
                saved?.takeUnless { message != null && stepIndex >= targets.size }?.let { approved ->
                    val (node, stamp) = approved
                    button("Test this tap") {
                        saved = null
                        work {
                            render()
                            val after = hidePanel()
                            val result = RecordedTapRunner.run(node, capture, stamp, after)
                            if (result == NodeResult.Success) pendingNode = null
                            status = if (result is NodeResult.Failure) result.reason else "Tap completed."
                        }
                    }
                }
                if (assistant == null || (message == null && !needsField && hint.isNotBlank())) button("Select image manually") { requestImage(null, null) }
            }
        }
        if (entry == null && !pending && !searching && image == null && assistant != null && hint.isNotBlank()) {
            if ((choosingRecipient || typing) && !intermediate) button(if (choosingRecipient) "Enter chat name" else "Change expected chat title") {
                clearSelection(); entry = Entry.CHAT_NAME; render()
            }
            if (message == null && search == null && chosen == null && scan != null) button("Describe this control differently") {
                clearSelection(); entry = Entry.TARGET; render()
            }
            if (!choosingRecipient || recipient.isNotEmpty()) button("Find $hint on this screen") {
                dismissedControls = emptySet()
                intermediate = false
                findWithModel()
            }
            if (!browse) button(if (choosingRecipient) "Choose a visible chat" else "Show me where it is") { chooseOnScreen() }
            if (choosingRecipient && openChat == null) button("I’ve opened the chat") { inspectOpenChat() }
            if (chosen == null && !intermediate) button("Record a tap to reach $hint") { chooseOnScreen(asIntermediate = true) }
            if (intermediate && !pending) button("Return to $hint") {
                intermediate = false
                reset("Ready to find $hint.")
            }
        }
        if (entry == null && assistant != null && message == null && search == null && stepIndex == targets.size)
            button("Find another control") { entry = Entry.ADD_TARGET; render() }
        if (image == null && assistant == null) button("Find ${hint.ifBlank { "controls" }} on this screen") {
            work {
                clearSelection()
                status = ""
                snapshot = RecorderWindow.scan(pkg)
            }
        }
        if (scan != null && !searching) button("Cancel selection") { reset("") }
        if (finalElement == null) button("Finish · review graph", allowWhileBusy = searching) { finish() }
        button(if (atTop) "Move controls to bottom" else "Move controls to top") {
            atTop = !atTop
            render()
        }
        sizePanel()
    }

    private fun sizePanel() {
        val size = dock.layoutParams as WindowManager.LayoutParams
        val metrics = service.resources.displayMetrics
        size.width = minOf(dp(if (collapsed) 220 else 318), metrics.widthPixels)
        scroll.visibility = if (collapsed) View.GONE else View.VISIBLE
        cue.text = if (collapsed) ((0 until panel.childCount).map { panel.getChildAt(it) }
            .filterIsInstance<TextView>().firstOrNull { it !is Button && !it.text.startsWith("Current step") }?.text
            ?: hint.ifBlank { "Review step" }) else "Flow assistant"
        orb.contentDescription = if (collapsed) "Show assistant controls" else "Minimize assistant"
        size.flags = if (entry != null && !collapsed) size.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else size.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        size.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.END
        panel.measure(View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        size.height = dp(48) + if (collapsed) 0 else minOf(panel.measuredHeight, dp(216), metrics.heightPixels / 3)
        wm.updateViewLayout(dock, size)
        scroll.scrollTo(0, 0)
    }

    private fun editCondition(title: String, cancel: () -> Unit, saveLabel: String = "Save step with condition",
                              initial: MissingTargetCondition? = null,
                              save: suspend (MissingTargetCondition) -> Unit) {
        renderVersion++
        panel.removeAllViews()
        label("If “$title” is missing during replay")
        val form = MissingTargetConditionForm(service, initial, Color.WHITE)
        panel.addView(form)
        label("Stop the flow if the final check still can’t find it.")
        button(saveLabel) { work { save(form.condition) } }
        button("Cancel") { cancel() }
        sizePanel()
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
            searchField -> "Enter “${search?.query}” in this search field and submit the search."
            searchResult -> "Play this result: ${s.title}"
            s.chatRowName != null -> "Open the chat with ${s.chatRowName}."
            typing -> "Enter “${message?.text}” in the message field for $recipient."
            sending -> "Save Send for “${message?.text}” in the chat with $recipient. The flow sends it when you press Run."
            else -> "Tap one UI element in $pkg"
        })
        label(listOfNotNull(s.chatRowName, s.role, s.resourceId, s.text, s.description, s.parentId, s.parentRole).joinToString("\n"))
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
        button(if (assistant == null) "Add step" else if (searchField) "Save search" else if (typing) "Save text entry" else "Yes, save this tap") {
            work {
                save()
            }
        }
        if (previewedRecipient != null) button("I’ve opened the chat") { inspectOpenChat() }
        if (assistant != null && !needsField && !sending) button("Add condition") {
            editCondition(s.title, { selectorPreview(control, scan) }) { rule -> saveSelector(control, scan, rule) }
        }
        button("Cancel") { reset("") }
        sizePanel()
    }

    private suspend fun saveSelector(control: RecorderControl, scan: RecorderSnapshot, condition: MissingTargetCondition? = null) {
        val s = selectorFor(control)
        val fresh = RecorderWindow.scan(pkg, scan.stamp, recipient.takeIf { typing || sending }, discoverChat = typing)
        check(if (needsField) fresh.field(s) != null else fresh.matchingControls(s).size == 1) {
            "The selected control changed. Scan again."
        }
        val guarded = when {
            typing -> {
                val title = fresh.headers.singleOrNull { it.label.equals(recipient, true) }
                    ?.let { header -> fresh.titles.singleOrNull { it.role == header.role && it.resourceId == header.resourceId } }
                    ?: fresh.titles.singleOrNull()
                checkNotNull(title) { "I need one visible title for this chat. Use Change expected chat title to enter its displayed name." }
                RecordedMessage(title, s, requireNotNull(message).text)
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
        val node = ScreenMLNode(label = when {
            searchField -> "Enter and submit search"
            searchResult -> "Play selected result"
            s.chatRowName != null -> "Open chat"
            typing -> "Enter message"
            sending -> "Send message"
            else -> "Tap UI element"
        },
            mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = s, recordedMessage = guarded,
            recordedSearchQuery = search?.query?.takeIf { searchField }, recordedSearchResult = searchResult,
            ifMissing = condition)
        commit(node, scan.stamp)
        if (learn) RecorderCorrections.remember(service, target, s)
        if (guarded != null && !guarded.send) recordedField = guarded
    }

    private fun appendReviewed(node: FlowNode) {
        val stored = onAdd(node)
        if (stored.conditionTarget != null) {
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

    private fun commit(node: FlowNode, stamp: WindowStamp) {
        appendReviewed(node)
        if (plan != null) {
            clearSelection()
            status = ""
            plan.imageSaved(node, stamp)
            return
        }
        previewedRecipient = null
        clearSelection()
        saved = node to stamp
        status = "Step added."
        if (assistant != null) {
            if (choosingRecipient && !intermediate) {
                recipient = requireNotNull((node as ScreenMLNode).recordedSelector).title
            }
            dismissedControls = emptySet()
            browse = false
            pending = nextHint != null
            pendingNode = node
            if (pending) status = "Step saved. Complete it to continue with the assistant."
            else {
                stepIndex++
                status = "All requested steps are saved. Review the flow when you’re ready."
            }
        }
    }

    private fun requestImage(proposed: Rect?, expected: WindowStamp?, fromGrant: Boolean = false,
                             approvedControl: Pair<RecordedSelector, Rect>? = null) {
        val provider = capture
        if (provider == null) {
            cropAfterGrant = selected?.takeIf { proposed != null }?.let { it.selector to Rect(it.bounds) }
            clearSelection()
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
        work {
            clearSelection()
            if (fromGrant) awaitTarget()
            val after = hidePanel()
            val scan = RecorderWindow.scan(pkg, expected)
            val proposedBounds = if (approvedControl == null) proposed else {
                val matches = scan.controls.filter { it.selector == approvedControl.first }
                (matches.singleOrNull() ?: matches.singleOrNull { it.bounds == approvedControl.second })?.bounds
                    ?: error("The suggested control changed during screen sharing. Find it again.")
            }
            val appArea = RecorderWindow.imageBounds(pkg, scan.stamp)
            val bitmap = RecordedTapRunner.appFrame(provider, pkg, scan.stamp, appArea, after)
            area = appArea
            snapshot = scan
            frame = bitmap
            crop = proposedBounds?.let(::Rect)?.takeIf { it.intersect(appArea) }?.apply { offset(-appArea.left, -appArea.top) }
                ?: Rect(bitmap.width/4, bitmap.height/4, maxOf(1,bitmap.width*3/4), maxOf(1,bitmap.height*3/4))
            status = ""
        }
    }

    private suspend fun hidePanel(): Long {
        removeHighlight()
        val time = SystemClock.uptimeMillis()
        if (dock.isAttachedToWindow) wm.removeViewImmediate(dock)
        delay(120)
        return time
    }

    fun projectionReady(provider: ScreenCaptureProvider) {
        if (active !== this || !requestingGrant) return
        requestingGrant = false
        capture = provider
        val approved = cropAfterGrant
        cropAfterGrant = null
        reset("Screen sharing ready. Select a fresh target.")
        if (assistant != null) requestImage(null, null, fromGrant = true, approvedControl = approved)
    }
    fun projectionEnded() {
        if (active !== this) return
        cropAfterGrant = null
        requestingGrant = false
        capture = null
        reset("Screen sharing stopped. UI element recording is available.")
    }

    private fun cropPreview(image: Bitmap, scan: RecorderSnapshot) {
        label("Drag across the image to adjust the crop.")
        val view = CropSelectionView(service, image, crop)
        panel.addView(view, -1, dp(200))
        val summary = label("")
        fun update() {
            summary.text = "Tap the center of one exact ${crop.width()} × ${crop.height()} pixel match in $pkg. " +
                "Search area ${area.toShortString()}."
        }
        update()
        view.onChanged = ::update
        listOf("Left", "Top", "Right", "Bottom").forEachIndexed { edge, name ->
            val horizontal = edge % 2 == 0
            val limit = if (horizontal) image.width else image.height
            panel.addView(SeekBar(service).apply {
                contentDescription = "$name crop edge"
                max = limit
                progress = listOf(crop.left, crop.top, crop.right, crop.bottom)[edge]
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        when (edge) {
                            0 -> crop.left = p.coerceAtMost(crop.right - 1)
                            1 -> crop.top = p.coerceAtMost(crop.bottom - 1)
                            2 -> crop.right = p.coerceAtLeast(crop.left + 1)
                            3 -> crop.bottom = p.coerceAtLeast(crop.top + 1)
                        }
                        update()
                        view.invalidate()
                    }
                    override fun onStartTrackingTouch(bar: SeekBar) {}
                    override fun onStopTrackingTouch(bar: SeekBar) {}
                })
            })
        }
        suspend fun saveCrop(condition: MissingTargetCondition?) {
            val rect = Rect(crop)
            // The worker now owns the bitmap. A window change may clear the preview
            // while matching or encoding is still reading it off the UI thread.
            frame = null
            panel.removeAllViews()
            try {
                RecorderWindow.scan(pkg, scan.stamp)
                val template = Bitmap.createBitmap(image, rect.left, rect.top, rect.width(), rect.height())
                try {
                    storeCrop(scan.stamp, image, template, condition)
                } finally {
                    if (template !== image) template.recycle()
                }
            } finally { image.recycle() }
        }
        button(if (assistant == null) "Add step" else "Save step") { work { saveCrop(null) } }
        if (assistant != null) button("Add condition") {
            editCondition("this image", { render() }, save = ::saveCrop)
        }
    }

    private suspend fun storeCrop(stamp: WindowStamp, image: Bitmap, template: Bitmap, condition: MissingTargetCondition?) {
        withContext(Dispatchers.Default) { RecordedTapRunner.origin(image, template) }
        RecorderWindow.verify(pkg, stamp)
        val region = Rect(area)
        val dir = File(service.filesDir, "flow_assets/recorded_$flowId")
        val file = File(dir, "${UUID.randomUUID()}.png")
        try {
            withContext(Dispatchers.IO) {
                check(dir.isDirectory || dir.mkdirs()) { "Could not store the crop." }
                file.outputStream().use { check(template.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
            RecorderWindow.verify(pkg, stamp)
            val step = VisualTriggerNode(label = "Tap image crop", templateImagePath = file.absolutePath,
                threshold = 1f, searchRegionX = region.left, searchRegionY = region.top,
                searchRegionWidth = region.width(), searchRegionHeight = region.height(),
                recordedImage = RecordedImage(pkg, stamp.width, stamp.height), ifMissing = condition)
            commit(step, stamp)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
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

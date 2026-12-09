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
    private val pkg: String,
    private val manualHint: String,
    private val flowId: String,
    private val model: RecorderModel?,
    targets: List<String>,
    private val message: MessageRecording?,
    private val search: SearchRecording?,
    private val onAdd: (FlowNode) -> Unit,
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
        if (targets.isEmpty()) {
            status = "The app is set as Start. Your flow is ready to review."
            render()
        } else if (choosingRecipient) {
            status = "Which chat should I open? Enter the name or choose a visible chat."
            render()
        } else findWithModel(waitForLaunch = true)
    }

    private suspend fun awaitTarget() {
        val ready = withTimeoutOrNull(6000) {
            var previous: WindowStamp? = null
            var stableSince = SystemClock.uptimeMillis()
            while (true) {
                val current = runCatching { RecorderWindow.stamp(pkg) }.getOrNull()
                val now = SystemClock.uptimeMillis()
                if (current != previous) stableSince = now
                if (current != null && now - stableSince >= 650) break
                previous = current
                delay(100)
            }
            true
        }
        check(ready == true) { "Open the selected app and try the search again." }
    }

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
                val deadline = SystemClock.elapsedRealtime() + 6000L
                while (matches.isEmpty() && waitForLaunch && SystemClock.elapsedRealtime() < deadline) {
                    delay(400)
                    snapshot = RecorderWindow.scan(pkg)
                    matches = results()
                }
                matchingChoices = matches.takeIf { it.isNotEmpty() }
                status = if (matches.isEmpty()) "I couldn’t find a result matching “${search?.query}” yet. Retry after results load or show me a result."
                    else "Which result should the flow play for “${search?.query}”?"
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
                selected = this.candidates.singleOrNull { it.selector == proposal.selector && it.bounds == proposal.bounds }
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
            scroll.visibility = View.VISIBLE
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
        runCatching { wm.removeViewImmediate(scroll) }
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
                    scroll.visibility = View.VISIBLE
                    render()
                }
            }
        }
        job = task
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
        check(fresh.controls.count { it.matches(target) } == 1) { "This chat changed or has a duplicate name. Choose it again." }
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
        if (scroll.parent == null) wm.addView(scroll, params(minOf(dp(318), service.resources.displayMetrics.widthPixels), -2))
    }

    private fun render() {
        attachPanel()
        renderVersion++
        panel.removeAllViews()
        removeHighlight()
        if (assistant != null && stepIndex < targets.size) label("Current step · $hint")
        if (status.isNotEmpty()) label(status)
        val image = frame
        val scan = snapshot
        val chosen = selected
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
                        if (row != null) onAdd(ScreenMLNode(label = "Open chat", mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = row))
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
                        else target.identifiable && candidates.count { it.matches(target) } == 1
                    if (unique && choosingRecipient && !intermediate && chosen.rowName != null)
                        button("Yes, open this chat") { work { confirmRecipient(chosen, scan) } }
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
                            status = ""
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
        button("Finish · review graph", allowWhileBusy = searching) { finish() }
        button(if (atTop) "Move controls to bottom" else "Move controls to top") {
            atTop = !atTop
            render()
        }
        val size = (scroll.layoutParams as WindowManager.LayoutParams)
        size.flags = if (entry != null) size.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else size.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        size.gravity = (if (atTop) Gravity.TOP else Gravity.BOTTOM) or Gravity.END
        panel.measure(View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        size.height = panel.measuredHeight.coerceAtMost(service.resources.displayMetrics.heightPixels * 2 / 3)
        wm.updateViewLayout(scroll, size)
        scroll.scrollTo(0, 0)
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
        suspend fun save() {
            val fresh = RecorderWindow.scan(pkg, scan.stamp, recipient.takeIf { typing || sending }, discoverChat = typing)
            check(if (needsField) fresh.field(s) != null else fresh.controls.count { it.matches(s) } == 1) {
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
                recordedSearchQuery = search?.query?.takeIf { searchField }, recordedSearchResult = searchResult)
            commit(node, scan.stamp)
            if (learn) RecorderCorrections.remember(service, target, s)
            if (guarded != null && !guarded.send) recordedField = guarded
        }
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
        button("Cancel") { reset("") }
        scroll.scrollTo(0, 0)
    }

    private fun commit(node: FlowNode, stamp: WindowStamp) {
        onAdd(node)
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
            scroll.visibility = View.GONE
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
        if (scroll.isAttachedToWindow) wm.removeViewImmediate(scroll)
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
        button(if (assistant == null) "Add step" else "Yes, save this tap") {
            work {
                val rect = Rect(crop)
                // The worker now owns the bitmap. A window change may clear the preview
                // while matching or encoding is still reading it off the UI thread.
                frame = null
                panel.removeAllViews()
                try {
                    RecorderWindow.scan(pkg, scan.stamp)
                    val template = Bitmap.createBitmap(image, rect.left, rect.top, rect.width(), rect.height())
                    try {
                        storeCrop(scan.stamp, image, template)
                    } finally {
                        if (template !== image) template.recycle()
                    }
                } finally { image.recycle() }
            }
        }
    }

    private suspend fun storeCrop(stamp: WindowStamp, image: Bitmap, template: Bitmap) {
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
                recordedImage = RecordedImage(pkg, stamp.width, stamp.height))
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

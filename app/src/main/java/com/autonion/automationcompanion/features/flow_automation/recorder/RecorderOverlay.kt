package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import com.autonion.automationcompanion.core.ui.watchOverlayFold
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.RecorderLayout
import android.content.Intent
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.actionBackground
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.actionStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.toolStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.copyStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.inputStyle
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.rowParams
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.surface
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.iconTile
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.previewBackground
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.inputBackground
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.endIcon
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.graphics.*
import android.os.SystemClock
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import com.autonion.automationcompanion.AccessibilityFeature
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.ScreenCaptureProvider
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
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
    initialPackage: String?,
    private val manualHint: String,
    model: RecorderModel?,
    targets: List<String>,
    private val message: MessageRecording?,
    private var search: SearchRecording?,
    steps: List<GuideStep>,
    destinations: Map<String, String>,
    private val replacingNode: FlowNode?,
    private val trackCapture: (String) -> Unit,
    private val onSaveReview: () -> Unit,
    private val onRemoveLast: () -> Unit,
    private val onUndoCondition: () -> Unit,
    private val onAdd: (FlowNode, AssistedBranch?) -> FlowNode,
    private val onConditionChange: (FlowNode, AssistedBranch) -> FlowNode,
    private val searchBranchSteps: (String?, String, String) -> Pair<ScreenMLNode, InputNode>,
    private val onChooseNode: suspend (Boolean) -> FlowNode?,
    private val onFinish: () -> Unit,
    private val lesson: ScreenLesson? = null
) : AccessibilityFeature {
    companion object {
        private var active: RecorderOverlay? = null
        fun forGrant(id: String?) = active?.takeIf { it.id == id && it.requestingGrant }
    }

    private val id = UUID.randomUUID().toString()
    private var boundApp = initialPackage
    private var pkg: String
        get() = checkNotNull(boundApp) { "Open an application and point to a target first." }
        set(value) { boundApp = value }
    private val wm = service.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var capture: ScreenCaptureProvider? = null
    private var requestingGrant = false
    private var capturingImage = false
    private var pickingOcr = false
    private var restoreRequested = false
    private var launchCommit: (() -> Unit)? = null
    private var launchVerified = false
    private var retryImage = false
    // Hold the approved editor result until the target app returns. Never capture the host.
    private var approvedImageJson: String? = null
    private var snapshot: RecorderSnapshot? = null
    private var selected: RecorderControl? = null
    private var previewTap = false
    private var focusImageId: String? = null
    private var fieldWasFocused = false
    private var saved: Pair<FlowNode, WindowStamp>? = null
    private var editorOpen = false
    private var manualStep: FlowNode? = null
    private var replacementSource: ScreenMLNode? = null
    private var configuredStepPending = false
    private class BranchEditor(val title: String, val sourceId: String?, val suggested: MissingTargetAction, val save: suspend (AssistedBranch) -> Unit) {
        var writing = true
        var examples = false
        var alternatives = false
        var localRule = false
        var description = ""
        var limit = ""
        var pickingLimit = false
        var enteringCount = false
        var direction: MissingSwipeDirection? = null
        var retryReview = false
        var request: BranchDescription? = null
        var options: List<FlowNode> = emptyList()
        var proposed: FlowNode? = null
        var nextStep: FlowNode? = null
    }
    private var branchEditor: BranchEditor? = null
    private var status = ""
    private val conversation: ConversationPanel? = if (model == null && lesson == null) null else
        ConversationPanel(service, model, { sizePanel(resetScroll = false) }, ::render,
            { value -> if (lesson == null) respond(value) else screenReply(lesson, value) }, ::requestStop, ::undoEdit)
            .also { if (lesson != null) it.prefill(lesson.partial.take(2000)) }
    private val assistant: RecorderAssistant? = conversation?.assistant
    private var primaryAction: Button? = null
    private var saveOnly: Button? = null
    private var paused = false
    private var readingRequest: Job? = null
    private var readingReply: String? = null
    private var confirmSave = false
    private var conditionForTurn: (() -> BranchEditor)? = null
    private var conditionButton: Button? = null
    private var suggestedReply: RecorderReply? = null
    private var undoCondition = false
    private var undoStep = false
    private var beforeStep = 0
    private val plan = if (steps.isEmpty()) null else GuidedPlanReview(service, steps, destinations,
        { pkg }, { pkg = it }, requireNotNull(assistant), ::appendReviewed, { hidePanel() },
        { node, stamp -> testStep(node, stamp, hidePanel()) }, ::pickElement, ::removePending)
    private val targets = (search?.targets ?: message?.targets ?: targets).toMutableList()
    private var stepIndex = 0
    private var recipient = message?.recipient.orEmpty()
    private var messageText = message?.text.orEmpty()
    private var matchingChoices: List<RecorderControl>? = null
    private var openChat: RecordedChatTitle? = null
    private var previewedRecipient: RecordedSelector? = null
    private var recordedField: RecordedMessage? = null
    private var pending = false
    private var attempted = false
    private var rejecting = false
    private class FormatChoice(val match: RecorderControl?)
    private var formatChoice: FormatChoice? = null
    private var entryDraft: String? = null
    private var approvalCount = 0
    private var lastScrollKey: Any? = null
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
    private enum class Entry { CHAT_NAME, TARGET, ADD_TARGET, DRAFT, QUERY, MESSAGE }
    private var entry: Entry? = null
    private val choosingRecipient get() = message != null && stepIndex == 0
    private val typing get() = message != null && stepIndex == 1 && stepIndex < targets.size && !intermediate
    private val sending get() = message?.draftOnly == false && stepIndex == 2 && !intermediate
    private val searchField get() = search != null && stepIndex == 1 && !intermediate
    private val searchResult get() = search?.selectResult == true && stepIndex == 2 && !intermediate
    private val replacingTextSource get() = (replacingNode as? ScreenMLNode)?.recordedTextSource != null
    private val repairStep get() = replacingNode as? ScreenMLNode
    private val canCaptureImage get() = !replacingTextSource && !replacingField &&
        repairStep?.recordedMessage == null && repairStep?.reopenSearch == null
    private val replacingField get() = replacingNode is InputNode || (replacingNode as? ScreenMLNode)?.let {
        it.recordedMessage?.send == false || it.recordedSearchQuery != null
    } == true
    private val needsField get() = typing || searchField || replacingField
    private val canAddDraft get() = message?.chatOnly == true && messageText.isEmpty() && recipient.isNotBlank()
    private val hint get() = if (assistant == null) manualHint else if (choosingRecipient && recipient.isNotBlank()) recipient
        else targets.getOrNull(stepIndex).orEmpty()
    private val nextHint get() = if (intermediate) hint else targets.getOrNull(stepIndex + 1)
    private val candidates: List<RecorderControl> get() = snapshot?.let { if (needsField) it.fields else it.controls }.orEmpty()
    private var searching = false
    private var browse = false
    private var dismissedControls = emptySet<RecordedSelector>()
    private var cropAfterGrant: Pair<RecordedSelector, Rect>? = null
    private var atTop = false
    private var atRight = true
    private var manuallyPlaced = false
    private var savedBounds: Rect? = null
    private var highlight: View? = null
    private var highlightLabel: TextView? = null
    private var fold = Rect()
    private var highlightAction: (() -> Unit)? = null
    private var scrollCheck: Job? = null
    private var refreshOnReturn = false
    private var renderVersion = 0
    private val panel = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(16))
    }
    private val scroll = ScrollView(service).apply {
        addView(panel)
        isVerticalScrollBarEnabled = true
        isScrollbarFadingEnabled = true
    }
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
            approvedImageJson = null
            retryImage = false
            cropAfterGrant = null
            if (capture != null) {
                capture = null
                service.stopService(Intent(service, RecorderProjectionService::class.java))
            }
            reset(service.getString(R.string.flow_recorder_display_changed_find_the_target_again))
        }
    }

    private var collapsed = model != null || lesson != null
    private var welcomed = false
    private var confirmingEnd = false
    private var savedSignal = false
    private var cueTimer: Job? = null
    private val orb: TraceOrbView = TraceOrbView(service).apply {
        isFocusable = true
        setOnClickListener {
            if (collapsed && lesson != null) {
                val location = IntArray(2)
                getLocationOnScreen(location)
                lesson.orbY = location[1] + height / 2
            }
            welcomed = true
            collapsed = !collapsed
            if (collapsed) conversation?.closeKeyboard()
            if (lesson != null && job == null && !collapsed) render() else sizePanel()
        }
        // A screen reader can reposition the recorder without a drag gesture.
        androidx.core.view.ViewCompat.addAccessibilityAction(this, "Move to opposite corner") { _, _ ->
            manuallyPlaced = true
            atTop = !atTop
            atRight = !atRight
            sizePanel(resetScroll = false)
            true
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        setOnTouchListener { _, event ->
            val layout = dock.layoutParams as WindowManager.LayoutParams
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = layout.x
                    startY = layout.y
                    dragging = false
                    animate().scaleX(.92f).scaleY(.92f).setDuration(90).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (dx * dx + dy * dy > slop * slop) dragging = true
                    if (dragging) {
                        val area = usableDisplay()
                        layout.x = (startX + dx.toInt()).coerceIn(area.left, maxOf(area.left, area.right - layout.width))
                        layout.y = (startY + dy.toInt()).coerceIn(area.top, maxOf(area.top, area.bottom - layout.height))
                        wm.updateViewLayout(dock, layout)
                        syncHighlight()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (event.actionMasked == MotionEvent.ACTION_UP && !dragging) performClick()
                    else {
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            val area = usableDisplay()
                            manuallyPlaced = true
                            atTop = event.rawY < area.centerY()
                            atRight = event.rawX >= area.centerX()
                        }
                        sizePanel(resetScroll = false)
                    }
                }
            }
            true
        }
    }
    private val cue = TextView(service).apply {
        setTextColor(RecorderViews.palette(service).ink)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 15f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val subCue = TextView(service).apply {
        textSize = 13f
        setTextColor(RecorderViews.palette(service).sub)
        setPadding(0, dp(3), 0, 0)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val titles = LinearLayout(service).apply {
        orientation = LinearLayout.VERTICAL
        minimumHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), 0, dp(4), 0)
        addView(cue)
        addView(subCue)
        setOnClickListener { orb.performClick() }
    }
    private val retrySearch = ImageButton(service, null, android.R.attr.borderlessButtonStyle).apply {
        setImageResource(R.drawable.ic_restart)
        setColorFilter(RecorderViews.palette(service).blue)
        contentDescription = "Retry search"
        tooltipText = "Search this screen again"
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { rescan() }
    }
    private val header = LinearLayout(service).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(orb, dp(56), dp(56))
        addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        conversation?.let {
            addView(retrySearch, dp(48), dp(48))
            addView(it.undoButton, dp(48), dp(48))
            addView(it.more, dp(48), dp(48))
            addView(it.stopButton, dp(48), dp(48))
        }
    }
    private val divider = View(service).apply { setBackgroundColor(RecorderViews.palette(service).line) }
    private val dock: LinearLayout = object : LinearLayout(service) {
        private var night = RecorderViews.palette(service).dark
        override fun onConfigurationChanged(config: android.content.res.Configuration) {
            super.onConfigurationChanged(config)
            post {
                if (active !== this@RecorderOverlay || !isAttachedToWindow) return@post
                val colors = RecorderViews.palette(service)
                if (night != colors.dark) {
                    night = colors.dark
                    cue.setTextColor(colors.ink)
                    subCue.setTextColor(colors.sub)
                    retrySearch.setColorFilter(colors.blue)
                    divider.setBackgroundColor(colors.line)
                    conversation?.refreshColors()
                    panelSurface = surface()
                    cueSurface = surface(25)
                    render()
                } else sizePanel(resetScroll = false)
            }
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        clipToOutline = true
        addView(header)
        addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(16); marginEnd = dp(16) })
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    private var panelSurface: android.graphics.drawable.Drawable = dock.surface()
    private var cueSurface: android.graphics.drawable.Drawable = dock.surface(25)

    private fun dp(value: Int) = (service.resources.displayMetrics.density * value).toInt()

    private fun params(width: Int, height: Int) = WindowManager.LayoutParams(width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END }

    fun show() {
        check(active == null) { "Finish the other recording first." }
        if (lesson != null) launchVerified = true
        attachPanel()
        active = this
        displays.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        scope.watchOverlayFold(service, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) { hinge ->
            fold = hinge
            if (active === this && dock.isAttachedToWindow) sizePanel(resetScroll = false)
        }
        AccessibilityRouter.register(this)
        render()
    }

    // Permission and picker activities sometimes return to our editor while the target
    // is in picture-in-picture. A transient resume is not a request to finish recording.
    fun onEditorResumed(activity: android.app.Activity?): Boolean {
        if (!requestingGrant && !editorOpen && !capturingImage && !retryImage) return false
        if (activity != null && !restoreRequested && android.os.Build.VERSION.SDK_INT >= 26 &&
            service.windows.any { it.isInPictureInPictureMode && it.root?.packageName?.toString() == pkg }) {
            val intent = activity.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                restoreRequested = true
                // Only restore the approved app, then re-read its window before any capture.
                runCatching { activity.startActivity(intent) }
            }
        }
        return true
    }

    fun onAppOpened(commit: () -> Unit) {
        launchCommit = commit
        verifyLaunch()
    }

    private fun verifyLaunch() = work {
        status = service.getString(R.string.flow_recorder_waiting_for_the_selected_app)
        render()
        awaitTarget()
        requireNotNull(launchCommit).invoke()
        launchCommit = null
        launchVerified = true
        status = ""
        when {
            assistant == null -> Unit
            plan != null -> plan.inspect()
            targets.isEmpty() -> status = service.getString(R.string.flow_recorder_start_is_set_add_a_step)
            choosingRecipient && recipient.isBlank() -> status = service.getString(R.string.flow_recorder_which_chat_should_i_open_enter)
            else -> searchScreen(waitForLaunch = true)
        }
    }

    private suspend fun awaitTarget() = RecorderWindow.awaitForeground(pkg)

    private fun findWithModel(waitForLaunch: Boolean = false) = work { searchScreen(waitForLaunch) }

    private fun canRescan(): Boolean {
        if (conversation == null || !launchVerified || job != null || paused || confirmingEnd || pending ||
            conversation.switching || branchEditor != null || entry != null || formatChoice != null ||
            manualStep != null || configuredStepPending || retryImage || editorOpen || requestingGrant) return false
        plan?.let { return it.canRescan }
        lesson?.let {
            return (it.target?.control != null || (it.target == null && it.intent != null && it.instruction.isNotBlank())) &&
                !it.routeQuestion && it.modelQuestion == null && it.intent?.askLimit != true && !it.closedPath
        }
        return stepIndex in targets.indices && hint.isNotBlank() && (!choosingRecipient || recipient.isNotBlank())
    }

    /** A fresh read of the current step. Never retry a dispatch or append a node from this control. */
    private fun rescan() {
        if (active !== this || !canRescan()) return
        conversation?.closeKeyboard()
        removeHighlight()
        rejecting = false
        status = ""
        suggestedReply = null
        confirmSave = false
        when {
            lesson != null -> work {
                val words = lesson.instruction.takeIf { it.isNotBlank() }
                lesson.forgetTarget()
                inspectShown(lesson, words)
            }
            plan != null -> work { plan.inspect() }
            else -> {
                if (suggestedHome && intermediate) {
                    suggestedHome = false
                    intermediate = false
                }
                findWithModel(waitForLaunch = true)
            }
        }
    }

    private fun removePending() {
        onRemoveLast()
        undoCondition = false
        undoStep = false
        approvalCount--
        pendingNode = null
        pending = false
        attempted = false
        focusImageId = null
        fieldWasFocused = false
        if (typing) recordedField = null
        lastSavedStep = null
        lastElement = null
        recoveryAdded = false
        dismissedControls = emptySet()
        clearSelection()
    }

    private suspend fun trySavedStep(approved: Pair<FlowNode, WindowStamp>) {
        val (node, stamp) = approved
        if (assistant != null) {
            // Saving the last proposal advances the cursor. Keep the same committed
            // node pending if dispatch fails so Retry cannot add a second copy.
            if (!pending) stepIndex--
            pending = true
            pendingNode = node
            continueGuidance(approved)
        } else {
            saved = null
            attempted = true
            pendingNode = node
            when (val result = testStep(node, stamp, hidePanel())) {
                is NodeResult.Failure -> error(result.reason)
                is NodeResult.NoImageMatch -> error("The selected image was not found.")
                else -> Unit
            }
            pendingNode = null
            attempted = false
        }
        status = service.getString(R.string.flow_recorder_action_sent_check_the_app_to)
    }

    private suspend fun continueGuidance(approved: Pair<FlowNode, WindowStamp>?) {
        if (approved != null) {
            attempted = true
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
        attempted = false
        pendingNode = null
        if (!intermediate) { stepIndex++; fieldWasFocused = false }
        intermediate = false
        dismissedControls = emptySet()
        clearSelection()
        if (stepIndex < targets.size) {
            searchScreen(waitForLaunch = true)
        } else status = service.getString(R.string.flow_recorder_your_recorded_steps_are_ready_to)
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
                status = service.getString(R.string.flow_recorder_the_search_field_is_already_open)
            }
            if (needsField && fieldWasFocused) {
                val field = scan.fieldAfterImageTap()
                if (field != null && field.selector !in dismissedControls) {
                    selected = field
                    previewTap = true
                    status = service.getString(R.string.flow_recorder_the_image_tap_focused_this_field)
                    return
                }
                if (field == null) {
                    status = service.getString(R.string.flow_recorder_android_didnt_expose_a_focused_input)
                    return
                }
            }
            if (searchResult) {
                val request = requireNotNull(search)
                fun results() = candidates.filter { !it.isTextField && requireNotNull(search).matchesResult(it.selector) &&
                    it.selector !in dismissedControls }
                var matches = results()
                val initiallyMissing = matches.isEmpty()
                val deadline = SystemClock.elapsedRealtime() + 6000L
                while (matches.isEmpty() && request.rule != ResultRule.ORGANIC && waitForLaunch && SystemClock.elapsedRealtime() < deadline) {
                    delay(400)
                    snapshot = RecorderWindow.scan(pkg)
                    matches = results()
                }
                resultAppearedAfterRetry = initiallyMissing && matches.isNotEmpty()
                matchingChoices = matches
                status = when {
                    request.rule != ResultRule.ANY -> request.rule.instruction
                    matches.isEmpty() -> "I couldn’t find a result matching “${request.query}” yet. Retry after results load or show me a result."
                    else -> "Which result should the flow open for “${request.query}”?"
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
                    status = service.getString(R.string.flow_recorder_i_can_see_home_here_shall)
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
                    status = service.getString(R.string.flow_recorder_which_chat_should_i_open_enter)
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
            val share = guide.canShareControls
            val options = if (!share) allOptions else allOptions.asSequence()
                .filter { navigation?.eligible(it) != false }.take(24).map {
                    it.copy(label = it.label.take(72), role = it.role.take(32), parent = it.parent.take(40), resource = it.resource.take(40))
                }.toList()
            val namedField = if (searchField) available.filter { it.isSearchBox() }.singleOrNull() else null
            val index = exact.singleOrNull()?.id ?: if (learned == null && namedField == null &&
                (share || (!choosingRecipient && !sending))) {
                guide.locate(hint, options)?.takeIf { dismissedControls.isEmpty() || allOptions[it].supportsName(hint) }
            } else null
            if (navigation != null) {
                val result = when {
                    learned != null -> "remembered"
                    exact.isNotEmpty() -> "exact"
                    index == null -> "no match"
                    !share -> "local match"
                    else -> "model suggestion"
                }
                android.util.Log.d("RecorderGuide", "Navigation step ${stepIndex + 1}/${targets.size}: $result (visible=${available.size}, shortlist=${options.size})")
            }
            val onlyField = namedField ?: if (typing && scan.titles.isNotEmpty()) available.singleOrNull() else null
            if (index == null && learned == null && onlyField == null) {
                status = if (dismissedControls.isNotEmpty()) "I couldn’t verify another match for $hint. Can you show me the right one?"
                    else "I couldn’t find $hint among the visible controls. Can you show me where it is?"
            } else {
                val proposal = learned ?: index?.let(candidates::get) ?: requireNotNull(onlyField)
                val fresh = RecorderWindow.reviewedScan(pkg, scan.stamp, recipient.takeIf { typing || sending })
                snapshot = fresh
                if (learned != null) check(RecorderCorrections.match(service, pkg, hint, this.candidates) != null) {
                    "The remembered control is no longer unique. Show me which one to use."
                }
                val live = if (needsField) fresh.matchingFields(proposal.selector) else fresh.matchingControls(proposal.selector)
                selected = live.singleOrNull() ?: live.singleOrNull { it.selector == proposal.selector && it.bounds == proposal.bounds }
                check(selected != null) { "The suggested control changed. Try a fresh search." }
                check(needsField || choosingRecipient || RecorderScope.maySuggest(hint, requireNotNull(selected).selector.title)) {
                    "This control could affect multiple items or remove data. Select the intended control manually."
                }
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

    override val eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
        AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_FOCUSED or
        AccessibilityEvent.TYPE_VIEW_SCROLLED

    override fun onServiceDisconnected() { finish() }

    override fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (editorOpen || requestingGrant || capturingImage || retryImage) return
        // A non-focusable overlay can miss IME insets when the focused field is in another app.
        // Window events often arrive before the keyboard reaches its final height.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            scheduleKeyboardLayout()
        }
        lesson?.let { screen ->
            val previous = screen.target?.stamp ?: screen.test?.second ?: return
            val scrolled = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED && event.windowId == previous.id
            val switched = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                event.packageName != service.packageName && event.packageName?.toString() != boundApp &&
                service.windows.any { it.id == event.windowId && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            if (scrolled || switched) {
                screen.forgetTarget()
                removeHighlight()
                status = "The screen changed. Point again to confirm the target."
                if (job == null && conversation?.editing != true) render()
            }
            return
        }
        val editing = paused || branchEditor != null || manualStep != null || configuredStepPending || entry != null ||
            conversation?.editing == true || conversation?.switching == true
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            val window = plan?.proposalWindowId ?: snapshot?.stamp?.id?.takeIf { selected != null }
            if (window == null || event.windowId != window || event.packageName?.toString() != pkg) return
            if (editing || formatChoice != null || rejecting) {
                // Keep the user's keyboard and choices intact while the app scrolls underneath.
                removeHighlight()
                refreshOnReturn = true
            } else if (highlight != null || scrollCheck?.isActive == true) {
                followSelectionAfterScroll()
            }
            return
        }
        if (editing || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.packageName == service.packageName) return
        val previous = snapshot?.stamp
        if (previous != null && conversation != null && !pending && !searching) {
            // Focus returning from our own editor can emit a new event for the same app
            // window. Keep the proposal only. Approval still requires a fresh, unique match.
            val current = runCatching { RecorderWindow.stamp(pkg) }.getOrNull()
            if (current != null && current.copy(generation = previous.generation) == previous) return
        }
        if (conversation != null && snapshot == null && saved != null && !pending) {
            // Losing the live window (including when the keyboard closes) invalidates the
            // test button, but does not change an approved draft or its last edit.
            saved = null
            savedBounds = null
            render()
        } else if (snapshot != null || saved != null) {
            reset(if (pending) "The screen changed. If you completed this step, continue so I can check the new screen."
                else "Window changed. Check the current screen.", keepRecipientPreview = true)
        }
    }

    private fun followSelectionAfterScroll() {
        // Leave user-initiated work alone. Only debounce our own read-only checks.
        if (job != null && job !== scrollCheck) return
        scrollCheck?.cancel()
        job = null
        removeHighlight()
        work {
            delay(220)
            val found = if (plan != null) plan.followSelection() else {
                val target = selectorFor(requireNotNull(selected))
                val fresh = RecorderWindow.reviewedScan(pkg, requireNotNull(snapshot).stamp,
                    recipient.takeIf { typing || sending }, discoverChat = choosingRecipient)
                val live = if (needsField) fresh.field(target) else fresh.matchingControls(target).singleOrNull()
                if (live == null) clearSelection() else {
                    snapshot = fresh
                    selected = live
                    matchingChoices = null
                }
                live != null
            }
            if (!found) status = "That target is no longer uniquely visible. Choose it again."
        }
        scrollCheck = job
    }

    private fun clearSelection() {
        suggestedReply = null
        confirmSave = false
        savedBounds = null
        formatChoice = null
        refreshOnReturn = false
        rejecting = false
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
        lesson?.forgetTarget()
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
        conversation?.resetHeader()
        displays.unregisterDisplayListener(displayListener)
        AccessibilityRouter.unregister(this)
        clearSelection()
        cancelKeyboardLayout()
        runCatching { wm.removeViewImmediate(dock) }
        service.stopService(Intent(service, RecorderProjectionService::class.java))
    }

    private fun requestStop() {
        val unfinished = conversation?.hasDraft == true || branchEditor != null || lesson?.target != null ||
            lesson?.intent != null || lesson?.route != null || lesson?.returning != null ||
            selected != null || plan?.hasProposal == true || entry != null || manualStep != null
        if (!unfinished || job != null) finish()
        else {
            confirmingEnd = true
            render()
        }
    }

    private fun finish() { close(); onFinish() }

    private fun reviewChoices() {
        if (approvalCount > 0) {
            if (conversation == null) label("$approvalCount approved " + if (approvalCount == 1) "step" else "steps")
            if (conversation == null) label(when {
                pending || plan?.pending == true -> service.getString(R.string.flow_recorder_a_saved_step_still_needs_checking)
                else -> service.getString(R.string.flow_recorder_review_the_connections_and_test_the)
            })
            button(service.getString(R.string.flow_recorder_save_and_review_flow)) { work { onSaveReview(); finish() } }
        }
        button(service.getString(R.string.flow_recorder_finish_review_graph), allowWhileBusy = searching) { finish() }
    }

    /** Only wrap inference. Cancelling must never repeat or interrupt an approved device action. */
    private suspend fun <T> readRequest(reply: String? = null, block: suspend () -> T): T {
        val owner = currentCoroutineContext().job
        readingRequest = owner
        readingReply = reply
        render()
        try {
            val result = block()
            currentCoroutineContext().ensureActive()
            return result
        } finally {
            if (readingRequest === owner) {
                readingRequest = null
                readingReply = null
            }
        }
    }

    private fun work(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        retrySearch.isEnabled = false
        // Assign the job before executing even a synchronous action.
        val task = scope.launch(start = CoroutineStart.LAZY) {
            // Do not retry an action on an exception. Only the user can approve a new dispatch.
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: RecorderReplyFailure) {
                branchEditor?.retryReview = true
                status = requireNotNull(e.message)
            }
            catch (e: Exception) { if (branchEditor == null) clearSelection(); status = e.message ?: "Try a fresh scan." }
            finally {
                if (active === this@RecorderOverlay && currentCoroutineContext().isActive) {
                    job = null
                    if (lesson != null || pickingOcr) capture?.suspendFrames()
                    if (!requestingGrant) {
                        dock.visibility = View.VISIBLE
                        render()
                    }
                }
            }
        }
        job = task
        orb.show(TraceExpression.SEARCHING)
        for (i in 0 until panel.childCount) {
            val control = panel.getChildAt(i)
            if (control is Button && control.tag != true) control.isEnabled = false
        }
        task.start()
    }

    private fun label(value: String): TextView = TextView(service).apply {
        text = value
        copyStyle(lead = panel.childCount == 0 || value.endsWith("?"), progress = value.startsWith("Step "))
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = panel.childCount == 0
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.addView(this)
    }

    private fun primary(value: String, press: () -> Unit) {
        primaryAction = button(value, press = press)
    }

    private fun button(value: String, allowWhileBusy: Boolean = false, press: () -> Unit): Button {
        val version = renderVersion
        return Button(service).apply {
            text = value
            actionStyle()
            tag = allowWhileBusy
            isEnabled = allowWhileBusy || job?.isActive != true
            setOnClickListener { if (active === this@RecorderOverlay && version == renderVersion && (allowWhileBusy || job?.isActive != true)) press() }
        }.also { panel.addView(it, it.rowParams()) }
    }

    private suspend fun pickElement(stamp: WindowStamp, options: List<Pair<String, Rect>>): Int? {
        check(options.isNotEmpty()) { "This app exposes no matching elements here. Try an image target or open the intended screen." }
        restoreRequested = false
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

    /** A generic request to point at a target does not select its replay format. */
    private fun chooseTarget(elementOnly: Boolean = false, match: RecorderControl? = null) {
        rejecting = false
        val canUseImage = plan?.canUseImage ?: (canCaptureImage && (message == null || typing || intermediate))
        when {
            !elementOnly && canUseImage -> { formatChoice = FormatChoice(match); render() }
            match != null -> chooseMatch(match, requireNotNull(snapshot))
            plan != null -> work { status = ""; plan.selectOnScreen() }
            else -> chooseOnScreen(intermediate)
        }
    }

    private fun targetCard(title: String, description: String, crop: Bitmap? = null) {
        val row = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = previewBackground()
            setPadding(dp(10), dp(8), dp(12), dp(8))
            if (crop != null) addView(ImageView(service).apply {
                setImageBitmap(crop)
                contentDescription = "Selected crop"
            }, dp(42), dp(42))
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), 0, dp(8), 0)
                addView(TextView(service).apply {
                    text = title
                    textSize = 14f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(RecorderViews.palette(service).ink)
                })
                addView(TextView(service).apply {
                    text = description
                    textSize = 12f
                    setTextColor(RecorderViews.palette(service).sub)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(service).apply {
                setImageResource(R.drawable.flow_scan)
                setColorFilter(RecorderViews.palette(service).mint)
            }, dp(20), dp(20))
        }
        panel.addView(row, row.rowParams().apply { topMargin = dp(3); bottomMargin = dp(9) })
    }

    private fun formatOption(title: String, explanation: String, icon: Int, press: () -> Unit) {
        val version = renderVersion
        val option = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = actionBackground()
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minimumHeight = dp(57)
            isFocusable = true
            addView(ImageView(service).apply {
                val image = icon == R.drawable.flow_image
                background = iconTile(image)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setImageResource(icon)
                setColorFilter(if (image) RecorderViews.palette(service).accent else RecorderViews.palette(service).mint)
            }, dp(36), dp(36))
            addView(LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(TextView(service).apply {
                    text = title
                    copyStyle(lead = true)
                    textSize = 15f
                    setPadding(0, 0, 0, dp(2))
                })
                addView(TextView(service).apply {
                    text = explanation
                    textSize = 12f
                    setTextColor(RecorderViews.palette(service).sub)
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(service).apply {
                setImageResource(R.drawable.flow_next)
                setColorFilter(RecorderViews.palette(service).sub)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, dp(16), dp(16))
            setOnClickListener {
                if (active === this@RecorderOverlay && version == renderVersion && job?.isActive != true) press()
            }
            androidx.core.view.ViewCompat.setScreenReaderFocusable(this, true)
        }
        panel.addView(option, option.rowParams())
    }

    private fun formatOptions(image: () -> Unit, ocr: () -> Unit, element: () -> Unit) {
        formatOption("Screen Understanding", "Use the control’s label or ID.", R.drawable.flow_element, element)
        formatOption("Text (OCR)", "Find visible words on this device, even without a label.", R.drawable.flow_scan, ocr)
        formatOption("Image Match", "Match a crop by appearance.", R.drawable.flow_image, image)
    }

    private fun drawTargetFormats(choice: FormatChoice) {
        label("How should the flow find this target?")
        choice.match?.let { label(it.selector.title.take(120)) }
        formatOptions(image = {
            formatChoice = null
            work {
                if (plan != null) plan.pickImage(::requestImage)
                else requestImage(choice.match ?: selected, snapshot?.stamp)
            }
        }, ocr = {
            formatChoice = null
            work {
                if (plan != null) plan.pickImage(::requestOcr)
                else requestOcr(choice.match ?: selected, snapshot?.stamp)
            }
        }, element = {
            formatChoice = null
            if (plan != null && choice.match != null && choice.match === plan.proposedControl) render()
            else chooseTarget(elementOnly = true, match = choice.match)
        })
        button(service.getString(R.string.flow_recorder_cancel)) { formatChoice = null; render() }.toolStyle()
    }

    private fun chooseOnScreen(asIntermediate: Boolean = false) = work { selectElement(asIntermediate) }

    private suspend fun selectElement(asIntermediate: Boolean) {
        if (replacingTextSource) {
            val before = RecorderWindow.scan(pkg, readText = true)
            val index = pickElement(before.stamp, before.texts.map { it.text to it.bounds }) ?: return
            val picked = before.texts[index]
            val source = before.sourceFor(picked)
            val fresh = RecorderWindow.scan(pkg, readText = true)
            check(fresh.textAt(source)?.text == picked.text) { "The selected text changed. Pick it again." }
            replacementSource = requireNotNull(repairStep).copy(recordedTextSource = source)
            status = "Replace the text source with “${picked.text.take(100)}”?"
            return
        }
        val oldChoice = selected
        val oldIntermediate = intermediate
        intermediate = asIntermediate
        awaitTarget()
        val chat = recipient.takeIf { typing || sending }
        val current = RecorderWindow.scan(pkg, chatTitle = chat)
        val options = if (needsField) current.fields else current.controls.filter {
            (!sending || it.selector.sendControl() != SendControl.INCOMING) &&
                (!searchResult || !it.isTextField && requireNotNull(search).eligibleResult(it.selector))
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
            status = service.getString(R.string.flow_recorder_selection_cancelled)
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
            status = ""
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
        if ((choosingRecipient && !intermediate) || repairStep?.recordedSelector?.chatRowName != null)
            control.rowSelector() ?: control.selector else control.selector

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
                mode == Entry.QUERY -> service.getString(R.string.flow_recorder_search_query)
                mode == Entry.MESSAGE -> "Message text"
                mode == Entry.DRAFT -> "Draft text for $recipient"
                mode == Entry.CHAT_NAME && choosingRecipient -> "Full or partial chat name"
                mode == Entry.CHAT_NAME -> "Displayed chat title"
                else -> "Visible control to find"
            }
            setText(entryDraft ?: when (mode) {
                Entry.CHAT_NAME -> recipient
                Entry.QUERY -> this@RecorderOverlay.search?.query.orEmpty()
                Entry.MESSAGE -> messageText
                Entry.TARGET -> this@RecorderOverlay.hint
                else -> ""
            })
            setSelection(text.length)
            doAfterTextChanged { entryDraft = it?.toString() }
            inputStyle()
        }
        panel.addView(input)
        input.showRecorderKeyboard { entry == mode && !collapsed }
        fun closeInput() {
            entry = null
            entryDraft = null
            service.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(input.windowToken, 0)
        }
        button(when (mode) {
            Entry.QUERY, Entry.MESSAGE -> service.getString(R.string.flow_recorder_review_text)
            Entry.CHAT_NAME -> service.getString(R.string.flow_recorder_use_this_name)
            Entry.DRAFT -> service.getString(R.string.flow_recorder_find_the_message_field)
            else -> service.getString(R.string.flow_recorder_use_this_target)
        }) {
            val name = if (mode == Entry.MESSAGE) input.text.toString() else input.text.toString().trim()
            val limit = when (mode) { Entry.QUERY -> 200; Entry.MESSAGE -> 2000; else -> 120 }
            val draft = if (mode == Entry.DRAFT) draftReply(name) else null
            if (mode == Entry.DRAFT && draft == null) {
                input.error = service.getString(R.string.flow_recorder_enter_the_draft_or_quote_the)
            } else if (draft != null || name.isNotBlank() && name.length <= limit) {
                closeInput()
                when (mode) {
                    Entry.QUERY -> {
                        search = requireNotNull(search).copy(query = name)
                        targets.clear()
                        targets.addAll(requireNotNull(search).targets)
                    }
                    Entry.MESSAGE -> messageText = name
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
            } else input.error = "Enter 1–$limit characters."
        }
        button(service.getString(R.string.flow_recorder_cancel)) { closeInput(); render() }
    }

    private fun attachPanel() {
        if (dock.parent != null) return
        val layout = params(minOf(dp(336), service.resources.displayMetrics.widthPixels), -2)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            layout.flags = layout.flags or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            layout.setFitInsetsTypes(0)
            layout.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            layout.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
        dock.setOnApplyWindowInsetsListener { view, insets ->
            scheduleKeyboardLayout()
            view.onApplyWindowInsets(insets)
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) observeKeyboardAnimation()
        wm.addView(dock, layout)
    }

    private var reservedImeHeight = 0

    // Reserve the final keyboard height before its first frame. On dismissal
    // keep that space until the keyboard has finished sliding out.
    @androidx.annotation.RequiresApi(30)
    private fun observeKeyboardAnimation() {
        dock.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(
            DISPATCH_MODE_CONTINUE_ON_SUBTREE
        ) {
            private var current: android.view.WindowInsetsAnimation? = null

            override fun onStart(
                animation: android.view.WindowInsetsAnimation,
                bounds: android.view.WindowInsetsAnimation.Bounds
            ): android.view.WindowInsetsAnimation.Bounds {
                if (animation.typeMask and WindowInsets.Type.ime() != 0) {
                    current = animation
                    reservedImeHeight = bounds.upperBound.bottom
                    updateKeyboardLayout.run()
                }
                return bounds
            }

            override fun onProgress(
                insets: WindowInsets,
                runningAnimations: MutableList<android.view.WindowInsetsAnimation>
            ): WindowInsets = insets

            override fun onEnd(animation: android.view.WindowInsetsAnimation) {
                if (current !== animation) return
                current = null
                reservedImeHeight = 0
                scheduleKeyboardLayout()
            }
        })
    }

    private val updateKeyboardLayout = Runnable {
        if (active === this && dock.isAttachedToWindow && dock.isShown) {
            sizePanel(resetScroll = false)
            val field = dock.findFocus() as? EditText
            field?.post {
                if (field.isAttachedToWindow && field.isFocused) {
                    field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height + dp(8)), true)
                }
            }
        }
    }
    // Non-focusable overlays may only get Accessibility window events. Check
    // during the transition too, without polling while the keyboard is idle.
    private val keyboardChecks = listOf(64L, 150L, 260L, 400L).map { delay ->
        delay to Runnable { updateKeyboardLayout.run() }
    }

    private fun cancelKeyboardLayout() {
        reservedImeHeight = 0
        dock.removeCallbacks(updateKeyboardLayout)
        keyboardChecks.forEach { (_, action) -> dock.removeCallbacks(action) }
    }

    private fun scheduleKeyboardLayout() {
        if (!dock.isAttachedToWindow || active !== this) return
        dock.removeCallbacks(updateKeyboardLayout)
        dock.postOnAnimation(updateKeyboardLayout)
        keyboardChecks.forEach { (delay, action) ->
            dock.removeCallbacks(action)
            dock.postDelayed(action, delay)
        }
    }

    private suspend fun inspectShown(screen: ScreenLesson, words: String? = null, crop: Boolean = false,
                                     ocr: Boolean = false) {
        conversation?.closeKeyboard()
        val previous = screen.target
        hidePanel()
        RecorderWindow.awaitAppFocus()
        val current = RecorderWindow.foregroundPackage()
        if (previous != null && previous.pkg != current) {
            screen.forgetTarget()
            error("The app changed. Point again in the new app.")
        }
        pkg = current
        val intent = screen.intent
        val read = intent?.action == ShownAction.READ
        val field = intent?.action in setOf(ShownAction.PASTE, ShownAction.TYPE)
        // A reply can arrive while the app is still replacing its application window.
        // Wait before discovering a new target. Never rebind an existing approval here.
        if (previous == null && (words != null || AssistedRecording.displayCapture)) RecorderWindow.awaitForeground(current)
        val scan = RecorderWindow.scan(current, readText = read)
        status = ""
        screen.test = null
        if (crop || ocr) {
            check(!field && !read) { "Choose a field or text source for this step." }
            screen.forgetTarget()
            if (ocr) requestOcr(previous?.control, scan.stamp) else requestImage(previous?.control, scan.stamp)
            return
        }
        if (read) {
            val index = pickElement(scan.stamp, scan.texts.map { it.text.take(100) to it.bounds }) ?: return
            val selectedText = scan.texts[index]
            screen.target = ShownTarget(current, scan.stamp, text = selectedText.copy(source = scan.sourceFor(selectedText)))
                .revalidate(intent, returning = true)
            return
        }
        val point = if (words != null) null else pickScreenPoint(service, wm) ?: return
        val picked = scan.shownControl(point, words.orEmpty(), screen.orbY, field)
        if (picked == null && point == null) {
            status = "I can’t tell which one you mean. Point to it on screen."
            return
        }
        // Older Android reports the picker's full-screen window briefly after the
        // touch ends. Wait for dismissal before comparing the same underlying app.
        if (point != null && AssistedRecording.displayCapture) delay(180)
        val fresh = RecorderWindow.reviewedScan(current, scan.stamp)
        if (point != null) {
            val now = fresh.shownControl(point, "", screen.orbY, field)
            check(now?.selector == picked?.selector && now?.bounds == picked?.bounds) { "The screen moved. Point again." }
        }
        val control = picked?.takeIf { it.selector.identifiable }
        screen.target = ShownTarget(current, fresh.stamp, control)
        if (control == null) {
            status = if (field) "Point to an editable text field." else "No stable label or ID here. Choose visible text or an image."
        }
    }

    private fun screenReply(screen: ScreenLesson, value: String) {
        if (job?.isActive == true) return
        val words = value.trim().lowercase().trimEnd('.', '!')
        when {
            words in setOf("undo", "undo that") -> { undoEdit(); return }
            words in setOf("done", "finish", "review flow") -> { finish(); return }
            words in setOf("no", "wrong one", "not this one", "not that one", "this one, not that one", "choose again", "wrong target") -> {
                screen.forgetTarget()
                work { inspectShown(screen) }
                return
            }
            screen.closedPath -> {
                val count = (RetryReply.parse(words) as? RetryReply.Count)?.count ?: words.toIntOrNull()
                if (count == null || count <= 0) {
                    status = "Enter a positive number of taps, or keep watching until stopped."
                    render()
                } else work {
                    screen.lastStep = screen.setLimit(requireNotNull(screen.lastStep), count)
                    screen.endingWatch = false
                    status = "The flow will continue after $count taps."
                }
                return
            }
        }
        work {
            if (ConversationReplies.wantsOcr(words)) {
                inspectShown(screen, ocr = true)
                return@work
            }
            val approved = screen.lastStep
            if (approved?.conditionTarget != null && approved.targetWatch == null && screen.target == null &&
                screen.intent == null && !recoveryAdded && (words.startsWith("if ") || words.contains("missing"))) {
                val editor = shownCondition(approved)
                branchEditor = editor
                editor.writing = true
                editor.description = value
                status = ""
                if (BranchDescription.common(value) != null) interpretCondition(editor, value)
                return@work
            }
            val request = ShownIntent.local(value, screen.intent)
            if (request == null) {
                screen.modelQuestion = value
                conversation?.prefill(value)
                status = if (screen.intent?.askLimit == true) "How many taps? Enter a number or say “until stopped”."
                    else "I’m not sure which action you mean. Try “tap it” or “type hello here”."
                return@work
            }
            applyShownRequest(screen, request, value)
        }
    }

    private suspend fun applyShownRequest(screen: ScreenLesson, request: ShownIntent, words: String) {
        screen.modelQuestion = null
        if (screen.intent == null || Regex("""(?i)\b(tap|press|click|select)\b""").containsMatchIn(words))
            screen.instruction = words
        screen.routeQuestion = false
        screen.intent = request
        status = ""
        if (request.askLimit) return
        val target = screen.target
        if (request.action == ShownAction.PASTE && screen.sourceKey == null) {
            if (target != null) screen.returning = PendingScreen(target, request, screen.instruction)
            screen.forgetTarget()
            screen.intent = ShownIntent(ShownAction.READ, firstLine = request.firstLine)
            status = "Show me the text to read first. Open its app and choose the text."
            return
        }
        if (request.action == ShownAction.READ && target?.text == null ||
            request.action != ShownAction.READ && target?.text != null ||
            request.action in setOf(ShownAction.PASTE, ShownAction.TYPE) && target?.control?.isTextField != true) {
            screen.forgetTarget()
        }
        if (screen.target == null) inspectShown(screen, words)
    }

    private fun shownCondition(node: FlowNode) = BranchEditor(node.label, node.id, MissingTargetAction.WAIT) { rule ->
        onConditionChange(node, rule)
        recoveryAdded = true
        undoCondition = true
    }

    private suspend fun validateShown(screen: ScreenLesson, chosen: ShownTarget, request: ShownIntent,
                                      returning: Boolean = false): ShownTarget {
        conversation?.closeKeyboard()
        hidePanel()
        val fresh = chosen.revalidate(request, returning)
        if (fresh.ocr != null) {
            val provider = checkNotNull(capture) { "Share the screen and select the text again." }
            check(TraceOcr.observe(fresh.ocr, provider, fresh.stamp, WatchCheck.CONFIRM) {}) {
                "The selected text isn’t visible. Show it again or select another line."
            }
        }
        if (fresh.image != null) {
            val executor = VisualTriggerNodeExecutor(checkNotNull(capture) { "Share the screen and select the image again." })
            check(executor.observeImage(fresh.image, fresh.stamp, WatchCheck.CONFIRM) { error("Unexpected dispatch") }) {
                "The selected image isn’t visible. Show it again or choose a different crop."
            }
        }
        if (!returning) check(screen.target === chosen && screen.intent == request) { "The screen changed. Point again." }
        return fresh
    }

    private fun saveShown(screen: ScreenLesson, chosen: ShownTarget, request: ShownIntent, prepared: Boolean) = work {
        val fresh = validateShown(screen, chosen, request)
        val after = if (request.action == ShownAction.DISAPPEAR && request.value.isNotBlank()) {
            val apps = com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps(service, assisted = true)
            val app = checkNotNull(apps.singleOrNull { it.appName.equals(request.value, true) || it.packageName == request.value }) {
                "Name one installed app exactly, or save the wait and show me the next step."
            }
            RecorderWindow.requireEligible(app.packageName)
            LaunchAppNode(label = "Open " + app.appName, appPackageName = app.packageName, awaitRecordedWindow = true)
        } else null
        val step = screen.makeStep(fresh, request, prepared, after)
        RecorderWindow.verify(fresh.pkg, fresh.stamp)
        screen.save(step, fresh.stamp)
        savedSignal = true
        approvalCount++
        undoStep = true
        undoCondition = false
        lastElement = screen.lastStep
        recoveryAdded = step.recovery != null
        status = "Step ${screen.count} saved · " + request.description
        conversation?.prefill("")
    }

    private fun drawLesson(screen: ScreenLesson) {
        val chat = requireNotNull(conversation)
        val target = screen.target
        val request = screen.intent
        val pending = screen.returning ?: screen.route
        val modelWords = screen.modelQuestion
        if (collapsed) return
        if (status.isNotBlank()) label(status)
        if (screen.closedPath) {
            if (screen.endingWatch) {
                label("After how many taps should the flow continue?")
                primary("Keep watching until stopped") { screen.endingWatch = false; status = ""; render() }
                chat.arrange(panel, primaryAction, true, "Number of taps") {}
                return
            }
            label("This watch runs until you stop the flow. Set a tap limit to continue to another step.")
            button("Review flow") { finish() }.actionStyle(primary = true)
            button("Set a limit and add a step") { screen.endingWatch = true; status = ""; render() }
            button("Undo step") { undoEdit() }
            return
        }
        val readyForNext = screen.count > 0 && target == null && request == null && modelWords == null
        val secondary = mutableListOf<Button>()
        if (target != null) {
            if (!screen.routeQuestion && (request == null || request.askLimit || target.name.isEmpty())) {
                targetCard(target.name.ifEmpty { "Image area" }, appName(target.pkg))
            }
            (target.control?.bounds ?: target.text?.bounds)?.let(::highlight)
        }
        if (request?.askLimit == true) {
            label("How many taps do you want? Enter a number or reply “until stopped”.")
            primary("Until stopped") { screenReply(screen, "until stopped") }
        } else if (target != null && target.control == null && target.image == null && target.text == null && target.ocr == null) {
            if (request?.action !in setOf(ShownAction.READ, ShownAction.TYPE, ShownAction.PASTE)) {
                button("Text (OCR) · Select a line") { work { inspectShown(screen, ocr = true) } }
                primary("Image Match · Crop image") { work { inspectShown(screen, crop = true) } }
            }
            button("Point again") { screen.forgetTarget(); work { inspectShown(screen) } }
            return
        } else if (target != null && request != null && target.control != null && !target.elementApproved &&
            request.action !in setOf(ShownAction.TYPE, ShownAction.PASTE)) {
            label(target.name + "   /   " + appName(target.pkg)).copyStyle(progress = true)
            label("How should the flow find this target?")
            formatOptions(image = { work { inspectShown(screen, crop = true) } },
                ocr = { work { inspectShown(screen, ocr = true) } }, element = {
                screen.target = target.copy(elementApproved = true)
                status = ""
                render()
            })
            button("Wrong target · Point again") { screen.forgetTarget(); work { inspectShown(screen) } }.toolStyle()
            return
        } else if (target != null && request != null && screen.routeQuestion) {
            label("How should replay reach this screen?")
            button("I’ll open it · Save step") { saveShown(screen, target, request, true) }
            button("Launch " + appName(target.pkg) + " · Save step") { saveShown(screen, target, request, false) }
            button("Teach the steps to get here") {
                screen.route = PendingScreen(target, request, screen.instruction)
                screen.clearStep()
                status = "Go to the first screen. Point to each navigation step, then return to the saved target."
                render()
            }
            button("Back") { screen.routeQuestion = false; render() }.toolStyle()
            return
        } else if (target != null && request != null) {
            label("Step " + (screen.count + 1).toString().padStart(2, '0') + "   /   " + appName(target.pkg))
            label(request.description).copyStyle(lead = true)
            if (target.image != null) {
                val preset = kotlinx.serialization.json.Json.decodeFromString<com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset>(target.image.visionPresetJson)
                val preview = BitmapFactory.decodeFile(preset.regions.single().templatePath, BitmapFactory.Options().apply { inSampleSize = 2 })
                targetCard(target.name, "Image Match · " + appName(target.pkg), preview)
            } else targetCard(target.name, if (target.ocr != null) "Text (OCR)" else "Screen Understanding")
            if (request.watch?.mode == TargetWatch.Mode.EACH) label("While this flow runs, wait for it to disappear before another tap.")
            if (!screen.askStart && screen.currentApp() != target.pkg)
                label("This adds an app launch for " + appName(target.pkg) + ".")
            if ((screen.route != null || screen.returning != null) && request.watch?.untilStopped == true)
                label("Choose a tap limit to continue to the pending step.")
            else primary(if (screen.askStart) "Review start" else "Save step") {
                if (screen.askStart) { screen.routeQuestion = true; render() }
                else saveShown(screen, target, request, false)
            }
        } else if (target != null) {
            label(if (target.control?.isTextField == true) "What should I enter here?" else "What should happen with this target?")
            primary("Tap once") { screenReply(screen, "tap it") }
        } else {
            if (request != null) label(request.description + " · Show me the target.")
            else if (pending != null) label("Pending · " + pending.intent.description)
            else if (screen.count == 0 && status.isBlank()) {
                label("What should I do here?")
                label("Describe one step or point to a control.")
            }
            else if (readyForNext) label("What’s next?")
            if (pending != null && screen.count > 0 && request == null) {
                primary("Return to " + pending.target.name) {
                    work {
                        val fresh = validateShown(screen, pending.target, pending.intent, returning = true)
                        pkg = fresh.pkg
                        screen.target = fresh
                        screen.intent = pending.intent
                        screen.instruction = pending.instruction
                        if (screen.returning != null) screen.returning = null else screen.route = null
                        status = "Confirm this target again."
                    }
                }
                label("Open its screen first, or show another step on the way.")
                secondary += button("Add next step") { work { inspectShown(screen) } }
            } else if (readyForNext) {
                primary("Add next step") { work { inspectShown(screen) } }
                val saved = screen.lastStep
                if (saved?.conditionTarget != null && saved.targetWatch == null && !recoveryAdded) {
                    secondary += button("Add condition") {
                        branchEditor = shownCondition(saved)
                        status = ""
                        render()
                    }
                }
                secondary += button("Finish and review flow") { finish() }
            } else primary(if (request?.action == ShownAction.READ) "Choose text on screen" else "Point on screen") {
                work { inspectShown(screen) }
            }
        }
        if (modelWords != null && assistant != null) {
            label("Ask sends just this reply to " + chat.model.name + ".")
            primary("Ask assistant") {
                work {
                    val kind = if (target?.control?.isTextField == true) "field" else "target"
                    val answer = readRequest(modelWords) { assistant.shownAction(modelWords, kind) }
                    if (screen.target !== target) return@work
                    val proposal = ShownIntent.suggestion(answer)
                    if (proposal == null) status = "Please describe one action, or point again."
                    else { chat.prefill(""); applyShownRequest(screen, proposal, modelWords) }
                }
            }
        }
        val review = secondary.firstOrNull { it.text == "Finish and review flow" }
        chat.arrange(panel, primaryAction, undoStep || undoCondition, when {
            request?.askLimit == true -> "Number of taps"
            readyForNext -> "Describe the next step…"
            target == null -> "Describe a step…"
            request == null -> "Or describe the action…"
            else -> "Correct this step…"
        }, secondary = secondary.filterNot { it === review }, paired = review, icon = when {
            modelWords != null || request?.askLimit == true -> null
            readyForNext && pending == null -> R.drawable.flow_point
            target != null && request != null -> R.drawable.flow_check
            target != null -> R.drawable.flow_point
            pending == null -> R.drawable.flow_scan
            else -> null
        }) {
            if (pending != null) button("Discard the deferred step") {
                if (screen.returning != null) screen.returning = null else screen.route = null
                status = "Removed the pending step."
                render()
            }
            if (target != null) button("Point again") { screen.forgetTarget(); work { inspectShown(screen) } }
            if (request?.action !in setOf(ShownAction.READ, ShownAction.TYPE, ShownAction.PASTE)) {
                button("Text (OCR) · Select a line") { work { inspectShown(screen, ocr = true) } }
                button("Image Match · Crop image") { work { inspectShown(screen, crop = true) } }
            }
            screen.test?.let { (node, stamp) ->
                button("Try once now") { work {
                    screen.test = null
                    val after = hidePanel()
                    val fresh = RecorderWindow.reviewedScan(pkg, stamp)
                    val outcome = testStep(node, fresh.stamp, after)
                    check(outcome == NodeResult.Success) { (outcome as? NodeResult.Failure)?.reason ?: "The target was missing." }
                    status = "Tried the saved step once."
                } }
            }
            if (target != null || request != null || modelWords != null) button("Discard pending step") {
                screen.clearStep(); status = ""; chat.prefill(""); render()
            }
            if (assistant != null) button("Switch assistant") { chat.startSwitch() }
            button("Review flow") { finish() }
        }
    }

    private fun appName(name: String): String = runCatching {
        val pm = service.packageManager
        pm.getLaunchIntentForPackage(name)?.resolveActivityInfo(pm, 0)?.loadLabel(pm)?.toString()
            ?: pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString()
    }.getOrDefault(name)

    private fun render() {
        if (editorOpen || requestingGrant) return
        attachPanel()
        // A proposed action needs the review controls. The launch cue can time out
        // before a slow scan finishes, so its timer must not determine this state.
        if (collapsed && lesson == null && conversation != null && launchVerified && job == null &&
            (selected != null || plan?.hasProposal == true || matchingChoices != null)) {
            collapsed = false
            welcomed = true
        }
        conversation?.resetHeader()
        primaryAction = null
        conditionButton = null
        if (readingRequest == null) conditionForTurn = null
        saveOnly = null
        renderVersion++
        panel.removeAllViews()
        removeHighlight()
        if (confirmingEnd) {
            label("Review your flow?")
            label("Only approved steps will appear in your flow.")
            val keep = button("Keep recording") { confirmingEnd = false; render() }
            val review = button(service.getString(R.string.flow_recorder_return_to_flow_builder)) { finish() }
            if (conversation != null) {
                panel.removeView(keep)
                panel.removeView(review)
                conversation.pairActions(panel, keep, review)
            }
            sizePanel()
            return
        }
        if (!launchVerified) {
            label(status.ifBlank { "Opening the selected app…" })
            if (job == null && launchCommit != null) button(service.getString(R.string.flow_recorder_check_app_again)) { verifyLaunch() }
            button(service.getString(R.string.flow_recorder_cancel_recording), allowWhileBusy = true) { finish() }
            sizePanel()
            return
        }
        replacementSource?.let { replacement ->
            label(status)
            button(service.getString(R.string.flow_recorder_save_text_source)) { work {
                val fresh = RecorderWindow.scan(pkg, readText = true)
                check(fresh.textAt(requireNotNull(replacement.recordedTextSource)) != null) { "Choose the source again." }
                appendReviewed(replacement)
                replacementSource = null
                finish()
            } }
            button(service.getString(R.string.flow_recorder_choose_again)) { replacementSource = null; chooseOnScreen() }
            button(service.getString(R.string.flow_recorder_cancel)) { replacementSource = null; reset("") }
            sizePanel()
            return
        }
        if (retryImage) {
            label(status)
            label(service.getString(R.string.flow_recorder_restore_the_selected_app_to_full))
            val retryLabel = if (approvedImageJson == null) R.string.flow_recorder_retry_image_capture else R.string.flow_recorder_resume_crop
            button(if (pickingOcr) "Retry text capture" else service.getString(retryLabel)) { work { captureApprovedImage() } }
            button(service.getString(R.string.flow_recorder_cancel_capture)) {
                retryImage = false
                cropAfterGrant = null
                approvedImageJson = null
                reset(service.getString(R.string.flow_recorder_choose_a_target_again))
            }
            button(service.getString(R.string.flow_recorder_finish_review_graph)) { finish() }
            sizePanel()
            return
        }
        readingRequest?.takeIf { it === job && it.isActive }?.let { request ->
            label(if (branchEditor == null) "Reading your reply…" else "Reviewing your condition…")
            label("Using " + conversation?.model?.name)
            panel.addView(ProgressBar(service, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true })
            button("Cancel request", allowWhileBusy = true) {
                readingReply?.let { conversation?.restoreReply(it) }
                readingReply = null
                readingRequest = null
                request.cancel()
                job = null
                status = "Request cancelled. Your text is still here."
                render()
            }
            sizePanel()
            return
        }
        if (paused) {
            label(status)
            button("Resume review") {
                paused = false
                status = "Review the current step before continuing."
                render()
            }
            button("Review flow") { finish() }
            sizePanel()
            return
        }
        if (conversation?.switching == true) {
            conversation.showModels({ label(it) }) { text, action -> button(text, press = action) }
            sizePanel()
            return
        }
        formatChoice?.let { drawTargetFormats(it); sizePanel(); return }
        branchEditor?.let { drawBranch(it); sizePanel(); return }
        lesson?.let { drawLesson(it); sizePanel(); return }
        manualStep?.let { node ->
            label("Where should “${node.label}” go?" + if (node is LaunchAppNode) " Saving opens the app." else "")
            if (status.isNotBlank()) label(status)
            fun saveNode(replace: Boolean) {
                work {
                    if (node is LaunchAppNode) {
                        RecorderWindow.requireEligible(node.appPackageName)
                        val intent = checkNotNull(service.packageManager.getLaunchIntentForPackage(node.appPackageName))
                        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        RecorderWindow.awaitForeground(node.appPackageName)
                    }
                    if (plan != null) plan.acceptConfigured(node, replace) else {
                        appendReviewed(node)
                        if (node is LaunchAppNode) pkg = node.appPackageName
                        if (replace && !intermediate && message == null && stepIndex < targets.size) stepIndex++
                        intermediate = false
                    }
                    manualStep = null
                    clearSelection()
                    dismissedControls = emptySet()
                    configuredStepPending = true
                    status = service.getString(R.string.flow_recorder_node_saved_continue_when_the_app)
                }
            }
            button(service.getString(R.string.flow_recorder_insert_before_this_step)) { saveNode(false) }
            if (message == null && !intermediate) button(service.getString(R.string.flow_recorder_replace_this_step)) { saveNode(true) }
            button(service.getString(R.string.flow_recorder_choose_again)) { work { manualStep = chooseNativeNode() } }
            button(service.getString(R.string.flow_recorder_cancel)) { manualStep = null; render() }
            sizePanel()
            return
        }
        if (configuredStepPending) {
            label(status)
            button(service.getString(R.string.flow_recorder_continue_on_this_screen)) { work {
                configuredStepPending = false
                status = ""
                if (plan != null) plan.inspect() else if (assistant != null && stepIndex < targets.size) searchScreen()
            } }
            button(service.getString(R.string.flow_recorder_finish_review_graph)) { finish() }
            sizePanel()
            return
        }
        if (refreshOnReturn && entry == null && !rejecting && job == null) {
            refreshOnReturn = false
            if (selected != null || plan?.hasProposal == true) {
                followSelectionAfterScroll()
                return
            }
        }
        val complete = assistant != null && entry == null && !pending && (plan?.complete ?: (stepIndex >= targets.size))
        val finalElement = lastElement?.takeIf { complete || ((pending || plan?.pending == true) && it.id == lastSavedStep?.id) }
        if (complete && canAddDraft) {
            button("Add an unsent draft for $recipient") { entry = Entry.DRAFT; render() }
        }
        if (finalElement != null && !recoveryAdded) {
            val name = requireNotNull(finalElement.conditionTarget)
            offerCondition(name, suggestedRecovery, finalElement.id) { rule ->
                lastElement = onConditionChange(finalElement, rule)
                recoveryAdded = true
            }
        }
        if (assistant != null && plan == null && stepIndex in targets.indices)
            label(service.getString(R.string.flow_recorder_current_step, stepIndex + 1, targets.size, hint))
        if (status.isNotEmpty()) label(status)
        val scan = snapshot
        val chosen = selected
        fun moreOptions() {
            if (finalElement == null && entry == null && !searching && assistant != null && lastElement != null && lastSavedStep?.id == lastElement?.id && !recoveryAdded) {
                val source = requireNotNull(lastElement)
                button("Add condition to " + source.label) {
                    editCondition(requireNotNull(source.conditionTarget), suggestedRecovery, source.id) { rule ->
                        lastElement = onConditionChange(source, rule)
                        recoveryAdded = true
                        status = service.getString(R.string.flow_recorder_condition_saved)
                    }
                }
            }
            if (!complete && plan?.pending != true && assistant != null && !pending && !searching && entry == null) {
                button(service.getString(R.string.flow_recorder_choose_a_flow_builder_node)) { work {
                    val live = plan?.canPickElement ?: (hint.isNotBlank() && !sending)
                    val node = chooseNativeNode(live) ?: return@work
                    when {
                        live && node is ScreenMLNode && (plan?.canUseImage ?: (canCaptureImage && (message == null || typing || intermediate))) ->
                            formatChoice = FormatChoice(plan?.proposedControl ?: selected)
                        live && node is ScreenMLNode && plan != null -> plan.selectOnScreen()
                        live && node is ScreenMLNode -> selectElement(intermediate)
                        live && node is VisualTriggerNode -> requestImage(plan?.proposedControl ?: selected, null)
                        else -> manualStep = node
                    }
                } }
            }
        }
        if (plan != null) {
            plan.draw({ label(it) }, { title, action ->
                val item = button(title) { status = ""; work(action) }
                if (title == service.getString(R.string.flow_recorder_save_only)) saveOnly = item
            }, { title, action -> primary(title) { status = ""; work(action) } },
                { control, stamp -> imageButton(control, stamp, plan.prefersImage) },
                { primary("Show me") { chooseTarget() } },
                { title, save -> offerCondition(title, save = save) })
            val proposed = plan.proposedControl
            plan.proposedBounds?.let {
                if (proposed != null && plan.isTapProposal && directTapAllowed(proposed))
                    highlight(it) { work { status = ""; plan.tapHighlight(proposed) } }
                else highlight(it)
            }
            moreOptions()
            reviewChoices()
            finishTurn(complete)
            return
        }
        when {
            entry != null -> enterTarget(requireNotNull(entry))
            rejecting && chosen != null -> {
                label(service.getString(R.string.flow_recorder_what_would_you_like_to_change))
                button(service.getString(R.string.flow_recorder_wrong_control_look_again)) { reject(chosen) }
                if (searchField || typing) editTextButton()
                button(service.getString(R.string.flow_recorder_try_again_on_this_screen)) { dismissedControls = emptySet(); findWithModel() }
                button(service.getString(R.string.flow_recorder_show_me_where_it_is)) { chooseTarget() }
                if (message == null && !intermediate) button(service.getString(R.string.flow_recorder_skip_this_step)) { work {
                    clearSelection()
                    dismissedControls = emptySet()
                    stepIndex++
                    if (stepIndex < targets.size) searchScreen() else status = service.getString(R.string.flow_recorder_step_skipped_review_the_remaining_flow)
                } }
                button(service.getString(R.string.flow_recorder_go_back)) { rejecting = false; render() }
                button(service.getString(R.string.flow_recorder_stop_and_review)) { finish() }
                sizePanel()
                return
            }
            searching -> {
                button(service.getString(R.string.flow_recorder_cancel_search), allowWhileBusy = true) {
                    reset(service.getString(R.string.flow_recorder_search_cancelled))
                }
                sizePanel()
                return
            }
            pending -> {
                val next = nextHint.orEmpty()
                saved?.let { approved ->
                    primary(when {
                        approved.first is VisualTriggerNode -> "Run image actions and find $next"
                        searchField -> service.getString(R.string.flow_recorder_submit_the_search_and_find_results)
                        typing -> "Enter the text and find $next"
                        else -> "Test this tap and find $next"
                    }) {
                        work { continueGuidance(approved) }
                    }
                }
                if (saved == null) pendingNode?.let { node ->
                    primary(service.getString(R.string.flow_recorder_retry_this_step_on_this_screen)) {
                        work { continueGuidance(node to RecorderWindow.stamp(pkg)) }
                    }
                }
                if (attempted) label(service.getString(R.string.flow_recorder_check_the_app_before_retrying_the))
                button(service.getString(R.string.flow_recorder_i_completed_this_step_continue)) { work { continueGuidance(null) } }
                button(service.getString(R.string.flow_recorder_replace_this_step)) { work { removePending(); searchScreen(waitForLaunch = true) } }
                button(service.getString(R.string.flow_recorder_remove_this_step)) { work { removePending(); status = service.getString(R.string.flow_recorder_step_removed_choose_another_target_or) } }
            }
            openChat != null && scan != null -> {
                val title = requireNotNull(openChat)
                val row = previewedRecipient?.takeIf { it.chatRowName.equals(title.label, true) }
                label(if (row != null) "Save the previously previewed chat tap for replay."
                    else "Continue from this chat. Replay must reach it before entering text.")
                primary(if (row != null) service.getString(R.string.flow_recorder_save_chat_step_and_continue) else service.getString(R.string.flow_recorder_yes_use_this_open_chat)) {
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
                button(service.getString(R.string.flow_recorder_choose_a_different_chat)) { chooseOnScreen() }
            }
            chosen != null && scan != null -> {
                var direct = false
                // A result title can contain the entire video description. Say it just once.
                val title = if (choosingRecipient) chosen.rowName ?: chosen.selector.title else chosen.selector.title
                if (title in status) label(detail(chosen, scan.stamp, includeName = false))
                else targetCard(title, detail(chosen, scan.stamp, includeName = false))
                if (assistant != null && (searchField || typing)) {
                    label(if (searchField) "Enter “${search?.query}” and submit?" else "Enter “$messageText” here?")
                }
                if (!previewTap) primary(if (assistant != null && !browse) "Yes, use this control" else service.getString(R.string.flow_recorder_tap)) {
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
                        primary(service.getString(R.string.flow_recorder_yes_open_this_chat)) { work { confirmRecipient(chosen, scan) } }
                    if (!unique) label(service.getString(R.string.flow_recorder_choose_a_control_with_a_unique))
                    else if (assistant == null) button(service.getString(R.string.flow_recorder_save_ui_element)) { work { saveSelector(chosen, scan) } }
                    else {
                        if (!choosingRecipient || intermediate) {
                            direct = message == null && !needsField && directTapAllowed(chosen)
                            if (direct) label("Tap the highlighted control?")
                            selectorActions(chosen, scan)
                        }
                        button(if (needsField) service.getString(R.string.flow_recorder_preview_text_entry) else service.getString(R.string.flow_recorder_ui_element_preview)) { selectorPreview(chosen, scan) }
                    }
                    if (assistant != null) {
                        button(service.getString(R.string.flow_recorder_no_change_this_step)) { rejecting = true; render() }
                        if (searchField || typing) editTextButton()
                    }
                    if (message == null || typing || intermediate) imageButton(chosen, scan.stamp, !unique)
                    if (unique && assistant != null && choosingRecipient && !intermediate)
                        offerCondition(target.title) { rule -> saveSelector(chosen, scan, rule) }
                }
                if (assistant != null) button(if (browse) service.getString(R.string.flow_recorder_reject_and_choose_another) else service.getString(R.string.flow_recorder_thats_not_it_look_again)) { reject(chosen) }
                else button(service.getString(R.string.flow_recorder_reject_and_choose_another)) { previewTap = false; selected = null; render() }
                if (direct) highlight(chosen.bounds) { approveAndContinue(chosen, scan, direct = true) }
                else highlight(chosen.bounds)
            }
            scan != null && (assistant == null || browse || matchingChoices != null) -> {
                matchingChoices.orEmpty().take(5).forEach { option ->
                    button(detail(option, scan.stamp)) { chooseTarget(match = option) }
                }
                if (assistant == null) button(service.getString(R.string.flow_recorder_open_screen_understanding)) { chooseOnScreen(intermediate) }
                else {
                    if (search?.rule != ResultRule.IMAGE || !searchResult) primary("Show me") { chooseTarget() }
                    button(service.getString(R.string.flow_recorder_select_in_screen_understanding)) { chooseOnScreen(intermediate) }
                }
                if (message == null || typing || intermediate) imageButton(null, scan.stamp, searchResult && search?.rule == ResultRule.IMAGE)
            }
            else -> {
                saved?.takeUnless { message != null && stepIndex >= targets.size }?.let { approved ->
                    val node = approved.first
                    val effect = when (node) {
                        is InputNode -> if (node.submitAfterInput) service.getString(R.string.flow_recorder_enter_text_and_submit_search) else service.getString(R.string.flow_recorder_enter_the_saved_text)
                        is VisualTriggerNode -> service.getString(R.string.flow_recorder_run_saved_image_actions)
                        else -> service.getString(R.string.flow_recorder_test_this_tap)
                    }
                    button(effect) { work { trySavedStep(approved) } }
                }
                if (assistant == null && attempted) pendingNode?.let { failed ->
                    label(service.getString(R.string.flow_recorder_check_the_app_before_retrying_the))
                    button(service.getString(R.string.flow_recorder_retry_this_step_on_this_screen)) {
                        work { trySavedStep(failed to RecorderWindow.stamp(pkg)) }
                    }
                    button(service.getString(R.string.flow_recorder_remove_this_step)) {
                        work { removePending(); status = service.getString(R.string.flow_recorder_step_removed_choose_another_target_or) }
                    }
                }
                if (entry == null && (assistant == null || ((message == null || typing) && hint.isNotBlank()))) imageButton(null, null)
            }
        }
        if (entry == null && !pending && !searching && assistant != null && hint.isNotBlank()) {
            if (chosen == null && (searchField || typing)) editTextButton()
            if ((choosingRecipient || typing) && !intermediate) button(if (choosingRecipient) service.getString(R.string.flow_recorder_enter_chat_name) else service.getString(R.string.flow_recorder_change_expected_chat_title)) {
                clearSelection(); entry = Entry.CHAT_NAME; render()
            }
            if (message == null && search == null && chosen == null && scan != null) button(service.getString(R.string.flow_recorder_describe_this_control_differently)) {
                clearSelection(); entry = Entry.TARGET; render()
            }
            if (!choosingRecipient || recipient.isNotEmpty()) button("Find $hint on this screen") {
                intermediate = false
                findWithModel()
            }
            if (!browse && matchingChoices == null) button(if (choosingRecipient) service.getString(R.string.flow_recorder_choose_a_visible_chat) else service.getString(R.string.flow_recorder_show_me_where_it_is)) { chooseTarget() }
            if (choosingRecipient && openChat == null) button(service.getString(R.string.flow_recorder_ive_opened_the_chat)) { inspectOpenChat() }
            if (!intermediate && (chosen == null || choosingRecipient)) button("Record a tap to reach $hint") { chooseOnScreen(asIntermediate = true) }
            if (intermediate && !pending) button("Return to $hint") {
                intermediate = false
                reset("Ready to find $hint.")
            }
        }
        if (entry == null && assistant != null && message == null && search == null && stepIndex == targets.size && !pending)
            button(service.getString(R.string.flow_recorder_find_another_control)) { entry = Entry.ADD_TARGET; render() }
        if (assistant == null && scan == null) button(service.getString(R.string.flow_recorder_open_screen_understanding)) { chooseOnScreen() }
        moreOptions()
        if (scan != null && !searching) button(service.getString(R.string.flow_recorder_cancel_selection)) { reset("") }
        reviewChoices()
        button(service.getString(R.string.flow_recorder_move_assistant)) {
            manuallyPlaced = true
            atTop = !atTop
            atRight = !atRight
            render()
        }
        if (conversation != null && entry == null) {
            if (!complete && primaryAction == null && chosen == null && !pending && hint.isNotBlank()) {
                if (choosingRecipient && recipient.isBlank()) primary("Choose a chat") { chooseOnScreen() }
                else primary("Show me") { chooseTarget() }
            }
            finishTurn(complete)
        } else sizePanel()
    }

    private fun turn(): ReplyContext {
        val guide = plan
        val complete = guide?.complete ?: (!pending && stepIndex >= targets.size)
        return ReplyContext(
            step = guide?.replyStep ?: when {
                complete -> "finished"
                pending -> "pending"
                choosingRecipient -> "recipient"
                typing -> "message"
                sending -> "send"
                searchField -> "search input"
                searchResult -> "search results"
                search != null -> "search"
                else -> "navigation"
            },
            completed = approvalCount, highlighted = guide?.hasProposal ?: (selected != null),
            rejected = guide?.rejectionCount ?: dismissedControls.size,
            choices = matchingChoices.orEmpty().size,
            canEditQuery = guide?.canEditQuery ?: (search != null && stepIndex <= 1 && !(pending && stepIndex == 1)),
            canEditText = guide?.canEditText ?: (typing && !pending),
            canAddDraft = complete && canAddDraft,
            // A saved search field may still be waiting for submission. Its result tap is still optional.
            canStopAfterSearch = search?.selectResult == true && (stepIndex in 0..1 || stepIndex == 2 && !pending),
            needsRecipient = choosingRecipient && !pending && selected == null && openChat == null,
            canAddCondition = conditionForTurn != null
        )
    }

    private fun finishTurn(complete: Boolean) {
        val ui = requireNotNull(conversation)
        if (complete) primary("Review flow") { finish() }
        if (confirmSave) {
            primaryAction = saveOnly?.takeUnless { sending } ?: button("Review step") { confirmSave = false; status = ""; render() }
        }
        val proposal = suggestedReply
        if (proposal != null) {
            primary(when (proposal.kind) {
                ReplyKind.PICK -> "Show me"
                ReplyKind.IMAGE -> "Select an image"
                ReplyKind.OCR -> "Select text (OCR)"
                ReplyKind.CONDITION -> "Describe a condition"
                ReplyKind.REJECT -> "Reject and look again"
                else -> "Check this screen"
            }) {
                suggestedReply = null
                applyReply(proposal)
            }
        }
        val pairedSave = saveOnly?.takeIf { primaryAction != null && it !== primaryAction &&
            !sending && proposal == null && !confirmSave && !complete && !pending &&
            (plan?.isTapProposal == true || selected != null && previewTap && !needsField) }
        val changeMatch = if (pairedSave != null && (plan?.canUseImage ?: canCaptureImage)) {
            val target = plan?.proposedControl ?: selected
            val change = button("Screen Understanding     ·     Change") {
                formatChoice = FormatChoice(target)
                render()
            }
            change.toolStyle()
            panel.removeView(change)
            panel.addView(change, panel.indexOfChild(primaryAction))
            change
        } else null
        ui.arrange(panel, primaryAction, undoCondition || undoStep, when {
            choosingRecipient && recipient.isBlank() -> "Which chat?"
            conditionForTurn != null && complete -> "If it’s missing…"
            else -> "Reply or correct this step…"
        }, paired = pairedSave, secondary = listOfNotNull(changeMatch, conditionButton?.takeIf { complete && proposal == null && !confirmSave })) {
            label("Using ${ui.model.name}")
            button("Switch assistant") { ui.startSwitch() }
            button("What can I say?") { respond("help") }
        }
        sizePanel()
    }

    private fun undoEdit() {
        if (job?.isActive == true || active !== this) return
        if (lesson != null && undoStep && !undoCondition) {
            work {
                removePending()
                lesson.clearStep()
                lesson.count--
                lesson.sourceKey = lesson.lastSourceKey
                lesson.lastStep = null
                status = "Removed the last step. Point to a new target when ready."
            }
            return
        }
        suggestedReply = null
        when {
            undoCondition -> work {
                onUndoCondition()
                undoCondition = false
                recoveryAdded = false
                status = "Removed the condition from the draft."
            }
            undoStep -> work {
                removePending()
                if (plan != null || message != null || configuredStepPending) {
                    // Return to the editor rather than guessing the old app, chat or plan cursor.
                    finish()
                } else {
                    stepIndex = beforeStep
                    intermediate = false
                    status = "Removed the last draft step. The app may still be on the next screen."
                }
            }
            else -> { status = "Nothing to undo here. You can review earlier steps in Flow Builder."; render() }
        }
    }

    private fun respond(value: String) {
        if (job?.isActive == true || active !== this) return
        val context = turn()
        suggestedReply = null
        confirmSave = false
        if (context.needsRecipient && context.choices > 0) {
            val names = matchingChoices.orEmpty().map { it.rowName ?: it.selector.title }
            ConversationReplies.recipientChoice(value, names)?.let { return applyReply(it) }
        }
        val parsed = ConversationReplies.local(value, context, search?.query)
        if (parsed.kind != ReplyKind.UNKNOWN) return applyReply(parsed)
        val choices = matchingChoices.orEmpty().filter {
            (it.rowName ?: it.selector.title).equals(value, true)
        }
        val scan = snapshot
        if (choices.size == 1 && scan != null) {
            chooseTarget(match = choices.single())
            return
        }
        if (value.equals("yes", true) || value.equals("ok", true)) {
            status = "Use the highlighted action to confirm what happens on this phone."
            render()
            return
        }
        if (value.length > 400 || message != null || pending || plan?.pending == true || context.step == "finished") {
            applyReply(RecorderReply(ReplyKind.HELP))
            return
        }
        work {
            val result = try {
                readRequest(value) { requireNotNull(assistant).suggestReply(value, context) }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Exception) {
                conversation?.restoreReply(value)
                status = when (failure) {
                    is RecorderReplyFailure, is PrivateRecorderInput -> requireNotNull(failure.message)
                    else -> "I couldn’t interpret that reply. Retry or switch assistants."
                }
                return@work
            }
            if (turn() != context) return@work
            if (result != ReplyKind.UNKNOWN) {
                suggestedReply = RecorderReply(result)
                status = "Did you mean this? You can correct me or use More."
            } else status = "I’m not sure what to change. Try “show me”, “use OCR”, “use an image” or “help”."
        }
    }

    private fun applyReply(reply: RecorderReply) {
        val guide = plan
        val context = turn()
        val item = selected
        val scan = snapshot
        val text = reply.value
        fun explain(message: String) { status = message; render() }
        fun inspect() {
            if (pending || guide?.pending == true || context.step == "finished")
                return explain("Review the saved step or undo it first.")
            if (guide != null) work { status = ""; guide.inspect() } else findWithModel(true)
        }
        when (reply.kind) {
            ReplyKind.FINISH -> finish()
            ReplyKind.UNDO -> undoEdit()
            ReplyKind.MORE -> conversation?.toggle()
            ReplyKind.MODEL -> conversation?.startSwitch()
            ReplyKind.PAUSE -> {
                paused = true
                explain("Paused. I haven’t taken another action. Your approved steps are still here.")
            }
            ReplyKind.RESUME -> explain(if (approvalCount == 0)
                "Which draft or task do you mean? Open a saved flow in Flow Builder or describe this step."
                else "Your current recording is open. Review this step to continue.")
            ReplyKind.CLARIFY -> explain(text)
            ReplyKind.CONFIRM_SAVE -> {
                confirmSave = true
                explain(if (saveOnly != null && !sending)
                    "Save only this flow step for replay, without tapping it now?"
                    else "What should I save? Review the step or use Stop to return to Flow Builder.")
            }
            ReplyKind.SAVE_ONLY -> if (saveOnly?.performClick() != true)
                explain("This step needs a selection or review before saving.")
            ReplyKind.RESCAN -> inspect()
            ReplyKind.REJECT -> when {
                guide?.hasProposal == true -> work { status = ""; guide.rejectSuggestion() }
                item != null -> reject(item)
                else -> explain("Point to the right control with “show me”.")
            }
            ReplyKind.PICK -> when {
                guide != null && guide.canPickElement && !guide.pending -> chooseTarget(reply.value == "element")
                guide == null && !pending && stepIndex < targets.size -> chooseTarget(reply.value == "element")
                else -> explain("Choose a target step first.")
            }
            ReplyKind.IMAGE -> when {
                guide?.canUseImage == true -> work { guide.pickImage(::requestImage) }
                guide == null && !pending && canCaptureImage && (message == null || typing || intermediate)
                    && stepIndex < targets.size -> work { requestImage(item, scan?.stamp) }
                else -> explain("An image can’t replace this step. Choose a target first.")
            }
            ReplyKind.OCR -> when {
                guide?.canUseImage == true -> work { guide.pickImage(::requestOcr) }
                guide == null && !pending && canCaptureImage && (message == null || typing || intermediate)
                    && stepIndex < targets.size -> work { requestOcr(item, scan?.stamp) }
                else -> explain("Choose a tap target before using Text (OCR).")
            }
            ReplyKind.SEARCH_ONLY -> {
                if (!context.canStopAfterSearch) return explain("Review the search in Flow Builder.")
                search = requireNotNull(search).copy(play = false, selectResult = false, rule = ResultRule.ANY)
                targets.clear()
                targets.addAll(requireNotNull(search).targets)
                if (stepIndex >= targets.size) {
                    clearSelection()
                    intermediate = false
                    dismissedControls = emptySet()
                }
                explain("The flow will stop after the search.")
            }
            ReplyKind.ADD_DRAFT -> {
                if (!context.canAddDraft) return explain("Choose a chat before adding a draft.")
                messageText = text
                targets.add("message input")
                if (pendingNode != null) {
                    stepIndex--
                    pending = true
                    explain("Open the saved chat before entering the draft.")
                } else findWithModel(true)
            }
            ReplyKind.EDIT_QUERY, ReplyKind.EDIT_TEXT -> {
                val query = reply.kind == ReplyKind.EDIT_QUERY
                val limit = if (query) 200 else 2000
                if (text.isBlank() || text.length > limit) return explain("Enter 1–$limit characters.")
                if (guide != null) guide.revise(text)
                else if (query) {
                    search = requireNotNull(search).copy(query = text)
                    targets.clear()
                    targets.addAll(requireNotNull(search).targets)
                } else messageText = text
                explain("Updated the ${if (query) "query" else "message"}. Review it before continuing.")
            }
            ReplyKind.RECIPIENT -> {
                if (text.isBlank() || text.length > 120) return explain("Enter the visible chat name.")
                recipient = text
                previewedRecipient = null
                dismissedControls = emptySet()
                findWithModel(true)
            }
            ReplyKind.TARGET -> {
                if (guide != null || message != null || search != null || pending || text.length !in 1..120)
                    return explain("Use More to change this step in Flow Builder.")
                if (stepIndex == targets.size) {
                    targets.add(text)
                    if (pendingNode != null) {
                        stepIndex--
                        pending = true
                        return explain("Complete the saved step before looking for $text.")
                    }
                } else targets[stepIndex] = text
                dismissedControls = emptySet()
                findWithModel(true)
            }
            ReplyKind.CHOOSE -> {
                val choice = text.toIntOrNull()?.takeIf { it > 0 }?.let { matchingChoices?.getOrNull(it - 1) }
                if (context.choices == 0) explain("Which list do you mean? There are no choices on this step.")
                else if (choice == null || scan == null) {
                    val count = if (context.choices == 1) "only one match" else "${context.choices} matches"
                    explain("Option $text isn’t available. I found $count. Choose a visible match or say “show me”.")
                }
                else chooseTarget(match = choice)
            }
            ReplyKind.SKIP -> {
                if (message != null || guide != null || pending || search != null || stepIndex >= targets.size)
                    return explain("Review this sequence in Flow Builder before removing a step.")
                clearSelection()
                dismissedControls = emptySet()
                stepIndex++
                if (stepIndex < targets.size) findWithModel() else explain("Skipped the step.")
            }
            ReplyKind.CONDITION -> {
                val editor = conditionForTurn?.invoke()
                    ?: return explain("Select a target before describing its condition.")
                branchEditor = editor
                editor.writing = true
                editor.description = text
                status = ""
                if (text.isEmpty()) render() else work { interpretCondition(editor, text, direct = true) }
            }
            ReplyKind.HELP, ReplyKind.UNKNOWN -> explain(buildString {
                append("Try “show me”, “use OCR” or “use an image”.")
                if (context.highlighted) append(" Say “wrong one” to look again.")
                if (context.canEditQuery) append(" Say “search for …” to change the query.")
                if (context.canEditText) append(" Say “type …” to change the text.")
                if (context.canAddDraft) append(" Quote your draft, for example “type ‘Hello’ and leave it there”.")
                if (context.canAddCondition) append(" Say “if missing, open Notes”.")
                append(" More has all the controls.")
            })
        }
    }

    private fun chooseMatch(option: RecorderControl, scan: RecorderSnapshot) = work {
        val fresh = RecorderWindow.reviewedScan(pkg, scan.stamp, recipient.takeIf { typing || sending })
        val found = fresh.matchingControls(selectorFor(option)).singleOrNull()
        checkNotNull(found) { "That match changed or is ambiguous. Try an image." }
        snapshot = fresh
        if (choosingRecipient) proposeRecipient(found) else {
            selected = found
            status = ""
            previewTap = true
        }
        userIdentified = true
    }

    private fun reject(control: RecorderControl) {
        dismissedControls = dismissedControls + control.selector
        if (search != null && stepIndex == 0) intermediate = false
        rejecting = false
        if (searchResult && snapshot != null) {
            // Keep the other displayed choices. Choosing one still revalidates its identity.
            val alternatives = matchingChoices.orEmpty().filter { it.selector !in dismissedControls }
            if (alternatives.isNotEmpty()) {
                selected = null
                matchingChoices = alternatives
                previewTap = false
                userIdentified = false
                removeHighlight()
                status = "Which other result should the flow open?"
                render()
                return
            }
        }
        findWithModel()
    }

    private fun editTextButton() = button(if (searchField) service.getString(R.string.flow_recorder_edit_query) else service.getString(R.string.flow_recorder_edit_message)) {
        rejecting = false
        entry = if (searchField) Entry.QUERY else Entry.MESSAGE
        render()
    }

    private fun usableDisplay(): Rect {
        val area = Rect(0, 0, geometry.first, geometry.second)
        if (android.os.Build.VERSION.SDK_INT < 30) return area
        val metrics = wm.currentWindowMetrics
        area.set(metrics.bounds)
        val bars = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        area.set(area.left + bars.left, area.top + bars.top, area.right - bars.right, area.bottom - bars.bottom)
        val ime = maxOf(reservedImeHeight, dock.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0,
            metrics.windowInsets.getInsets(WindowInsets.Type.ime()).bottom)
        area.bottom = minOf(area.bottom, metrics.bounds.bottom - ime)
        // Non-focusable accessibility overlays do not always receive the app keyboard's insets.
        service.windows.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY &&
            it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let {
            val keyboard = Rect().also(it::getBoundsInScreen)
            // IMEs may leave side margins or a gap above the gesture bar.
            if (keyboard.width() > 0 && keyboard.height() > 0 && keyboard.top > area.top &&
                keyboard.top < area.bottom && keyboard.right > area.left && keyboard.left < area.right)
                area.bottom = keyboard.top
        }
        return area
    }

    private fun updateHeader(compact: Boolean) {
        val target = lesson?.target?.name ?: plan?.proposedControl?.selector?.title ?: selected?.selector?.title
        val searchingNow = searching || readingRequest != null || job?.isActive == true
        val matched = !target.isNullOrBlank() && !rejecting && !refreshOnReturn && !confirmingEnd
        orb.show(when {
            searchingNow -> TraceExpression.SEARCHING
            matched -> TraceExpression.FOUND
            else -> TraceExpression.READY
        })
        if (savedSignal && dock.visibility == View.VISIBLE) {
            savedSignal = false
            orb.saved()
        }
        titles.visibility = if (compact) View.GONE else View.VISIBLE
        subCue.visibility = if (collapsed && !compact) View.VISIBLE else View.GONE
        if (collapsed && !compact) {
            cue.text = when {
                searchingNow -> if (launchVerified) "Looking for a match…" else "Opening the app…"
                matched -> "I found $target"
                lesson != null -> "Ready when you are"
                else -> "Review the next step"
            }
            subCue.text = when {
                searchingNow -> "Tap to see progress."
                matched -> "Tap to check the match."
                lesson != null -> "Open an app and tap to show me."
                else -> "Tap to open the assistant."
            }
            if (!searchingNow && cueTimer == null) {
                val accessibility = service.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                val timeout = accessibility.getRecommendedTimeoutMillis(5500,
                    android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or
                        android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS)
                cueTimer = scope.launch {
                    delay(timeout.toLong())
                    if (collapsed && dock.isAttachedToWindow) {
                        welcomed = true
                        sizePanel(resetScroll = false)
                    }
                }
            }
        } else {
            cueTimer?.cancel()
            cueTimer = null
            cue.text = when {
                confirmingEnd -> "End recording?"
                conversation?.switching == true -> "Switch assistant"
                conversation?.showingTools == true -> "More actions"
                branchEditor != null -> "Condition"
                lesson?.routeQuestion == true -> "Review start"
                conversation?.editing == true -> "Correction"
                lesson != null && lesson.count > 0 && lesson.target == null -> "Step saved"
                else -> "Trace"
            }
        }
        orb.contentDescription = if (collapsed) service.getString(R.string.flow_recorder_show_assistant_controls)
            else service.getString(R.string.flow_recorder_minimize_assistant)
        val inset = if (compact) 0 else if (collapsed) dp(9) else dp(6)
        header.setPadding(inset, if (collapsed) inset else dp(2), inset, if (collapsed) inset else dp(2))
        val iconInset = if (collapsed) 0 else dp(8)
        orb.setPadding(iconInset, iconInset, iconInset, iconInset)
        dock.background = when {
            compact -> null
            collapsed -> cueSurface
            else -> panelSurface
        }
        conversation?.let { controls ->
            val showTools = !collapsed && controls.hasTools && !confirmingEnd
            controls.stopButton.visibility = if (collapsed || confirmingEnd) View.GONE else View.VISIBLE
            controls.more.visibility = if (showTools) View.VISIBLE else View.GONE
            controls.undoButton.visibility = if (showTools && branchEditor == null && (undoStep || undoCondition))
                View.VISIBLE else View.GONE
            retrySearch.isEnabled = !collapsed && canRescan()
            retrySearch.visibility = if (retrySearch.isEnabled) View.VISIBLE else View.GONE
            // Keep the full touch targets on compact phones, even with undo and retry together.
            val icons = listOf(retrySearch, controls.undoButton, controls.more, controls.stopButton).count { it.visibility == View.VISIBLE }
            cue.visibility = if (!collapsed && (dock.layoutParams as WindowManager.LayoutParams).width < dp(130 + icons * 48))
                View.GONE else View.VISIBLE
        }
    }

    private fun sizePanel(resetScroll: Boolean = true) {
        val size = dock.layoutParams as WindowManager.LayoutParams
        val safe = usableDisplay()
        if (safe.isEmpty) return
        val available = RecorderLayout(safe, fold, service.resources.displayMetrics.density).panes
        val panes = available.filter { it.width() >= dp(280) }.ifEmpty { available }
        val focus = lesson?.target?.control?.bounds ?: lesson?.target?.text?.bounds ?: plan?.proposedBounds
            ?: selected?.bounds ?: savedBounds
        val area = Rect(when {
            panes.size == 1 -> panes.first()
            manuallyPlaced -> if (fold.height() > fold.width()) {
                if (atRight) panes.last() else panes.first()
            } else if (atTop) panes.first() else panes.last()
            focus != null && Rect.intersects(panes.last(), focus) -> panes.first()
            else -> panes.last()
        })
        val before = WindowManager.LayoutParams().also { it.copyFrom(size) }
        if (area.width() > dp(280) && area.height() > dp(150)) area.inset(dp(12), dp(12))
        val compact = collapsed && welcomed
        size.width = minOf(dp(when { compact -> 56; collapsed -> 296; else -> 394 }), area.width())
        scroll.visibility = if (collapsed) View.GONE else View.VISIBLE
        divider.visibility = if (collapsed) View.GONE else View.VISIBLE
        updateHeader(compact)
        val wantsInput = !confirmingEnd && (entry != null || conversation?.editing == true || branchEditor?.writing == true || branchEditor?.pickingLimit == true)
        size.flags = if (wantsInput && !collapsed && conversation?.switching != true) size.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else size.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val measureWidth = View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY)
        header.measure(measureWidth, View.MeasureSpec.UNSPECIFIED)
        panel.measure(measureWidth, View.MeasureSpec.UNSPECIFIED)
        val headerHeight = header.measuredHeight + if (collapsed) 0 else dp(1)
        val target = (lesson?.target?.control?.bounds ?: lesson?.target?.text?.bounds ?: plan?.proposedBounds
            ?: selected?.bounds ?: savedBounds)?.let { Rect(it).apply { inset(-dp(8), -dp(8)) } }
        val appField = (lesson?.target?.control ?: plan?.proposedControl ?: selected)?.isTextField == true
        // The keyboard already reduced the usable area. Halving it again can cut through
        // the reply row even when the entire review fits between the field and keyboard.
        val availableBody = (area.height() - headerHeight).coerceAtLeast(0)
        val bodyRoom = when {
            wantsInput || panes.size > 1 || area.height() < dp(500) -> minOf(availableBody, dp(460))
            appField && target != null -> {
                val besideField = maxOf(target.top - area.top, area.bottom - target.bottom) - headerHeight
                minOf(availableBody, dp(396), besideField.coerceAtLeast(dp(172)))
            }
            else -> minOf(dp(396), maxOf(area.height() / 2, dp(172)))
        }
        size.height = minOf(area.height(), headerHeight +
            if (collapsed) 0 else minOf(panel.measuredHeight, bodyRoom))
        var placement = placeAssistant(area, size.width, size.height, target, atTop, atRight)
        // An app-owned IME may start moving before Android notifies the accessibility
        // overlay. Place the review next to a top input before the first keyboard frame.
        if (appField && !collapsed && !manuallyPlaced && target != null &&
            target.bottom in area.top..placement.top && target.top - area.top < size.height) {
            placement.offsetTo(placement.left, target.bottom)
        }
        if (collapsed && target != null && Rect.intersects(placement, target)) {
            size.width = minOf(dp(56), area.width())
            size.height = minOf(dp(56), area.height())
            titles.visibility = View.GONE
            header.setPadding(0, 0, 0, 0)
            dock.background = null
            placement = placeAssistant(area, size.width, size.height, target, atTop, atRight)
        }
        if (panes.size == 1) {
            atTop = placement.top == area.top
            atRight = placement.right == area.right
        }
        if (!manuallyPlaced && !compact) {
            val centered = Rect(placement)
            if (panes.size > 1 || safe.width() < dp(500)) centered.offsetTo(area.centerX() - size.width / 2, centered.top)
            if (panes.size > 1) centered.offsetTo(centered.left, area.centerY() - size.height / 2)
            if (target == null || !Rect.intersects(centered, target)) placement = centered
        }
        size.gravity = Gravity.TOP or Gravity.LEFT
        size.x = placement.left
        size.y = placement.top
        if (before.copyFrom(size) != 0) wm.updateViewLayout(dock, size)
        syncHighlight()
        val key = listOf(stepIndex, pending, branchEditor?.request, branchEditor?.writing, entry, selected?.selector,
            rejecting, previewTap, manualStep?.id, status, (panel.getChildAt(0) as? TextView)?.text?.toString())
        if (resetScroll && lastScrollKey != key) scroll.scrollTo(0, 0)
        lastScrollKey = key
    }

    private suspend fun chooseNativeNode(liveTarget: Boolean = false): FlowNode? {
        restoreRequested = false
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

    private fun offerCondition(title: String, suggested: MissingTargetAction = MissingTargetAction.SWIPE_UP,
                               sourceId: String? = null, save: suspend (AssistedBranch) -> Unit) {
        conditionForTurn = { BranchEditor(title, sourceId, suggested, save) }
        conditionButton = button(service.getString(R.string.flow_recorder_add_condition)) { editCondition(title, suggested, sourceId, save) }
    }

    private suspend fun interpretCondition(editor: BranchEditor, value: String, direct: Boolean = false) {
        editor.retryReview = false
        val request = try {
            if (assistant == null) RecorderAssistant { _, _ ->
                error("Choose an example or connect an assistant to interpret this condition.")
            }.interpretBranch(value) else readRequest { assistant.interpretBranch(value) }
        } catch (missing: MissingSwipeDirection) {
            editor.direction = missing
            return
        }
        if (request.tapWhenFound && editor.sourceId != null) {
            request.checkSource(requireNotNull(lastElement?.takeIf { it.id == editor.sourceId }) {
                "The target changed. Choose the step again."
            })
        }
        editor.localRule = BranchDescription.common(value) == request
        proposeBranch(editor, request)
        // Direct, unambiguous edits to a previously approved step are reversible.
        // New targets, model proposals and ambiguous destinations still need review.
        val destination = editor.proposed ?: return
        val exactApp = destination is LaunchAppNode && (destination.appPackageName == request.argument ||
            destination.label.removePrefix("Open ").equals(request.argument, true))
        if (editor.localRule && editor.sourceId != null && !request.needsRetryCount &&
            !request.tapWhenFound && (request.intervalSeconds != null || (direct && exactApp))) {
            applyCondition(editor, request)
        }
    }

    private suspend fun applyCondition(editor: BranchEditor, request: BranchDescription) {
        check(branchEditor === editor)
        val proposed = requireNotNull(editor.proposed)
        if (proposed is LaunchAppNode) RecorderWindow.requireEligible(proposed.appPackageName)
        editor.save(request.toBranch(proposed, editor.nextStep))
        savedSignal = true
        undoCondition = editor.sourceId != null
        branchEditor = null
        status = service.getString(R.string.flow_recorder_condition_saved) + " " + request.describe(proposed)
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
                val apps = com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps(service, assisted = true)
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
        editor.enteringCount = false
        editor.pickingLimit = request.needsRetryCount
        editor.limit = request.attempts?.toString().orEmpty()
        editor.options = nodes
        editor.proposed = nodes.singleOrNull()
        editor.writing = false
        status = ""
    }

    private fun drawBranch(editor: BranchEditor) {
        if (status.isNotEmpty() && !editor.writing) label(status)
        val request = editor.request
        val proposed = editor.proposed
        var submit: Button? = null
        var shortcut: Button? = null
        var back: Button? = null
        when {
            editor.direction != null -> {
                val missing = requireNotNull(editor.direction)
                label(requireNotNull(missing.message))
                for (direction in listOf("up", "down", "left", "right")) {
                    button("Swipe $direction") {
                        work {
                            editor.direction = null
                            editor.localRule = true
                            proposeBranch(editor, missing.choose(direction))
                        }
                    }
                }
                button("Edit condition") { editor.direction = null; render() }
            }
            request != null && editor.pickingLimit -> {
                if (request.whenResult == BranchWhen.MISSING) {
                    val name = editor.title.takeIf { it.length in 1..32 } ?: "the target"
                    label("If $name is missing").apply {
                        copyStyle(progress = true)
                        isAllCaps = true
                    }
                }
                label("How many times should I retry?")
                if (request.needsRetryCount) {
                    val seconds = requireNotNull(request.intervalSeconds)
                    val interval = if (seconds == 1) "every second" else "every $seconds seconds"
                    label(if (request.action == "SWIPE") "I’ll swipe ${request.argument} $interval and check after each swipe."
                        else "I’ll check again $interval.")
                }
                if (request.needsRetryCount && !editor.enteringCount) {
                    formatOption("Until found or stopped", "Stop as soon as the target appears.", R.drawable.flow_infinity) {
                        val answered = request.withRetries(null)
                        editor.request = answered
                        editor.pickingLimit = false
                        if (editor.sourceId != null && editor.localRule && !answered.tapWhenFound) work { applyCondition(editor, answered) }
                        else render()
                    }
                    formatOption("Set a limit", "Enter a number of retries.", R.drawable.ic_edit) {
                        editor.enteringCount = true
                        render()
                    }
                    button("Edit condition") {
                        editor.request = null
                        editor.proposed = null
                        editor.options = emptyList()
                        editor.pickingLimit = false
                        editor.writing = true
                        render()
                    }.toolStyle()
                    return
                }
                val input = EditText(service).apply {
                    setSingleLine()
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    hint = "Enter a number"
                    setText(editor.limit)
                    setSelection(text.length)
                    doAfterTextChanged { editor.limit = it?.toString().orEmpty() }
                    inputStyle()
                }
                input.background = null
                val answerRow = LinearLayout(service).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setAddStatesFromChildren(true)
                    background = inputBackground()
                }
                answerRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                panel.addView(answerRow, answerRow.rowParams())
                val retryError = label("Enter a positive number or choose unlimited retries.").apply {
                    visibility = View.GONE
                    setTextColor(RecorderViews.palette(service).bad)
                }
                input.doAfterTextChanged {
                    if (retryError.visibility == View.VISIBLE) {
                        retryError.visibility = View.GONE
                        sizePanel(resetScroll = false)
                    }
                }
                val keyboard = service.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                input.showRecorderKeyboard { editor.pickingLimit && !collapsed }
                fun applyRetries(count: Int?) {
                    val answered = request.withRetries(count)
                    keyboard.hideSoftInputFromWindow(input.windowToken, 0)
                    editor.request = answered
                    editor.pickingLimit = false
                    if (editor.sourceId != null && editor.localRule && !answered.tapWhenFound) work { applyCondition(editor, answered) }
                    else render()
                }
                fun answer() {
                    when (editor.limit.trim().lowercase()) {
                        "cancel", "cancel condition", "never mind" -> {
                            keyboard.hideSoftInputFromWindow(input.windowToken, 0)
                            branchEditor = null
                            status = "No change to the draft."
                            render()
                            return
                        }
                        "stop", "stop recording" -> { finish(); return }
                        "switch model", "switch assistant" -> {
                            editor.limit = ""
                            keyboard.hideSoftInputFromWindow(input.windowToken, 0)
                            conversation?.startSwitch()
                            return
                        }
                    }
                    val count = when (val reply = RetryReply.parse(editor.limit)) {
                        RetryReply.Invalid -> {
                            retryError.visibility = View.VISIBLE
                            sizePanel(resetScroll = false)
                            return
                        }
                        is RetryReply.Interval -> {
                            if (request.backAfterLimit) {
                                retryError.text = "Edit the condition to change this interval."
                                retryError.visibility = View.VISIBLE
                                sizePanel(resetScroll = false)
                            } else {
                                work { proposeBranch(editor, request.withInterval(reply.seconds)) }
                            }
                            return
                        }
                        is RetryReply.Count -> reply.count
                        RetryReply.Unlimited -> null
                    }
                    applyRetries(count)
                }
                val apply = button(if (editor.sourceId != null && editor.localRule) "Apply"
                    else "Review") { answer() }
                panel.removeView(apply)
                answerRow.addView(apply, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
                submit = apply
                if (request.needsRetryCount) {
                    shortcut = button("Until found or stopped") { applyRetries(null) }.apply { endIcon(R.drawable.flow_infinity) }
                }
                input.setOnEditorActionListener { _, action, _ ->
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND && apply.performClick()
                }
                back = button(if (request.needsRetryCount) "Back to retry options" else service.getString(R.string.flow_recorder_back)) {
                    editor.enteringCount = false
                    editor.pickingLimit = request.needsRetryCount
                    keyboard.hideSoftInputFromWindow(input.windowToken, 0)
                    render()
                }.apply { toolStyle() }
            }
            proposed != null && request != null -> {
                label(request.describe(proposed))
                submit = button(service.getString(R.string.flow_recorder_yes_save_condition)) { work { applyCondition(editor, request) } }
                if (!editor.alternatives && request.whenResult == BranchWhen.MISSING && request.action in setOf("WAIT", "SWIPE")) {
                    button("Adjust retries") { editor.alternatives = true; render() }
                } else if (editor.alternatives) {
                    if (request.backAfterLimit) {
                        for (direction in listOf("up", "down", "left", "right") - request.argument) {
                            button("Change to swipe $direction") { work { proposeBranch(editor, request.copy(argument = direction)) } }
                        }
                    } else if (request.whenResult == BranchWhen.MISSING && request.action in setOf("WAIT", "SWIPE")) {
                        fun chooseRetry(count: Int?) {
                            editor.request = request.withRetries(count)
                            render()
                        }
                        if (request.intervalSeconds == null)
                            button(service.getString(R.string.flow_recorder_perform_once_without_rechecking)) { chooseRetry(0) }
                        button(service.getString(R.string.flow_recorder_retry_once)) { chooseRetry(1) }
                        button(service.getString(R.string.flow_recorder_set_a_retry_count)) {
                            editor.limit = request.attempts?.toString().orEmpty()
                            editor.pickingLimit = true
                            render()
                        }
                        button(service.getString(R.string.flow_recorder_retry_until_found_or_stopped)) { chooseRetry(null) }
                    }
                }
                button(service.getString(R.string.flow_recorder_change_condition)) {
                    editor.request = null
                    editor.proposed = null
                    editor.options = emptyList()
                    editor.writing = true
                    editor.alternatives = false
                    render()
                }
            }
            editor.options.isNotEmpty() -> {
                label(service.getString(R.string.flow_recorder_which_destination_did_you_mean))
                editor.options.forEach { node ->
                    button(node.label + if (node is LaunchAppNode) " (" + node.appPackageName + ")" else "") {
                        editor.proposed = node; render()
                    }
                }
            }
            editor.writing && !editor.examples -> {
                label(service.getString(R.string.flow_recorder_what_should_happen_and_when))
                conversation?.takeIf { assistant != null }?.model?.takeIf { it.endpoint.isNotBlank() }?.let {
                    label("Review may send this description to ${it.name}.")
                }
                val input = EditText(service).apply {
                    hint = service.getString(R.string.flow_recorder_if_the_image_is_missing_open)
                    setText(editor.description)
                    setSelection(text.length)
                    inputStyle()
                    minLines = 2
                    maxLines = 4
                }
                panel.addView(input)
                val feedback = label(status).apply {
                    setTextColor(RecorderViews.palette(service).bad)
                    visibility = if (status.isBlank()) View.GONE else View.VISIBLE
                }
                input.doAfterTextChanged {
                    editor.description = it?.toString().orEmpty()
                    if (feedback.visibility == View.VISIBLE) {
                        status = ""
                        feedback.visibility = View.GONE
                        sizePanel(resetScroll = false)
                    }
                }
                if (status.isBlank()) input.post { if (input.isAttachedToWindow) input.requestFocus() }
                submit = button(if (editor.retryReview) "Retry review" else service.getString(R.string.flow_recorder_review_condition)) {
                    val value = input.text.toString().trim()
                    if (value.isBlank()) input.error = service.getString(R.string.flow_recorder_describe_a_condition) else {
                        editor.description = value
                        status = ""
                        input.isEnabled = false
                        submit?.text = "Reviewing…"
                        service.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
                        work { interpretCondition(editor, value) }
                    }
                }
                shortcut = button("Examples and nodes") { editor.writing = false; editor.examples = true; render() }
                    .apply { toolStyle() }
            }
            else -> {
                label("What should happen if “${editor.title}” is missing?")
                button(service.getString(R.string.flow_recorder_wait_once_1_second)) { work {
                    proposeBranch(editor, BranchDescription(BranchWhen.MISSING, "WAIT", "1"))
                } }
                for (action in MissingTargetAction.entries.sortedBy { it != editor.suggested }) {
                    val wait = action == MissingTargetAction.WAIT
                    button(if (wait) "Wait and check again" else "Scroll down (swipe up) and check again") { work {
                        proposeBranch(editor, BranchDescription(BranchWhen.MISSING, if (wait) "WAIT" else "SWIPE", if (wait) "1" else "up", recheck = true, attempts = 1))
                    } }
                }
                button(service.getString(R.string.flow_recorder_choose_a_destination_node)) { work { proposeBranch(editor, BranchDescription(BranchWhen.MISSING, "CHOOSE_NODE")) } }
                button(service.getString(R.string.flow_recorder_describe_another_condition)) { editor.writing = true; editor.examples = false; render() }
            }
        }
        if (conversation != null && assistant != null) {
            val switch = button("Switch assistant") { conversation.startSwitch() }
            if (editor.retryReview) shortcut = switch
        }
        button(service.getString(R.string.flow_recorder_cancel)) { branchEditor = null; status = ""; render() }
        if (!editor.alternatives) submit?.let { conversation?.arrangeEditor(panel, it, shortcut, back) }
    }

    private fun location(control: RecorderControl, stamp: WindowStamp): String {
        val b = control.bounds
        return when ((3 * (b.centerY() - stamp.bounds.top) / stamp.bounds.height()).coerceIn(0,2)) {
            0 -> "top"; 1 -> "middle"; else -> "bottom"
        }
    }

    private fun detail(control: RecorderControl, stamp: WindowStamp, includeName: Boolean = true): String {
        val name = if (choosingRecipient) control.rowName ?: control.selector.title else control.selector.title
        return listOfNotNull(name.takeIf { includeName }, control.selector.role.substringAfterLast('.'), location(control, stamp),
            control.selector.parentId?.substringAfterLast('/')).joinToString(" · ")
    }

    private fun selectorPreview(control: RecorderControl, scan: RecorderSnapshot) {
        status = ""
        conversation?.resetHeader()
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
            sending -> "Save Send for “$messageText” in the chat with $recipient. The flow sends it when you press Run."
            else -> "Tap one UI element in $pkg"
        })
        targetCard(s.title, "Screen Understanding · " + appName(pkg))
        if (needsField && assistant != null) editTextButton()
        if (assistant != null && !choosingRecipient && !searchResult && !intermediate && s.identifiable && (browse || userIdentified)) {
            val targetName = hint
            panel.addView(CheckBox(service).apply {
                text = "Remember this control for $targetName on this device"
                setTextColor(RecorderViews.palette(service).ink)
                isChecked = rememberControl
                setOnCheckedChangeListener { _, checked -> rememberControl = checked }
            })
        }
        selectorActions(control, scan)
        if (previewedRecipient != null) button(service.getString(R.string.flow_recorder_ive_opened_the_chat)) { inspectOpenChat() }
        if (assistant != null) button(service.getString(R.string.flow_recorder_thats_not_it_look_again)) {
            dismissedControls = dismissedControls + control.selector
            if (search != null && stepIndex == 0) intermediate = false
            findWithModel()
        }
        button(service.getString(R.string.flow_recorder_cancel)) { reset("") }
        sizePanel()
    }

    private fun approveAndContinue(control: RecorderControl, scan: RecorderSnapshot, direct: Boolean = false) {
        val continueNow = nextHint != null
        work {
            saveSelector(control, scan, direct = direct)
            if (continueNow) continueGuidance(requireNotNull(saved)) else trySavedStep(requireNotNull(saved))
        }
    }

    private fun selectorActions(control: RecorderControl, scan: RecorderSnapshot) {
        suspend fun save() = saveSelector(control, scan)
        if (assistant != null && nextHint != null && !sending) {
            primary(if (searchField) service.getString(R.string.flow_recorder_save_search_and_find_results) else if (typing) service.getString(R.string.flow_recorder_save_enter_the_text_and_continue) else service.getString(R.string.flow_recorder_save_tap_and_continue)) {
                approveAndContinue(control, scan)
            }
        }
        if (assistant != null && nextHint == null && !sending && !choosingRecipient) {
            primary(if (searchField) service.getString(R.string.flow_recorder_save_and_submit_search) else if (typing) service.getString(R.string.flow_recorder_save_and_enter_text) else service.getString(R.string.flow_recorder_save_and_tap)) {
                approveAndContinue(control, scan)
            }
        }
        saveOnly = button(if (sending) service.getString(R.string.flow_recorder_save_send_for_replay) else service.getString(R.string.flow_recorder_save_only)) {
            work {
                save()
            }
        }
        if (sending) {
            val schedule = when (message?.count) {
                null, 1 -> "once"
                0 -> "every ${message.intervalMs} ms until stopped"
                else -> "${message.count} times, ${message.intervalMs} ms apart"
            }
            label("On replay, send “$messageText” to $recipient $schedule. Saving won’t send it now.")
            primaryAction = saveOnly
        }
        if (!needsField && !sending) offerCondition(selectorFor(control).title) { rule -> saveSelector(control, scan, rule) }
    }

    private suspend fun saveSelector(control: RecorderControl, scan: RecorderSnapshot, condition: AssistedBranch? = null,
                                     direct: Boolean = false) {
        val s = selectorFor(control)
        val expected = if (condition == null) scan.stamp else snapshot?.stamp ?: scan.stamp
        val fresh = RecorderWindow.reviewedScan(pkg, expected, recipient.takeIf { typing || sending }, discoverChat = typing)
        if (searchResult) check(requireNotNull(search).eligibleResult(s)) {
            "Select a result on the page, away from the search bar."
        }
        check(if (needsField) fresh.field(s) != null else fresh.matchingControls(s).singleOrNull()?.let {
            !direct || it.bounds == control.bounds
        } == true) {
            "The selected control changed. Scan again."
        }
        repairStep?.recordedMessage?.let { original ->
            val chat = RecorderWindow.scan(pkg, expected, original.title.label)
            check(chat.titles.count { it == original.title } == 1) { "Open the original chat to repair this step." }
            if (original.send) check(s.sendControl() != SendControl.INCOMING) { "Choose an outgoing Send control." }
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
        val node = if (searchField) InputNode(label = service.getString(R.string.flow_recorder_enter_and_submit_search), recordedField = s,
            inputSource = InputSource.Static(requireNotNull(search).query), submitAfterInput = true)
        else ScreenMLNode(label = when {
            searchResult -> if (search?.play == true) "Play selected result" else "Open selected result"
            s.chatRowName != null -> "Open chat"
            typing -> "Enter message"
            sending -> "Send message"
            else -> "Tap " + s.title
        },
            mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = s, recordedMessage = guarded,
            recordedSearchResult = searchResult, recordedSearchOpener = search != null && stepIndex == 0 && !intermediate)
        commit(node, fresh.stamp, condition)
        if (learn) RecorderCorrections.remember(service, target, s)
        if (guarded != null && !guarded.send) recordedField = guarded
    }

    private fun appendReviewed(node: FlowNode, recovery: AssistedBranch? = null) {
        val stored = onAdd(node, recovery)
        savedSignal = true
        beforeStep = stepIndex
        undoCondition = false
        undoStep = true
        approvalCount++
        lastSavedStep = stored
        if (replacingNode != null) return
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
        if (replacingNode != null) { finish(); return }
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
        attempted = false
        status = service.getString(R.string.flow_recorder_step_added)
        if (assistant != null) {
            if (choosingRecipient && !intermediate) {
                recipient = requireNotNull((node as ScreenMLNode).recordedSelector).title
            }
            dismissedControls = emptySet()
            browse = false
            pending = continueNow || nextHint != null
            pendingNode = node
            if (pending) status = service.getString(R.string.flow_recorder_step_saved_complete_it_to_continue)
            else {
                stepIndex++
                status = service.getString(R.string.flow_recorder_all_requested_steps_are_saved_review)
            }
        }
    }

    private suspend fun testStep(node: FlowNode, stamp: WindowStamp, after: Long): NodeResult {
        val result = if (node is VisualTriggerNode && node.visionPresetJson.isNotEmpty()) {
            RecorderWindow.verify(pkg, stamp)
            VisualTriggerNodeExecutor(capture).execute(node, FlowContext())
        } else if (node is InputNode) {
            RecorderWindow.verify(pkg, stamp)
            com.autonion.automationcompanion.features.flow_automation.engine.executors.InputExecutor().execute(node, FlowContext())
        } else RecordedTapRunner.run(node, capture, stamp, after)
        if (result == NodeResult.Success && focusImageId == node.id) {
            focusImageId = null
            fieldWasFocused = true
            plan?.fieldImageTapped()
        }
        return result
    }

    private fun imageButton(control: RecorderControl?, stamp: WindowStamp?, recommended: Boolean = false) {
        if (!canCaptureImage) return
        button("Text (OCR) · Select a line") { work { requestOcr(control, stamp) } }
        if (recommended && (needsField || plan?.selectingField == true))
            label(service.getString(R.string.flow_recorder_an_image_can_focus_the_field))
        val item = button(if (assistant != null) service.getString(R.string.flow_recorder_image_visual_trigger) else service.getString(R.string.flow_recorder_open_visual_trigger)) { work { requestImage(control, stamp) } }
        if (recommended) primaryAction = item
    }

    private suspend fun requestOcr(control: RecorderControl?, expected: WindowStamp?) =
        requestCapture(control, expected, ocr = true)

    private suspend fun requestImage(control: RecorderControl?, expected: WindowStamp?) =
        requestCapture(control, expected, ocr = false)

    private suspend fun requestCapture(control: RecorderControl?, expected: WindowStamp?, ocr: Boolean) {
        restoreRequested = false
        pickingOcr = ocr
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
        cropAfterGrant = approved
        captureApprovedImage(expected)
    }

    private suspend fun captureApprovedImage(expected: WindowStamp? = null) {
        capturingImage = true
        retryImage = false
        try {
            val provider = checkNotNull(capture) { service.getString(R.string.flow_recorder_screen_sharing_ended) }
            if (approvedImageJson != null) {
                hidePanel()
                commitImageWhenReady()
                return
            }
            var stamp = expected
            do {
                restoreRequested = false
                val again = openImageEditor(provider, cropAfterGrant, stamp)
                stamp = null
            } while (again)
            cropAfterGrant = null
        } catch (e: RecorderWindowChanged) {
            retryImage = true
            throw e
        } finally {
            capturingImage = false
        }
    }

    private suspend fun openImageEditor(provider: ScreenCaptureProvider, approvedControl: Pair<RecordedSelector, Rect>?,
                                        expected: WindowStamp?): Boolean {
        val after = hidePanel()
        // The picker and the orb may still have accessibility windows after their
        // views disappear, even when sharing was previously granted.
        try {
            RecorderWindow.awaitForeground(pkg, forImage = true)
        } catch (e: IllegalStateException) {
            retryImage = true
            throw e
        }
        val scan = if (expected == null) RecorderWindow.scan(pkg) else RecorderWindow.reviewedScan(pkg, expected)
        val proposedBounds = approvedControl?.let { (selector, bounds) ->
            val matches = (scan.controls + scan.fields).distinctBy { it.selector to it.bounds }.filter { it.selector == selector }
            // The app can redraw behind the permission dialog. An outdated suggestion
            // should leave the native editor ready for manual selection.
            (matches.singleOrNull() ?: matches.singleOrNull { it.bounds == bounds })?.bounds
        }
        val appArea = RecorderWindow.imageBounds(pkg, scan.stamp)
        val screen = RecordedTapRunner.displayFrame(provider, pkg, scan.stamp, appArea, after)
        if (lesson != null || pickingOcr) provider.suspendFrames()
        restoreRequested = false
        editorOpen = true
        try {
            val result = RecorderNodeEditor.open(service, screen, null, when {
                pickingOcr -> "Choose text"
                lesson != null -> "Image target"
                else -> hint.ifBlank { "Image target" }
            }, proposedBounds?.let(::Rect)?.takeIf { it.intersect(appArea) }, ocrOnly = pickingOcr)
            if (pickingOcr) {
                if (result == null) {
                    awaitTarget()
                    plan?.restoreSelection()
                    status = "Text selection canceled."
                } else commitOcrWhenReady(result)
                return false
            }
            val path = result
            val json = path?.takeUnless { it == RecorderNodeEditor.RECAPTURE }?.let {
                val result = File(it)
                try { result.readText().also(trackCapture) } finally { result.delete() }
            }
            if (json != null) {
                approvedImageJson = json
                commitImageWhenReady()
                return false
            }
            if (path == RecorderNodeEditor.RECAPTURE) return true
            awaitTarget()
            if (path == null) {
                if (lesson != null) {
                    status = service.getString(R.string.flow_recorder_image_selection_cancelled)
                    return false
                }
                if (plan != null) {
                    plan.restoreSelection()
                    status = service.getString(R.string.flow_recorder_image_selection_cancelled)
                    return false
                }
                val live = RecorderWindow.scan(pkg)
                snapshot = live
                selected = approvedControl?.first?.let {
                    if (needsField) live.field(it) else live.matchingControls(it).singleOrNull()
                }
                previewTap = selected != null
                status = service.getString(R.string.flow_recorder_image_selection_cancelled)
                return false
            }
            return false
        } finally {
            editorOpen = false
            if (job == null && active === this@RecorderOverlay) render()
        }
    }

    private suspend fun commitOcrWhenReady(line: String) {
        RecorderWindow.awaitForeground(pkg, forImage = true)
        val stamp = RecorderWindow.scan(pkg).stamp
        val target = RecordedOcr(pkg, line)
        if (lesson != null) {
            lesson.target = ShownTarget(pkg, stamp, ocr = target)
            status = ""
            return
        }
        val focusField = needsField || plan?.selectingField == true
        val node = ScreenMLNode(label = if (focusField) "Focus input field · OCR" else "Tap text · OCR",
            mode = ScreenMLMode.OCR, recordedOcr = target,
            recordedSearchResult = searchResult || plan?.pickingResult == true)
        val before = intermediate
        if (needsField || choosingRecipient) intermediate = true
        try {
            commit(node, stamp)
        } catch (e: Exception) {
            intermediate = before
            throw e
        }
        if (focusField) focusImageId = node.id
    }

    private suspend fun commitImageWhenReady() {
        val json = requireNotNull(approvedImageJson)
        val preset = kotlinx.serialization.json.Json.decodeFromString<com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset>(json)
        val stamp = try {
            RecorderWindow.awaitForeground(pkg, forImage = true)
            RecorderWindow.scan(pkg).stamp
        } catch (e: IllegalStateException) {
            retryImage = true
            throw e
        }
        val focusField = needsField || plan?.selectingField == true
        val image = VisualTriggerNode(label = when {
            focusField -> "Focus input field"
            searchResult -> if (search?.play == true) "Play selected result" else "Open selected result"
            else -> hint.ifBlank { "Tap image" }
        }, visionPresetJson = json, assistedPackage = pkg, recordedSearchResult = searchResult || plan?.pickingResult == true)
        val before = intermediate
        if (needsField || choosingRecipient) intermediate = true
        if (lesson != null) {
            approvedImageJson = null
            cropAfterGrant = null
            lesson.target = null
            check(preset.regions.singleOrNull()?.let {
                it.action == com.autonion.automationcompanion.features.visual_trigger.models.VisionAction.Click &&
                    it.matchMode == com.autonion.automationcompanion.features.visual_trigger.models.VisionMatchMode.STATIC
            } == true) { "Choose one static image with a tap action." }
            lesson.target = ShownTarget(pkg, stamp, image = image.copy(label = "Tap image"))
            status = ""
            return
        }
        try {
            commit(image, stamp)
        } catch (e: Exception) {
            intermediate = before
            retryImage = true
            throw e
        }
        approvedImageJson = null
        cropAfterGrant = null
        savedBounds = preset.regions.firstOrNull()?.toRect()
        if (focusField) focusImageId = image.id
    }

    private suspend fun hidePanel(): Long {
        removeHighlight()
        val time = SystemClock.uptimeMillis()
        cancelKeyboardLayout()
        if (dock.parent != null) wm.removeViewImmediate(dock)
        delay(120)
        return time
    }

    fun projectionReady(provider: ScreenCaptureProvider) {
        if (active !== this || !requestingGrant) return
        requestingGrant = false
        capture = provider
        work { captureApprovedImage() }
    }
    fun projectionEnded() {
        if (active !== this) return
        cropAfterGrant = null
        requestingGrant = false
        capture = null
        approvedImageJson = null
        retryImage = false
        reset(service.getString(R.string.flow_recorder_screen_sharing_stopped_ui_element_recording))
    }

    private fun directTapAllowed(control: RecorderControl) =
        !control.isTextField && !control.bounds.isEmpty && control.bounds.height() <= dp(108) &&
            control.selector.identifiable && !confirmSave && suggestedReply == null &&
            !refreshOnReturn && !rejecting && job == null &&
            RecorderScope.allowsDirectTap(control.selector.title)

    private fun removeHighlight() {
        highlightLabel?.let { wm.removeViewImmediate(it) }
        highlightLabel = null
        highlightAction = null
        highlight?.let { wm.removeViewImmediate(it) }
        highlight = null
    }

    private fun syncHighlight() {
        val marker = highlight ?: return
        marker.invalidate()
        if (highlightAction == null) return
        val box = dock.layoutParams as? WindowManager.LayoutParams ?: return
        val area = marker.layoutParams as WindowManager.LayoutParams
        val overlap = Rect.intersects(Rect(box.x, box.y, box.x + box.width, box.y + box.height),
            Rect(area.x, area.y, area.x + area.width, area.y + area.height))
        val enabled = !overlap && job == null && !collapsed && conversation?.editing != true &&
            conversation?.showingTools != true && conversation?.hasDraft != true
        val label = highlightLabel
        if (label != null) {
            val chip = label.layoutParams as WindowManager.LayoutParams
            val visible = Rect(chip.x, chip.y, chip.x + chip.width, chip.y + chip.height)
            label.visibility = if (enabled && usableDisplay().contains(visible) && !Rect.intersects(visible, fold) &&
                !Rect.intersects(visible, Rect(box.x, box.y, box.x + box.width, box.y + box.height))) View.VISIBLE else View.GONE
        }
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val flags = if (enabled) area.flags and flag.inv() else area.flags or flag
        if (flags != area.flags) {
            area.flags = flags
            wm.updateViewLayout(marker, area)
        }
    }

    private fun highlight(bounds: Rect, approve: (() -> Unit)? = null) {
        val marker = object : View(service) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            private val corners = Path()

            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                val inset = dp(3).toFloat()
                val length = minOf(dp(19).toFloat(), (minOf(w, h) - 2 * inset) * .34f)
                val bend = minOf(dp(9).toFloat(), length * .6f)
                corners.rewind()
                if (length <= 0f) return
                for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
                    val x = if (sx > 0) inset else w - inset
                    val y = if (sy > 0) inset else h - inset
                    corners.moveTo(x + sx * length, y)
                    corners.lineTo(x + sx * bend, y)
                    corners.quadTo(x, y, x, y + sy * bend)
                    corners.lineTo(x, y + sy * length)
                }
            }
            override fun onDraw(canvas: Canvas) {
                // This window sits above the assistant. Keep the stroke off its text and controls.
                val box = dock.layoutParams as? WindowManager.LayoutParams
                if (box != null && dock.isShown && android.os.Build.VERSION.SDK_INT >= 26) {
                    val left = box.x - bounds.left
                    val top = box.y - bounds.top
                    canvas.clipOutRect(left, top, left + box.width, top + box.height)
                }
                val palette = RecorderViews.palette(service)
                paint.style = Paint.Style.FILL
                paint.color = androidx.core.graphics.ColorUtils.setAlphaComponent(palette.accent, 24)
                canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, dp(10).toFloat(), dp(10).toFloat(), paint)
                paint.style = Paint.Style.STROKE
                paint.color = if (palette.dark) 0x990D1225.toInt() else Color.WHITE
                paint.strokeWidth = dp(5).toFloat()
                canvas.drawPath(corners, paint)
                paint.color = RecorderViews.palette(service).accent
                paint.strokeWidth = dp(3).toFloat()
                canvas.drawPath(corners, paint)
            }
        }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        if (approve != null) {
            val version = renderVersion
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            var x = 0f
            var y = 0f
            var tapped = false
            marker.setOnClickListener {
                if (active !== this || marker !== highlight || version != renderVersion || job != null ||
                    collapsed || refreshOnReturn || conversation?.hasDraft == true || conversation?.editing == true ||
                    conversation?.showingTools == true) return@setOnClickListener
                // Consume the physical touch before the normal save path dispatches exactly one tap.
                val action = highlightAction ?: return@setOnClickListener
                removeHighlight()
                action()
            }
            marker.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { x = event.x; y = event.y; tapped = true }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> tapped = false
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        val dx = event.x - x
                        val dy = event.y - y
                        if (dx * dx + dy * dy > slop * slop) tapped = false
                        if (event.actionMasked == MotionEvent.ACTION_UP && tapped &&
                            event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) v.performClick()
                    }
                }
                true
            }
        }
        val layout = params(bounds.width(), bounds.height()).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            gravity = Gravity.TOP or Gravity.LEFT
            x = bounds.left; y = bounds.top
        }
        wm.addView(marker, layout)
        highlight = marker
        highlightAction = approve
        if (approve != null) {
            val chip = TextView(service).apply {
                text = "Save and tap"
                copyStyle(lead = true)
                textSize = 13f
                setTextColor(RecorderViews.palette(service).accent)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = surface(12)
                setOnClickListener { marker.performClick() }
                visibility = View.INVISIBLE
            }
            chip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = chip.measuredWidth
            val h = chip.measuredHeight
            val area = usableDisplay()
            val pos = WindowManager.LayoutParams().apply {
                copyFrom(layout)
                width = w
                height = h
                flags = flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                x = when {
                    bounds.left - w - dp(8) >= area.left -> bounds.left - w - dp(8)
                    bounds.right + w + dp(8) <= area.right -> bounds.right + dp(8)
                    else -> bounds.centerX() - w / 2
                }
                y = if (x + w <= bounds.left || x >= bounds.right) bounds.centerY() - h / 2
                    else if (bounds.top - h - dp(6) >= area.top) bounds.top - h - dp(6) else bounds.bottom + dp(6)
            }
            wm.addView(chip, pos)
            highlightLabel = chip
        }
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

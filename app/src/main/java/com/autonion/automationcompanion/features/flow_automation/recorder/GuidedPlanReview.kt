package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import com.autonion.automationcompanion.R
import android.graphics.Rect
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.executors.InputExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/** Authoring only. Replay consumes the saved native nodes, without contacting a model. */
internal class GuidedPlanReview(
    private val service: AccessibilityService, steps: List<GuideStep>,
    private val destinations: Map<String, String>, private val pkg: () -> String,
    private val switchPackage: (String) -> Unit, private val assistant: RecorderAssistant,
    private val append: (FlowNode, AssistedBranch?) -> Unit, private val hide: suspend () -> Long,
    private val runImage: suspend (FlowNode, WindowStamp) -> NodeResult,
    private val pick: suspend (WindowStamp, List<Pair<String, Rect>>) -> Int?,
    private val removePending: () -> Unit
) {
    private val steps = steps.toMutableList()
    private var index = 0
    val complete get() = index == steps.size
    private val step get() = steps[index]
    private var scan: RecorderSnapshot? = null
    private var controls = emptyList<RecorderControl>()
    private var texts = emptyList<VisibleText>()
    private var chosen: RecorderControl? = null
    private var text: VisibleText? = null
    private val rejected = mutableSetOf<RecordedSelector>()
    private val rejectedSources = mutableSetOf<RecordedTextSource>()
    private var fieldWasFocused = false
    fun fieldImageTapped() { fieldWasFocused = true }
    private var prerequisite = false
    private val preview = FlowContext()
    private val key = "recorded_text_${UUID.randomUUID()}"
    private var lastSource: RecordedTextSource? = null
    private var savedTap: Pair<FlowNode, WindowStamp>? = null
    val pending get() = savedTap != null
    private var attempted = false
    private var pendingPrerequisite = false
    val selectingField get() = !complete && !prerequisite && (input || querying)
    val pickingResult get() = !complete && !prerequisite && step.action == GuideAction.PICK_RESULT
    private val input get() = step.action in setOf(GuideAction.INPUT_TEXT, GuideAction.INPUT_VALUE, GuideAction.INPUT_CLIPBOARD, GuideAction.APPEND_VALUE)
    private val reading get() = step.action in setOf(GuideAction.READ_TEXT, GuideAction.READ_FIRST_LINE)
    private val querying get() = step.action in setOf(GuideAction.QUERY, GuideAction.QUERY_VALUE)
    private val tapping get() = step.action in setOf(GuideAction.TAP, GuideAction.PICK_RESULT)

    private fun clearChoices() {
        controls = emptyList(); texts = emptyList(); scan = null
        chosen = null; text = null
    }

    suspend fun inspect() {
        clearChoices()
        if (index == steps.size) return
        val action = step.action
        if (!prerequisite && !input && !tapping && !querying && !reading) return
        val snapshot = RecorderWindow.scan(pkg(), readText = reading && !prerequisite)
        scan = snapshot
        if (reading && !prerequisite) {
            texts = snapshot.texts
            text = texts.filter { snapshot.sourceFor(it) !in rejectedSources }.singleOrNull()
            return
        }
        if (querying && !prerequisite && snapshot.fields.none { it.isSearchBox() } &&
            snapshot.controls.any { it.isSearchControl() && !it.isTextField }) {
            prerequisite = true
            controls = snapshot.controls.filter { it.isSearchControl() && !it.isTextField }
        } else if (!prerequisite && (input || querying)) {
            controls = snapshot.fields.filter { snapshot.field(it.selector) != null }
            chosen = if (fieldWasFocused) snapshot.fieldAfterImageTap() else if (querying) controls.singleOrNull { it.isSearchBox() } else null
        } else {
            val counts = snapshot.controls.groupingBy { it.selector }.eachCount()
            val afterSearch = !prerequisite && steps.getOrNull(index - 1)?.action in setOf(GuideAction.QUERY, GuideAction.QUERY_VALUE)
            controls = snapshot.controls.filter { !it.isTextField && it.selector.identifiable &&
                counts[it.selector] == 1 && (!afterSearch || !it.selector.isSearchChrome()) }
        }
        val available = controls.filter { it.selector !in rejected }
        chosen = chosen?.takeIf { it.selector !in rejected } ?: available.singleOrNull()?.takeUnless {
            fieldWasFocused && selectingField || !prerequisite && tapping
        }
        if (pickingResult) {
            controls = available.filterNot { it.selector.isSearchChrome() }
            chosen = null
            return
        }
        if (!prerequisite && action == GuideAction.TAP && chosen == null && controls.isNotEmpty()) {
            val ranked = available.sortedByDescending { RecorderHints.score(step.value, it.selector) }
            val share = assistant.canShareControls
            val options = (if (share) ranked.take(24) else ranked).mapIndexed { i, c ->
                val s = c.selector
                ControlOption(i, if (share) s.title.take(72) else s.title,
                    s.role.substringAfterLast('.'), position(c.bounds),
                    if (share) s.parentId.orEmpty().takeLast(40) else s.parentId.orEmpty().substringAfterLast('/'),
                    if (share) s.resourceId.orEmpty().takeLast(40) else s.resourceId.orEmpty().substringAfterLast('/'))
            }
            val exact = NavigationControls(step.value).exact(options)
            val hit = if (exact.isNotEmpty()) exact.singleOrNull()?.id else assistant.locate(step.value, options)
                ?.takeIf { options[it].supportsName(step.value) }
            RecorderWindow.verify(pkg(), snapshot.stamp)
            chosen = hit?.let(ranked::get)?.takeIf { RecorderScope.maySuggest(step.value, it.selector.title) }
        }
    }

    val proposedControl get() = chosen
    val canRescan get() = !complete && !pending && (prerequisite || tapping || selectingField || reading)
    val isTapProposal get() = !complete && !pending && chosen != null && (prerequisite || tapping)
    suspend fun tapHighlight(control: RecorderControl) {
        check(isTapProposal && control === chosen)
        confirmControl(control, direct = true)
    }
    val canUseImage get() = !complete && !pending && (prerequisite || tapping || selectingField || step.action == GuideAction.IMAGE)
    val prefersImage get() = canUseImage && !prerequisite && step.action == GuideAction.IMAGE
    val canEditQuery get() = !complete && !pending && step.action == GuideAction.QUERY
    val canEditText get() = !complete && !pending && !prerequisite && step.action == GuideAction.INPUT_TEXT
    val replyStep get() = if (complete) "finished" else step.action.name.lowercase()
    val rejectionCount get() = rejected.size + rejectedSources.size
    val hasProposal get() = text != null || chosen != null
    fun revise(value: String) {
        require((canEditQuery || canEditText) && value.isNotBlank() && value.length <= if (canEditQuery) 200 else 2000) {
            "Enter the replacement text for this step."
        }
        steps[index] = step.copy(value = value)
    }

    suspend fun rejectSuggestion() {
        chosen?.let { rejected.add(it.selector) }
        text?.let { rejectedSources.add(requireNotNull(scan).sourceFor(it)) }
        inspect()
    }

    suspend fun pickImage(image: suspend (RecorderControl?, WindowStamp?) -> Unit) {
        check(canUseImage) { "Finish this step before selecting an image." }
        image(chosen, scan?.stamp)
    }

    val proposedBounds get() = chosen?.bounds ?: text?.bounds
    val proposalWindowId get() = scan?.stamp?.id?.takeIf { hasProposal }

    /** Rebind only the user's selection. Never run ranking or choose a nearby result on scroll. */
    suspend fun followSelection(): Boolean {
        val previous = scan ?: return false
        val control = chosen
        val readingText = text
        val source = readingText?.let(previous::sourceFor)
        // A later scroll can supersede this scan. Keep the original selection until it settles.
        val fresh = try {
            RecorderWindow.reviewedScan(pkg(), previous.stamp, readText = readingText != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            clearChoices()
            throw e
        }
        updatePicker(fresh)
        if (control != null) {
            chosen = if (selectingField) fresh.field(control.selector)
                else fresh.matchingControls(control.selector).singleOrNull()
        }
        if (source != null) text = fresh.textAt(source)?.takeIf { it.text == readingText.text }
        return hasProposal
    }

    suspend fun restoreSelection() {
        if (complete || savedTap != null) return
        val selector = chosen?.selector
        val source = text?.let { scan?.sourceFor(it) }
        inspect()
        val fresh = scan ?: return
        if (selector != null) chosen = if (selectingField) fresh.field(selector) else fresh.matchingControls(selector).singleOrNull()
        if (source != null) text = fresh.textAt(source)
    }

    private fun position(b: Rect): String {
        val area = requireNotNull(scan).stamp.bounds
        return when (((b.centerY() - area.top) * 3 / area.height()).coerceIn(0, 2)) {
            0 -> "top"; 1 -> "middle"; else -> "bottom"
        }
    }

    private fun advance() {
        rejected.clear()
        rejectedSources.clear()
        fieldWasFocused = false
        if (!prerequisite) index++
        prerequisite = false
        clearChoices()
    }

    fun acceptConfigured(node: FlowNode, replace: Boolean) {
        append(node, null)
        if (node is LaunchAppNode) switchPackage(node.appPackageName)
        if (replace) advance() else clearChoices()
    }

    fun imageSaved(node: FlowNode, stamp: WindowStamp) {
        markSaved(node, stamp)
        if (selectingField || !complete && reading) prerequisite = true
    }

    private fun markSaved(node: FlowNode, stamp: WindowStamp) {
        savedTap = node to stamp
        attempted = false
        pendingPrerequisite = prerequisite
        clearChoices()
    }

    private suspend fun continueAfterSave(test: Boolean) {
        val (node, original) = requireNotNull(savedTap)
        if (test) {
            val stamp = if (attempted) RecorderWindow.stamp(pkg()) else original
            attempted = true
            if (node is InputNode) {
                RecorderWindow.verify(pkg(), stamp)
                hide()
                success(InputExecutor().execute(node, preview))
            } else success(runImage(node, stamp))
        }
        savedTap = null
        val preserveFocus = fieldWasFocused && prerequisite
        advance()
        fieldWasFocused = preserveFocus
        if (test && !complete) delay(650)
        inspect()
    }

    fun draw(label: (String) -> Unit, button: (String, suspend () -> Unit) -> Unit,
             primary: (String, suspend () -> Unit) -> Unit, image: (RecorderControl?, WindowStamp?) -> Unit,
             chooseTarget: () -> Unit, condition: (String, suspend (AssistedBranch) -> Unit) -> Unit) {
        savedTap?.let { (node, _) ->
            label(if (attempted) service.getString(R.string.flow_recorder_this_step_is_saved_check_the) else service.getString(R.string.flow_recorder_step_saved))
            val action = when (node) {
                is VisualTriggerNode -> service.getString(R.string.flow_recorder_run_the_saved_image_actions)
                is InputNode -> if (node.submitAfterInput) service.getString(R.string.flow_recorder_enter_and_submit_search) else service.getString(R.string.flow_recorder_enter_the_approved_text)
                is GestureNode -> service.getString(R.string.flow_recorder_perform_the_swipe)
                else -> service.getString(R.string.flow_recorder_test_the_saved_tap)
            }
            primary(if (attempted) "Retry · $action" else action) { continueAfterSave(true) }
            button(if (attempted) service.getString(R.string.flow_recorder_i_completed_this_step_continue) else service.getString(R.string.flow_recorder_continue_without_testing)) { continueAfterSave(false) }
            button(service.getString(R.string.flow_recorder_remove_and_replace_this_step)) {
                removePending()
                savedTap = null
                prerequisite = pendingPrerequisite
                inspect()
            }
            return
        }
        if (index == steps.size) { label(service.getString(R.string.flow_recorder_all_requested_steps_are_saved)); return }
        label("Step ${index + 1} of ${steps.size} · ${if (prerequisite) "Choose a tap to reach the next screen" else step.description}")
        if (step.action == GuideAction.IMAGE && !prerequisite) {
            image(null, null)
            return
        }
        if (prerequisite || input || tapping || querying || reading) {
            val selectedText = text
            val selected = chosen
            if (selectedText != null) {
                val shown = if (step.action == GuideAction.READ_FIRST_LINE) selectedText.text.lineSequence().first() else selectedText.text
                label("Use “${shown.take(180)}”? Replay reads the current text from this ${if (scan?.sourceFor(selectedText)?.path == null) "element" else "position in the screen layout"}.")
                primary(service.getString(R.string.flow_recorder_save_text_source)) { saveSource(selectedText) }
                button(service.getString(R.string.flow_recorder_thats_not_it_look_again)) { rejectedSources.add(requireNotNull(scan).sourceFor(selectedText)); inspect() }
            } else if (selected != null) {
                label(if (selectingField && step.action in setOf(GuideAction.QUERY, GuideAction.INPUT_TEXT))
                    "Enter “${step.value}” in “${selected.selector.title.take(120)}”" + (if (querying) " and submit?" else "?")
                else "Use “${selected.selector.title.take(120)}” at the ${position(selected.bounds)}?")
                primary(if (prerequisite || tapping) service.getString(R.string.flow_recorder_save_and_tap) else if (input) service.getString(R.string.flow_recorder_save_input_field) else service.getString(R.string.flow_recorder_save_and_search)) {
                    confirmControl(selected)
                }
                if (prerequisite || tapping || querying)
                    button(service.getString(R.string.flow_recorder_save_only)) { confirmControl(selected, saveOnly = true) }
                button(service.getString(R.string.flow_recorder_thats_not_it_look_again)) { rejected.add(selected.selector); inspect() }
                if (prerequisite || tapping) condition(selected.selector.title) { rule ->
                    confirmControl(selected, ifMissing = rule)
                }
                if (!prerequisite && input && (step.action !in setOf(GuideAction.INPUT_VALUE, GuideAction.APPEND_VALUE) || preview.contains(key)))
                    button(service.getString(R.string.flow_recorder_save_and_enter_text_now)) { confirmControl(selected, testInput = true) }
            } else {
                label(when {
                    rejected.isNotEmpty() || rejectedSources.isNotEmpty() ->
                        service.getString(R.string.flow_recorder_i_couldnt_verify_another_match_show)
                    canUseImage -> "Show me the target to use for this step."
                    else -> service.getString(R.string.flow_recorder_select_the_target_in_screen_understanding)
                })
            }
            if (!hasProposal) chooseTarget()
            else button(service.getString(R.string.flow_recorder_select_in_screen_understanding)) { selectOnScreen() }
            if (prerequisite || tapping || selectingField) image(chosen, scan?.stamp)
            button(service.getString(R.string.flow_recorder_check_this_screen)) { inspect() }
            if (!prerequisite) button(service.getString(R.string.flow_recorder_record_a_tap_first)) { prerequisite = true; inspect(); chosen = null }
            else button(service.getString(R.string.flow_recorder_return_to_planned_step)) { prerequisite = false; inspect() }
            return
        }
        primary(when (step.action) {
            GuideAction.OPEN_APP -> "Save and open ${step.value}"
            GuideAction.SCROLL_TO_END -> "Save and scroll to the bottom"
            GuideAction.SWIPE -> "Save and swipe ${step.value}"
            else -> "Save step"
        }) { confirmOperation() }
    }

    val canPickElement get() = !complete && (prerequisite || selectingField || tapping || reading)

    suspend fun selectOnScreen() {
        val read = !prerequisite && reading
        val old = RecorderWindow.scan(pkg(), readText = read)
        updatePicker(old)
        val candidates = if (read) texts.map { it.text to it.bounds } else controls.map { it.selector.title to it.bounds }
        val choice = pick(old.stamp, candidates)
        val source = if (read) (choice?.let(texts::get) ?: text)?.let(old::sourceFor) else null
        val selector = if (!read) (choice?.let(controls::get) ?: chosen)?.selector else null
        val fresh = RecorderWindow.scan(pkg(), readText = read)
        updatePicker(fresh)
        text = source?.let { requireNotNull(fresh.textAt(it)) { "Selected text changed. Check again." } }
        chosen = selector?.let {
            val hit = if (!prerequisite && (input || querying)) fresh.field(it)
                else fresh.matchingControls(it).singleOrNull()
            requireNotNull(hit) { "Selected control changed. Check again." }
        }
    }

    private fun updatePicker(fresh: RecorderSnapshot) {
        scan = fresh
        texts = fresh.texts
        controls = when {
            selectingField -> fresh.fields
            pickingResult -> fresh.controls.filterNot { it.isTextField || it.selector.isSearchChrome() }
            else -> fresh.controls
        }
    }

    private suspend fun saveSource(selected: VisibleText) {
        val previous = requireNotNull(scan)
        val source = previous.sourceFor(selected)
        val fresh = RecorderWindow.scan(pkg(), previous.stamp, readText = true)
        check(fresh.textAt(source)?.text == selected.text) { "The text changed. Check this screen again." }
        append(ScreenMLNode(label = step.description, mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedTextSource = source, outputContextKey = key,
            firstLineOnly = step.action == GuideAction.READ_FIRST_LINE), null)
        preview.put(key, if (step.action == GuideAction.READ_FIRST_LINE) selected.text.lineSequence().first() else selected.text)
        lastSource = source
        advance(); inspect()
    }

    private suspend fun confirmControl(control: RecorderControl, testInput: Boolean = false, ifMissing: AssistedBranch? = null,
                                       saveOnly: Boolean = false, direct: Boolean = false) {
        val previous = requireNotNull(scan)
        val selector = control.selector
        val tap = prerequisite || tapping
        val node = if (tap) {
            ScreenMLNode(label = "Tap " + selector.title, mode = ScreenMLMode.UI_ATTRIBUTE,
                recordedSelector = selector, recordedSearchResult = pickingResult,
                recordedSearchOpener = prerequisite && querying && control.isSearchControl())
        } else InputNode(label = if (querying) service.getString(R.string.flow_recorder_enter_and_submit_search) else "Enter text", inputSource = when (step.action) {
            GuideAction.INPUT_VALUE, GuideAction.APPEND_VALUE, GuideAction.QUERY_VALUE -> InputSource.FromContext(key)
            GuideAction.INPUT_CLIPBOARD -> InputSource.Clipboard
            else -> InputSource.Static(step.value)
        }, recordedField = selector, submitAfterInput = querying, appendOnNewLine = step.action == GuideAction.APPEND_VALUE)
        val fresh = RecorderWindow.reviewedScan(pkg(), previous.stamp)
        if (node is InputNode) {
            check(fresh.field(selector) != null) { "The selected field changed. Check again." }
        } else {
            val live = fresh.matchingControls(selector).singleOrNull()
            check(live != null && (!direct || live.bounds == control.bounds)) {
                clearChoices()
                "The selected control changed. Check again."
            }
        }
        // Commit first. A failed write must never dispatch a tap or submit text.
        append(node, ifMissing)
        markSaved(node, fresh.stamp)
        if (!saveOnly && ifMissing == null && (step.action != GuideAction.QUERY_VALUE || tap || preview.contains(key)))
            continueAfterSave(tap || testInput || (node is InputNode && node.submitAfterInput))
    }

    private suspend fun confirmOperation() {
        val node: FlowNode = when (step.action) {
            GuideAction.OPEN_APP -> {
                val target = requireNotNull(destinations[step.value])
                val source = if (step.verifyReturn) requireNotNull(lastSource?.takeIf { it.packageName == target }) {
                    "Choose the original app and record its page title before returning."
                } else null
                RecorderWindow.requireEligible(target)
                val launch = requireNotNull(service.packageManager.getLaunchIntentForPackage(target)) { "The destination app is unavailable." }
                service.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                RecorderWindow.awaitForeground(target)
                if (source != null) {
                    val current = RecorderWindow.scan(target, readText = true).textAt(source)
                    check(current != null && current.text == preview.getString(key)) { "Reopen the original tab and check its page title." }
                }
                LaunchAppNode(label = step.description, appPackageName = target, awaitRecordedWindow = true,
                    returnSource = source, returnValueKey = key.takeIf { source != null })
            }
            GuideAction.SCROLL_TO_END, GuideAction.SWIPE, GuideAction.WAIT, GuideAction.REPEAT ->
                step.toGestureOrTimingNode(pkg())
            GuideAction.READ_CLIPBOARD -> ClipboardNode(label = step.description, contextKey = key, requireCurrentText = true)
            GuideAction.WRITE_CLIPBOARD -> ClipboardNode(label = "Write clipboard", operation = ClipboardOperation.WRITE,
                contextKey = key, inputSource = if (step.value.isEmpty()) InputSource.FromContext(key) else InputSource.Static(step.value),
                requireCurrentText = true)
            else -> error("Choose the target first.")
        }
        val stamp = if (node is GestureNode) RecorderWindow.stamp(pkg()) else null
        append(node, null)
        if (stamp != null) {
            markSaved(node, stamp)
            return continueAfterSave(true)
        }
        if (node is LaunchAppNode) switchPackage(node.appPackageName)
        advance()
        inspect()
    }

    private fun success(result: NodeResult) {
        if (result is NodeResult.Failure) error(result.reason)
        check(result == NodeResult.Success) { "The step did not complete." }
    }
}

internal fun GuideStep.toGestureOrTimingNode(packageName: String): FlowNode = when (action) {
    GuideAction.SCROLL_TO_END -> GestureNode(label = description, gestureType = GestureType.SWIPE,
        recordedSwipe = RecordedSwipe(packageName, "up", untilEnd = true), timeoutMs = 120_000L)
    GuideAction.SWIPE -> GestureNode(label = description, gestureType = GestureType.SWIPE,
        recordedSwipe = RecordedSwipe(packageName, value))
    GuideAction.WAIT -> DelayNode(label = description, delayMs = amount * 1000L,
        timeoutMs = amount * 1000L + 5000L)
    GuideAction.REPEAT -> RepeatNode(label = description, repeatCount = amount)
    else -> error("Expected a gesture, delay or repeat")
}

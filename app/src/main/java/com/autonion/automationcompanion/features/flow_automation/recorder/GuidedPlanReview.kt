package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.executors.InputExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.delay
import java.util.UUID

/** Authoring only. Replay consumes the saved native nodes, without contacting a model. */
internal class GuidedPlanReview(
    private val service: AccessibilityService, private val steps: List<GuideStep>,
    private val destinations: Map<String, String>, private val pkg: () -> String,
    private val switchPackage: (String) -> Unit, private val assistant: RecorderAssistant,
    private val append: (FlowNode, AssistedBranch?) -> Unit, private val hide: suspend () -> Long,
    private val runImage: suspend (FlowNode, WindowStamp) -> NodeResult,
    private val pick: suspend (WindowStamp, List<Pair<String, Rect>>) -> Int?
) {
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
    private var savedTap: Pair<FlowNode, WindowStamp>? = null
    val selectingField get() = !complete && !prerequisite && (input || step.action == GuideAction.QUERY)
    private val input get() = step.action in setOf(GuideAction.INPUT_TEXT, GuideAction.INPUT_VALUE, GuideAction.INPUT_CLIPBOARD)

    private fun clearChoices() {
        controls = emptyList(); texts = emptyList(); scan = null
        chosen = null; text = null
    }

    suspend fun inspect() {
        clearChoices()
        if (index == steps.size) return
        val action = step.action
        if (!prerequisite && !input && action !in setOf(GuideAction.TAP, GuideAction.QUERY, GuideAction.READ_TEXT)) return
        val snapshot = RecorderWindow.scan(pkg(), readText = action == GuideAction.READ_TEXT && !prerequisite)
        scan = snapshot
        if (action == GuideAction.READ_TEXT && !prerequisite) {
            texts = snapshot.texts
            text = texts.filter { snapshot.sourceFor(it) !in rejectedSources }.singleOrNull()
            return
        }
        if (action == GuideAction.QUERY && !prerequisite && snapshot.fields.none { it.isSearchBox() } &&
            snapshot.controls.any { it.isSearchControl() && !it.isTextField }) {
            prerequisite = true
            controls = snapshot.controls.filter { it.isSearchControl() && !it.isTextField }
        } else if (!prerequisite && (input || action == GuideAction.QUERY)) {
            controls = snapshot.fields.filter { snapshot.field(it.selector) != null }
            chosen = if (fieldWasFocused) snapshot.fieldAfterImageTap() else if (action == GuideAction.QUERY) controls.singleOrNull { it.isSearchBox() } else null
        } else {
            val counts = snapshot.controls.groupingBy { it.selector }.eachCount()
            controls = snapshot.controls.filter { !it.isTextField && it.selector.identifiable &&
                counts[it.selector] == 1 }
        }
        val available = controls.filter { it.selector !in rejected }
        chosen = chosen?.takeIf { it.selector !in rejected } ?: available.singleOrNull()?.takeUnless { fieldWasFocused && selectingField }
        if (!prerequisite && action == GuideAction.TAP && chosen == null && controls.isNotEmpty()) {
            val ranked = available.sortedByDescending { RecorderHints.score(step.value, it.selector) }
            val options = ranked.take(24).mapIndexed { i, c -> ControlOption(i, c.selector.title.take(72),
                c.selector.role.substringAfterLast('.'), position(c.bounds), c.selector.parentId.orEmpty().takeLast(40),
                c.selector.resourceId.orEmpty().takeLast(40)) }
            val hit = NavigationControls(step.value).exact(options).singleOrNull()?.id ?: assistant.locate(step.value, options)
            RecorderWindow.verify(pkg(), snapshot.stamp)
            chosen = hit?.let(ranked::get)
        }
    }

    val proposedControl get() = chosen
    val proposedBounds get() = chosen?.bounds ?: text?.bounds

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

    suspend fun acceptConfigured(node: FlowNode) {
        append(node, null)
        if (node is LaunchAppNode) switchPackage(node.appPackageName)
        advance()
    }

    fun imageSaved(node: FlowNode, stamp: WindowStamp) {
        savedTap = node to stamp
        if (selectingField || !complete && step.action == GuideAction.READ_TEXT) prerequisite = true
        advance()
    }

    fun draw(label: (String) -> Unit, button: (String, suspend () -> Unit) -> Unit, image: (RecorderControl?, WindowStamp?) -> Unit,
             condition: (String, suspend (AssistedBranch) -> Unit) -> Unit) {
        savedTap?.let { (node, stamp) ->
            label("Step saved.")
            button(if (node is VisualTriggerNode) "Test the saved image tap" else "Test the saved tap") {
                success(runImage(node, stamp))
                savedTap = null
                if (index < steps.size) { delay(650); inspect() }
            }
            button("Continue without testing") { savedTap = null; inspect() }
            return
        }
        if (index == steps.size) { label("All requested steps are saved."); return }
        label("Step ${index + 1} of ${steps.size} · ${if (prerequisite) "Choose a tap to reach the next screen" else step.description}")
        if (step.action == GuideAction.IMAGE && !prerequisite) {
            image(null, null)
            return
        }
        if (prerequisite || input || step.action in setOf(GuideAction.TAP, GuideAction.QUERY, GuideAction.READ_TEXT)) {
            val selectedText = text
            val selected = chosen
            if (selectedText != null) {
                label("Use “${selectedText.text.take(180)}”? Replay reads the current text from this ${if (scan?.sourceFor(selectedText)?.path == null) "element" else "position in the screen layout"}.")
                button("Save text source") { saveSource(selectedText) }
                button("That’s not it · look again") { rejectedSources.add(requireNotNull(scan).sourceFor(selectedText)); inspect() }
            } else if (selected != null) {
                label(if (selectingField && step.action in setOf(GuideAction.QUERY, GuideAction.INPUT_TEXT))
                    "Enter “${step.value}” in “${selected.selector.title.take(120)}”" + (if (step.action == GuideAction.QUERY) " and submit?" else "?")
                else "Use “${selected.selector.title.take(120)}” at the ${position(selected.bounds)}?")
                button(if (prerequisite || step.action == GuideAction.TAP) "Save and tap" else if (input) "Save input field" else "Save and search") {
                    confirmControl(selected)
                }
                button("That’s not it · look again") { rejected.add(selected.selector); inspect() }
                if (prerequisite || step.action == GuideAction.TAP) condition(selected.selector.title) { rule ->
                    confirmControl(selected, ifMissing = rule)
                }
                if (!prerequisite && input && (step.action != GuideAction.INPUT_VALUE || preview.contains(key)))
                    button("Save and enter text now") { confirmControl(selected, testInput = true) }
            } else {
                label(if (rejected.isEmpty() && rejectedSources.isEmpty()) "Select the target in Screen Understanding or record a tap to reach it."
                    else "I couldn’t verify another match. Show me the right target.")
            }
            button("Select in Screen Understanding") { selectOnScreen() }
            if (prerequisite || step.action == GuideAction.TAP || selectingField) image(chosen, scan?.stamp)
            button("Check this screen") { inspect() }
            if (!prerequisite) button("Record a tap first") { prerequisite = true; inspect(); chosen = null }
            else button("Return to planned step") { prerequisite = false; inspect() }
            return
        }
        button(when (step.action) {
            GuideAction.OPEN_APP -> "Save and open ${step.value}"
            GuideAction.SWIPE -> "Save and swipe ${step.value}"
            else -> "Save step"
        }) { confirmOperation() }
    }

    val canPickElement get() = !complete && (prerequisite || selectingField || step.action in setOf(GuideAction.TAP, GuideAction.READ_TEXT))

    suspend fun selectOnScreen() {
        val old = requireNotNull(scan) { "Check this screen first." }
        val read = !prerequisite && step.action == GuideAction.READ_TEXT
        val candidates = if (read) texts.map { it.text to it.bounds } else controls.map { it.selector.title to it.bounds }
        val choice = pick(old.stamp, candidates)
        val source = if (read) (choice?.let(texts::get) ?: text)?.let(old::sourceFor) else null
        val selector = if (!read) (choice?.let(controls::get) ?: chosen)?.selector else null
        val fresh = RecorderWindow.scan(pkg(), readText = read)
        scan = fresh
        texts = fresh.texts
        controls = if (!prerequisite && (input || step.action == GuideAction.QUERY)) fresh.fields else fresh.controls
        text = source?.let { requireNotNull(fresh.textAt(it)) { "Selected text changed. Check again." } }
        chosen = selector?.let {
            val hit = if (!prerequisite && (input || step.action == GuideAction.QUERY)) fresh.field(it)
                else fresh.matchingControls(it).singleOrNull()
            requireNotNull(hit) { "Selected control changed. Check again." }
        }
    }

    private suspend fun saveSource(selected: VisibleText) {
        val previous = requireNotNull(scan)
        val source = previous.sourceFor(selected)
        val fresh = RecorderWindow.scan(pkg(), previous.stamp, readText = true)
        check(fresh.textAt(source)?.text == selected.text) { "The text changed. Check this screen again." }
        append(ScreenMLNode(label = "Read ${step.value}", mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedTextSource = source, outputContextKey = key), null)
        preview.put(key, selected.text)
        advance(); inspect()
    }

    private suspend fun confirmControl(control: RecorderControl, testInput: Boolean = false, ifMissing: AssistedBranch? = null) {
        val previous = requireNotNull(scan)
        val selector = control.selector
        val tap = prerequisite || step.action == GuideAction.TAP
        val node = if (tap) {
            ScreenMLNode(label = "Tap " + selector.title, mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector)
        } else InputNode(label = step.description, inputSource = when (step.action) {
            GuideAction.INPUT_VALUE -> InputSource.FromContext(key)
            GuideAction.INPUT_CLIPBOARD -> InputSource.Clipboard
            else -> InputSource.Static(step.value)
        }, recordedField = selector, submitAfterInput = step.action == GuideAction.QUERY)
        val fresh = RecorderWindow.scan(pkg(), previous.stamp)
        if (node is InputNode) {
            check(fresh.field(selector) != null) { "The selected field changed. Check again." }
            if (testInput || node.submitAfterInput) { hide(); success(InputExecutor().execute(node, preview)) }
        } else {
            if (ifMissing != null) {
                check(fresh.matchingControls(selector).size == 1) { "The selected control changed. Check again." }
                append(node, ifMissing)
                savedTap = node to fresh.stamp
                advance()
                return
            }
            hide()
            success(RecordedTapRunner.run(node, expected = fresh.stamp))
        }
        append(node, ifMissing)
        advance()
        if (node is ScreenMLNode || node is InputNode && node.submitAfterInput) delay(650)
        inspect()
    }

    private suspend fun confirmOperation() {
        val node: FlowNode = when (step.action) {
            GuideAction.OPEN_APP -> {
                val target = requireNotNull(destinations[step.value])
                val launch = requireNotNull(service.packageManager.getLaunchIntentForPackage(target)) { "The destination app is unavailable." }
                service.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                LaunchAppNode(label = "Open ${step.value}", appPackageName = target, awaitRecordedWindow = true)
            }
            GuideAction.SWIPE -> GestureNode(label = step.description, gestureType = GestureType.SWIPE,
                recordedSwipe = RecordedSwipe(pkg(), step.value)).also { hide(); success(RecordedTapRunner.run(it)) }
            GuideAction.WAIT -> DelayNode(label = step.description, delayMs = step.amount * 1000L,
                timeoutMs = step.amount * 1000L + 5000L)
            GuideAction.REPEAT -> RepeatNode(label = step.description, repeatCount = step.amount)
            GuideAction.READ_CLIPBOARD -> ClipboardNode(label = step.description, contextKey = key, requireCurrentText = true)
            GuideAction.WRITE_CLIPBOARD -> ClipboardNode(label = step.description, operation = ClipboardOperation.WRITE,
                contextKey = key, inputSource = if (step.value.isEmpty()) InputSource.FromContext(key) else InputSource.Static(step.value),
                requireCurrentText = true)
            else -> error("Choose the target first.")
        }
        append(node, null)
        if (node is LaunchAppNode) switchPackage(node.appPackageName)
        advance()
        if (node is LaunchAppNode) RecorderWindow.awaitForeground(node.appPackageName)
        inspect()
    }

    private fun success(result: NodeResult) {
        if (result is NodeResult.Failure) error(result.reason)
        check(result == NodeResult.Success) { "The step did not complete." }
    }
}

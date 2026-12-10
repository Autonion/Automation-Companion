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
    private val append: (FlowNode) -> Unit, private val hide: suspend () -> Long,
    private val runImage: suspend (FlowNode, WindowStamp) -> NodeResult
) {
    private var index = 0
    val complete get() = index == steps.size
    private val step get() = steps[index]
    private var scan: RecorderSnapshot? = null
    private var controls = emptyList<RecorderControl>()
    private var texts = emptyList<VisibleText>()
    private var chosen: RecorderControl? = null
    private var text: VisibleText? = null
    private var prerequisite = false
    private var page = 0
    private val preview = FlowContext()
    private val key = "recorded_text_${UUID.randomUUID()}"
    private var savedImage: Pair<FlowNode, WindowStamp>? = null
    private val input get() = step.action in setOf(GuideAction.INPUT_TEXT, GuideAction.INPUT_VALUE, GuideAction.INPUT_CLIPBOARD)

    private fun clearChoices() {
        controls = emptyList(); texts = emptyList(); scan = null
        chosen = null; text = null; page = 0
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
            text = texts.singleOrNull()
            return
        }
        if (action == GuideAction.QUERY && !prerequisite && snapshot.fields.none { it.isSearchBox() } &&
            snapshot.controls.any { it.isSearchControl() && !it.isTextField }) {
            prerequisite = true
            controls = snapshot.controls.filter { it.isSearchControl() && !it.isTextField }
        } else if (!prerequisite && (input || action == GuideAction.QUERY)) {
            controls = snapshot.fields.filter { snapshot.field(it.selector) != null }
            chosen = if (action == GuideAction.QUERY) controls.singleOrNull { it.isSearchBox() } else null
        } else {
            val counts = snapshot.controls.groupingBy { it.selector }.eachCount()
            controls = snapshot.controls.filter { !it.isTextField && it.selector.identifiable &&
                counts[it.selector] == 1 }
        }
        if (chosen == null) chosen = controls.singleOrNull()
        if (!prerequisite && action == GuideAction.TAP && chosen == null && controls.isNotEmpty()) {
            controls = controls.sortedByDescending { RecorderHints.score(step.value, it.selector) }
            val options = controls.take(24).mapIndexed { i, c -> ControlOption(i, c.selector.title.take(72),
                c.selector.role.substringAfterLast('.'), position(c.bounds), c.selector.parentId.orEmpty().takeLast(40),
                c.selector.resourceId.orEmpty().takeLast(40)) }
            val hit = NavigationControls(step.value).exact(options).singleOrNull()?.id ?: assistant.locate(step.value, options)
            RecorderWindow.verify(pkg(), snapshot.stamp)
            chosen = hit?.let(controls::get)
        }
    }

    private fun position(b: Rect): String {
        val area = requireNotNull(scan).stamp.bounds
        return when (((b.centerY() - area.top) * 3 / area.height()).coerceIn(0, 2)) {
            0 -> "top"; 1 -> "middle"; else -> "bottom"
        }
    }

    private fun advance() {
        if (!prerequisite) index++
        prerequisite = false
        clearChoices()
    }

    fun imageSaved(node: FlowNode, stamp: WindowStamp) {
        savedImage = node to stamp
        advance()
    }

    fun draw(label: (String) -> Unit, button: (String, suspend () -> Unit) -> Unit, image: () -> Unit,
             condition: (String, suspend (MissingTargetCondition) -> Unit) -> Unit) {
        savedImage?.let { (node, stamp) ->
            label("Image step saved.")
            button("Test the saved image tap") {
                success(runImage(node, stamp))
                savedImage = null
                if (index < steps.size) { delay(650); inspect() }
            }
            button("Continue without testing") { savedImage = null; inspect() }
            return
        }
        if (index == steps.size) { label("All requested steps are saved."); return }
        label("Step ${index + 1} of ${steps.size} · ${if (prerequisite) "Choose a tap to reach the next screen" else step.description}")
        if (step.action == GuideAction.IMAGE && !prerequisite) {
            image()
            return
        }
        if (prerequisite || input || step.action in setOf(GuideAction.TAP, GuideAction.QUERY, GuideAction.READ_TEXT)) {
            val selectedText = text
            val selected = chosen
            if (selectedText != null) {
                label("Use “${selectedText.text.take(180)}”? Replay reads the current text from this ${if (scan?.sourceFor(selectedText)?.path == null) "element" else "position in the screen layout"}.")
                button("Save text source") { saveSource(selectedText) }
            } else if (selected != null) {
                label("Use “${selected.selector.title.take(120)}” at the ${position(selected.bounds)}?")
                button(if (prerequisite || step.action == GuideAction.TAP) "Save and tap" else if (input) "Save input field" else "Save and search") {
                    confirmControl(selected)
                }
                if (prerequisite || step.action == GuideAction.TAP) condition(selected.selector.title) { rule ->
                    confirmControl(selected, ifMissing = rule)
                }
                if (!prerequisite && input && (step.action != GuideAction.INPUT_VALUE || preview.contains(key)))
                    button("Save and enter text now") { confirmControl(selected, testInput = true) }
            } else {
                val read = !prerequisite && step.action == GuideAction.READ_TEXT
                val total = if (read) texts.size else controls.size
                label(if (total == 0) "Check this screen or record a tap to reach the target." else "Which ${if (read) "text" else "control"} should I use?")
                for (i in page * 4 until minOf(page * 4 + 4, total)) {
                    if (read) button("${texts[i].text.take(100)} · ${position(texts[i].bounds)}") { text = texts[i] }
                    else button("${controls[i].selector.title.take(100)} · ${position(controls[i].bounds)}") { chosen = controls[i] }
                }
                if (page > 0) button("Previous choices") { page-- }
                if ((page + 1) * 4 < total) button("More choices") { page++ }
            }
            if (selected != null || selectedText != null) button("Choose another") { chosen = null; text = null }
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

    private suspend fun saveSource(selected: VisibleText) {
        val previous = requireNotNull(scan)
        val source = previous.sourceFor(selected)
        val fresh = RecorderWindow.scan(pkg(), previous.stamp, readText = true)
        check(fresh.textAt(source)?.text == selected.text) { "The text changed. Check this screen again." }
        append(ScreenMLNode(label = "Read ${step.value}", mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedTextSource = source, outputContextKey = key))
        preview.put(key, selected.text)
        advance(); inspect()
    }

    private suspend fun confirmControl(control: RecorderControl, testInput: Boolean = false, ifMissing: MissingTargetCondition? = null) {
        val previous = requireNotNull(scan)
        val selector = control.selector
        val tap = prerequisite || step.action == GuideAction.TAP
        val node = if (tap || step.action == GuideAction.QUERY) {
            ScreenMLNode(label = if (tap) "Tap ${selector.title}" else "Search for ${step.value}",
                mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector,
                recordedSearchQuery = if (tap) null else step.value, ifMissing = ifMissing)
        } else InputNode(label = step.description, inputSource = when (step.action) {
            GuideAction.INPUT_VALUE -> InputSource.FromContext(key)
            GuideAction.INPUT_CLIPBOARD -> InputSource.Clipboard
            else -> InputSource.Static(step.value)
        }, recordedField = selector)
        val fresh = RecorderWindow.scan(pkg(), previous.stamp)
        if (node is InputNode) {
            check(fresh.field(selector) != null) { "The selected field changed. Check again." }
            if (testInput) success(InputExecutor().execute(node, preview))
        } else {
            hide()
            success(RecordedTapRunner.run(node, expected = fresh.stamp))
        }
        append(node)
        advance()
        if (node is ScreenMLNode) delay(650)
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
        append(node)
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

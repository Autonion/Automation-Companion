package com.autonion.automationcompanion

import android.app.UiAutomation
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.engine.FlowGraphTraversal
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.executors.DelayNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.executors.RepeatNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in review only. Never opens the target app, executes an action or saves a flow. */
class RecurringActionDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val ui by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }
    private val prompt = mutableStateOf("")
    private val shorts = "Play YouTube shorts, scroll every 10 seconds"

    private fun server(): RecorderModel {
        assumeTrue(InstrumentationRegistry.getArguments().getString("recurring") == "yes" &&
            Build.VERSION.SDK_INT >= 34 && Build.HARDWARE in setOf("ranchu", "goldfish"))
        val model = checkNotNull(RecorderModel.selected(app))
        check(model.mode == InferenceMode.SERVER_LLM)
        return model
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        ui.clearCache()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.packageName != app.packageName) return
            add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        ui.rootInActiveWindow?.let(::visit)
    }

    private fun await(label: String, click: Boolean = false) {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            val visible = nodes()
            val item = visible.firstOrNull { it.text?.toString() == label }
            if (item != null && (!click || generateSequence(item) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)) return
            if (item == null && label == "Review answer") {
                visible.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
            SystemClock.sleep(180)
        }
        error("Missing $label on recorder sheet. Visible labels: " + nodes().mapNotNull { it.text?.take(50) }.take(18))
    }

    private fun enter(value: String) {
        val data = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        check(nodes().last { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data))
        await("Review answer", click = true)
    }

    private fun capture(name: String) {
        SystemClock.sleep(500)
        check(ui.rootInActiveWindow?.packageName == app.packageName)
        val bitmap = ui.takeScreenshot()
        try {
            File(app.cacheDir, "recurring-$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }

    @Test fun countAndUnlimitedInRealReviewSheet() {
        server()
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scene ->
            scene.onActivity { host ->
                val editor = ViewModelProvider(host)[FlowEditorViewModel::class.java]
                editor.initialize("new")
                host.setContent {
                    AppTheme {
                        key(prompt.value) { RecorderSetup(editor, prompt.value, null) {} }
                    }
                }
            }
            fun ask(text: String) {
                scene.onActivity { prompt.value = text }
                await(text)
                await("Ollama · Connected")
                await("Ask assistant", click = true)
                await("Allow for this recording", click = true)
            }
            ask(shorts)
            await("Until stopped")
            capture("question")
            await("Until stopped", click = true)
            await("Review answer", click = true)
            await("Tap Shorts")
            await("Repeat the remaining steps until stopped")
            await("Wait 10 seconds")
            await("Swipe up")
            capture("plan")
            ask("In YouTube use the search icon every twelve seconds")
            await("Until stopped")
            enter("3")
            await("Repeat the remaining steps 3 times")
            await("Wait 12 seconds")
            await("Tap search")
            ask("In YouTube, tap Refresh every few seconds")
            await("How many seconds should I wait before each action?")
            enter("five")
            await("Until stopped")
            enter("0")
            await("Enter a positive number or choose Until stopped.")
            enter("three")
            await("Repeat the remaining steps 3 times")
            await("Wait 5 seconds")
            await("Tap Refresh")
            ask("In YouTube, swipe every 7 seconds")
            await("Which way should I swipe in YouTube? Enter up, down, left or right.")
            enter("left")
            await("Until stopped")
            enter("twice")
            await("Repeat the remaining steps 2 times")
            await("Wait 7 seconds")
            await("Swipe left")
            ask("Play something on YouTube every minute")
            await("What would you like to play or search for?")
            enter("Rain sounds")
            await("Until stopped")
            enter("twice")
            await("Repeat the remaining steps 2 times")
            await("Wait 60 seconds")
            await("Search for “Rain sounds”")
            await("Choose a result to open")
            ask("Open YouTube Shorts and swipe to the next short every 5 seconds for 4 times")
            await("Tap Shorts")
            await("Repeat the remaining steps 4 times")
            await("Wait 5 seconds")
            await("Swipe up")
        }
    }

    @Test fun replayTimedShortsPlanWithRecordingGestureSink() = runBlocking<Unit> {
        server()
        val assistant = RecorderAssistant { _, _ -> error("Unexpected inference") }
        val question = runCatching { assistant.interpret(shorts, "YouTube") }.exceptionOrNull() as OpeningQuestion
        val plan = question.answer("2").steps
        check(plan.first() == GuideStep(GuideAction.TAP, "Shorts"))
        // Stand in for the approved Shorts control. No touch or app launch is dispatched.
        val setup = StartNode(label = "Shorts")
        val sequence = listOf(setup) + plan.drop(1).map { it.toGestureOrTimingNode("com.google.android.youtube") }
        val graph = FlowGraph(name = "Test only", nodes = sequence,
            edges = sequence.zipWithNext { from, to -> FlowEdge(fromNodeId = from.id, toNodeId = to.id) })
        val context = FlowContext(graph)
        val swipes = mutableListOf<Long>()
        var setupCount = 0
        val started = SystemClock.elapsedRealtime()
        val outcome = kotlinx.coroutines.withTimeout(40000) {
            FlowGraphTraversal(graph, context, executeNode = { node ->
                when (node) {
                    is StartNode -> { setupCount++; NodeResult.Success }
                    is RepeatNode -> RepeatNodeExecutor().execute(node, context)
                    is DelayNode -> DelayNodeExecutor().execute(node, context)
                    is GestureNode -> {
                        check(node.recordedSwipe == RecordedSwipe("com.google.android.youtube", "up"))
                        swipes += SystemClock.elapsedRealtime() - started
                        NodeResult.Success
                    }
                    else -> error("Unexpected step")
                }
            }).run(setup)
        }
        check(outcome == FlowExecutionState.Completed && setupCount == 1 && swipes.size == 2)
        check(swipes.first() >= 9950 && swipes.last() - swipes.first() >= 9950)
        android.util.Log.i("RepeatCheck", "Setup once, swipe events at $swipes ms")
    }

    @Test fun naturalLanguageViaSelectedOllama() = runBlocking {
        val model = server()
        var calls = 0
        val assistant = RecorderAssistant { system, words ->
            calls++
            model.reply(app, system, words)
        }
        val failure = runCatching {
            assistant.interpret("In YouTube take me back to the Home tab every twelve seconds", "YouTube")
        }.exceptionOrNull()
        val question = failure as? OpeningQuestion ?: throw IllegalStateException("No clarification requested", failure)
        check(calls == 1)
        check(question.repeatCount) { question.question }
        val plan = question.answer("3").steps
        check(plan.map { it.action } == listOf(GuideAction.REPEAT, GuideAction.WAIT, GuideAction.TAP)) { "Unexpected steps $plan" }
        check(plan[0].amount == 3 && plan[1].amount == 12 && plan[2].value.contains("home", true))
    }
}

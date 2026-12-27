package com.autonion.automationcompanion

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.semantic_automation.ui.SemanticAutomationActivity
import com.autonion.automationcompanion.features.system_context_automation.app_specific.ui.AppSpecificConfigActivity
import com.autonion.automationcompanion.features.system_context_automation.location.ui.SlotConfigActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Opt in on a disposable emulator with -e continuity fold, rotate, resize or split. */
class AdaptiveContinuityTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val ui get() = inst.uiAutomation
    private val mode = InstrumentationRegistry.getArguments().getString("continuity")
    private var started = false

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd))
        .bufferedReader().use { it.readText().trim() }

    private fun waitFor(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(180)
        }
        error("Missing $description in $mode at " + shell("wm size"))
    }

    private fun nodes() = buildList<Node> {
        // The accessibility cache can still represent the previous pane after
        // rotation or a Compose scroll even after the animation has stopped.
        if (Build.VERSION.SDK_INT >= 33) ui.clearCache()
        fun visit(node: Node) {
            if (node.isVisibleToUser && node.packageName == app.packageName) add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        ui.rootInActiveWindow?.let(::visit)
    }
    private fun has(text: String) = nodes().any { it.text?.toString() == text || it.contentDescription?.toString() == text }
    private fun press(text: String) = waitFor(text) {
        val item = nodes().lastOrNull { it.text?.toString() == text || it.contentDescription?.toString() == text }
        generateSequence(item) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
            ?.performAction(Node.ACTION_CLICK) == true
    }
    private fun enter(value: String, index: Int = 0) {
        waitFor("editable field $index") {
            val field = nodes().filter { it.isEditable }.getOrNull(index) ?: return@waitFor false
            field.performAction(Node.ACTION_CLICK)
            field.performAction(Node.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            })
        }
        waitFor(value) { has(value) }
    }

    @Before fun prepare() {
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish") && Build.VERSION.SDK_INT >= 34 &&
            mode in listOf("fold", "rotate", "split", "resize"))
        if (mode == "fold") {
            val states = shell("cmd device_state print-states")
            assumeTrue("identifier=0, name='CLOSED'" in states && "identifier=2, name='OPENED'" in states)
        }
        started = true
        if (mode != "split") change(false)
    }
    @After fun restore() {
        if (!started) return
        when (mode) {
            "fold" -> shell("cmd device_state state reset")
            "rotate" -> shell("wm user-rotation free")
            "resize" -> shell("wm size reset")
        }
    }

    private fun change(wide: Boolean) {
        when (mode) {
            "fold" -> {
                val state = if (wide) "2" else "0"
                shell("cmd device_state state $state")
                waitFor("posture $state") { shell("cmd device_state print-state") == state }
                SystemClock.sleep(1500)
                shell("input keyevent KEYCODE_WAKEUP")
                shell("wm dismiss-keyguard")
            }
            "rotate" -> shell("wm user-rotation lock " + if (wide) "1" else "0")
            "resize" -> shell("wm size " + if (wide) "1920x1600" else "1040x1800")
        }
        SystemClock.sleep(1000)
    }

    private fun <T : android.app.Activity> ActivityScenario<T>.window(): Rect {
        var bounds = Rect()
        onActivity { bounds = it.windowManager.currentWindowMetrics.bounds }
        return bounds
    }
    private fun <T : android.app.Activity> ActivityScenario<T>.roundTrip(checkState: () -> Unit) {
        val initial = window()
        change(true)
        waitFor("changed window") { window() != initial }
        checkState()
        change(false)
        waitFor("original window") { window() == initial }
        checkState()
    }

    @Test fun unsavedLocationSurvivesBothDirections() {
        assumeTrue(mode != "split")
        ActivityScenario.launch(SlotConfigActivity::class.java).use { scenario ->
            enter("12.345")
            enter("-67.89", 1)
            scenario.roundTrip { waitFor("coordinates") { has("12.345") && has("-67.89") } }
        }
    }

    private fun ActivityScenario<SemanticAutomationActivity>.editor(block: (FlowEditorViewModel) -> Unit) {
        onActivity { block(ViewModelProvider(it)[FlowEditorViewModel::class.java]) }
    }

    private fun startEditor() = ActivityScenario.launch<SemanticAutomationActivity>(
        Intent(app, SemanticAutomationActivity::class.java).putExtra("command", "Original request")
    )

    @Test fun recorderPromptAndUnsavedFlowNameSurviveBothDirections() {
        assumeTrue(mode != "split")
        startEditor().use { scenario ->
            waitFor("initial prompt") { has("Original request") }
            // Without a model the request is read-only. Exercise the editable manual
            // app search in that case, without setting up a provider or sending text.
            val guided = nodes().any { it.isEditable }
            if (!guided) press("Choose an app manually")
            val text = if (guided) "Scroll through books" else "Calculator"
            enter(text)
            scenario.roundTrip { waitFor("recording draft") { has(text) } }
            press("Return to Flow Builder")
            press("Edit Flow Name")
            enter("Reading list")
            if (mode == "fold") waitFor("on-screen keyboard") { shell("dumpsys input_method").contains("mInputShown=true") }
            scenario.roundTrip { waitFor("unsaved name") { has("Reading list") && has("Save") } }
            press("Save")
            // A wide editor keeps the node library's search field on screen.
            // Verify the title left the dialog and is now rendered in the toolbar.
            waitFor("renamed flow in toolbar") {
                nodes().any { !it.isEditable && it.text?.toString() == "Reading list" }
            }
            scenario.editor { assertEquals("Reading list", it.state.value.graph.name) }
        }
    }

    @Test fun appPickerKeepsSearchAndRoutesResultsToTriggerAndAction() {
        assumeTrue(mode != "split")
        val pkg = app.packageName
        val label = app.applicationInfo.loadLabel(app.packageManager).toString()
        fun chooseApp(wide: Boolean) {
            press("Select App")
            enter(pkg)
            change(wide)
            waitFor("picker search after window change") {
                nodes().any { it.isEditable && it.text?.toString() == pkg }
            }
            press(label)
        }
        fun scrollTo(label: String, matches: (Node) -> Boolean = { it.text?.toString() == label }) {
            // Let the section expand before scrolling so the action row is stationary.
            ui.waitForIdle(450, 5_000)
            waitFor(label) {
                val rows = nodes()
                if (rows.any(matches)) return@waitFor true
                rows.firstOrNull { it.isScrollable }?.performAction(Node.ACTION_SCROLL_FORWARD)
                ui.waitForIdle(450, 5_000)
                false
            }
        }
        ActivityScenario.launch(AppSpecificConfigActivity::class.java).use { scenario ->
            val original = scenario.window()
            chooseApp(true)
            waitFor("selected trigger package") { has(pkg) && scenario.window() != original }
            // Compose can expose the accessible name as a child of the toggle.
            fun switch(node: Node) = generateSequence(node) { it.parent }.firstOrNull { it.isCheckable && it.isClickable }
            scrollTo("App Action switch") { it.contentDescription?.toString() == "App Action" && switch(it) != null }
            val toggle = nodes().first { it.contentDescription?.toString() == "App Action" }
            assertTrue(requireNotNull(switch(toggle)).performAction(Node.ACTION_CLICK))
            scrollTo("Select App")
            chooseApp(false)
            waitFor("return from app picker") { !has("Select App") && scenario.window() == original }
            scrollTo("Action Type")
            waitFor("selected action label") { has(label) }
        }
    }

    @Test fun splitScreenPreservesSelectionAndZoom() {
        assumeTrue(mode == "split")
        // Tablet Settings can start a second pane after the editor takes focus.
        // Use the test companion's single activity as the other split task.
        val companion = inst.context.packageName
        shell("am start -W -n $companion/${RecorderFixtureActivity::class.java.name}")
        waitFor("companion task") { ui.rootInActiveWindow?.packageName == companion }
        startEditor().use { scenario ->
            press("Return to Flow Builder")
            waitFor("canvas") { has("Fit graph") }
            val initial = scenario.window()
            var task = 0
            var selected = ""
            scenario.onActivity { task = it.taskId }
            scenario.editor {
                selected = requireNotNull(it.state.value.graph.findStartNode()).id
                it.updateCanvasTransform(Offset(160f, 250f), 1.18f)
                it.selectNode(selected)
            }
            val cmd = "dumpsys activity service SystemUIService WMShell splitscreen "
            fun verify(split: Boolean) {
                waitFor("split=$split") {
                    var inSplit = false
                    scenario.onActivity { inSplit = it.isInMultiWindowMode }
                    inSplit == split && (initial != scenario.window()) == split
                }
                waitFor("node inspector") { has("Done") }
                scenario.editor {
                    assertEquals(selected, it.state.value.selectedNodeId)
                    assertEquals(1.18f, it.state.value.canvasZoom, .001f)
                }
            }
            try {
                shell(cmd + "moveToSideStage $task 1")
                verify(true)
            } finally {
                shell(cmd + "exitSplitScreen $task")
            }
            verify(false)
        }
    }
}

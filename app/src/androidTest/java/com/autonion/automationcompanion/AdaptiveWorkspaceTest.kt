package com.autonion.automationcompanion

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.ConnectionState
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus
import com.autonion.automationcompanion.features.cross_device_automation.presentation.*
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.data.DesktopFlowManifest
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorScreen
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListScreen
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListViewModel
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in screenshot and navigation fixture. No network session, remote keys or action execution. */
class AdaptiveWorkspaceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val ui get() = inst.uiAutomation
    private val args = InstrumentationRegistry.getArguments()
    private val label get() = args.getString("workspace") ?: ""
    private val dark = mutableStateOf(false)
    private val screen = mutableIntStateOf(0)

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        fun visit(n: AccessibilityNodeInfo) {
            add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let(::visit)
        }
        ui.rootInActiveWindow?.let(::visit)
    }
    private fun waitFor(name: String, tap: Boolean = false) {
        val until = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < until) {
            val visible = nodes()
            val n = visible.firstOrNull { it.text?.toString() == name }
                ?: visible.firstOrNull { it.contentDescription?.toString() == name }
            if (n != null && (!tap || generateSequence(n) { it.parent }.firstOrNull { it.isClickable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)) return
            if (n == null && name in listOf("If missing", "Screen-off controls", "Choose a trigger", "Social site opens")) {
                visible.firstOrNull { n ->
                    n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id }
                }?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
            }
            SystemClock.sleep(220)
        }
        error("Missing $name. Visible: " + nodes().mapNotNull { it.text ?: it.contentDescription }.take(28))
    }
    private fun capture(tag: String, expected: String) {
        waitFor(expected)
        if (args.getString("details") == "yes" && tag !in setOf("devices", "remote", "mapped", "recovery", "triggers", "flows", "ask")) return
        if (label.startsWith("Fold") && tag !in setOf("canvas","node","devices","edit","remote","rules")) return
        if (args.getString("shots") != "yes") return
        SystemClock.sleep(350)
        val shot = checkNotNull(ui.takeScreenshot())
        val image = if (shot.width > 1360) {
            Bitmap.createScaledBitmap(shot, 1360, shot.height * 1360 / shot.width, true).also { shot.recycle() }
        } else shot
        val name = "workspace-$label-${if (dark.value) "dark" else "light"}-$tag.png"
        File(ctx.cacheDir, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun previewAndNavigate() {
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish") && label.matches(Regex("[a-zA-Z0-9]+")))
        val manager = CrossDeviceAutomationManager.getInstance(ctx)
        assumeTrue(!manager.isFeatureEnabled() && manager.deviceAuthManager.rememberedDevices().isEmpty())
        val repo = FlowRepository(ctx)
        val steps = listOf(StartNode(label = "Open YouTube", position = NodePosition(0f, 0f)), DelayNode(label = "Wait for Search", position = NodePosition(0f, 295f)),
            InputNode(label = "Type One Piece", position = NodePosition(0f, 590f), inputSource = InputSource.Static("One Piece")),
            VisualTriggerNode(label = "Play the video", position = NodePosition(0f, 885f)),
            DelayNode(label = "Wait and retry", position = NodePosition(0f, 1180f)))
        val graph = FlowGraph(name = "One Piece search", nodes = steps, edges = steps.zipWithNext().map { (a, b) ->
            FlowEdge(fromNodeId = a.id, toNodeId = b.id, isFailurePath = a is VisualTriggerNode,
                condition = if (a is VisualTriggerNode) EdgeCondition.IfNotImageFound(a.outputContextKey) else null)
        } + FlowEdge(fromNodeId = steps.last().id, toNodeId = steps[3].id))
        val pc = Device(name = "Studio PC", ipAddress = "192.0.2.1", port = 1, isPaired = true,
            connectionState = ConnectionState.CONNECTED, status = DeviceStatus.ONLINE)
        val rule = desktopRule(null, "Quiet meetings", "Meeting", "", listOf(ConfiguredAction.Dnd(true)), true)
        val tips = ctx.getSharedPreferences("autonion_onboarding", 0)
        val oldTip = tips.getBoolean("has_seen_tip_cross_device", false)
        try {
            repo.save(graph)
            runBlocking {
                manager.deviceRepository.addOrUpdateDevice(pc)
                manager.ruleRepository.addRule(rule)
            }
            tips.edit().putBoolean("has_seen_tip_cross_device", true).apply()
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
                lateinit var editor: FlowEditorViewModel
                scenario.onActivity { host ->
                    val models = ViewModelProvider(host)
                    editor = models[FlowEditorViewModel::class.java]
                    editor.initialize(graph.id)
                    val list = models[FlowListViewModel::class.java]
                    // Seed only the test view model, never start a LAN listener.
                    ViewModelProvider(host, object : androidx.lifecycle.ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                            DeviceManagementViewModel(manager, initialEnabled = true) as T
                    })[DeviceManagementViewModel::class.java]
                    host.setContent {
                        val mode = if (dark.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                        val config = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                        }
                        CompositionLocalProvider(LocalConfiguration provides config) {
                            AppTheme(dark.value) {
                                when (screen.intValue) {
                                    0 -> FlowListScreen(list, {}, {}, {}, {}, {})
                                    1 -> FlowEditorScreen(editor, onBack = {})
                                    2 -> CrossDeviceAutomationScreen {}
                                    else -> Column {
                                        var active by remember { mutableStateOf(true) }
                                        RemoteControls(active, true, {}) { active = false }
                                        var running by remember { mutableStateOf(false) }
                                        DesktopFlowCard(DesktopFlowManifest("test", "Presentation", nodeCount = 4),
                                            pc.name, running, running, null, { running = true }, { running = false })
                                    }
                                }
                            }
                        }
                    }
                }
                for (night in listOf(false, true)) {
                    inst.runOnMainSync { dark.value = night; screen.intValue = 0; editor.selectNode(null) }
                    capture("library", "Search flows")
                    inst.runOnMainSync { screen.intValue = 1 }
                    capture("canvas", "Fit graph")
                    inst.runOnMainSync { editor.selectNode(steps[3].id) }
                    capture("node", "Close settings")
                    if (args.getString("details") == "yes") {
                        waitFor("If missing", true)
                        capture("recovery", "Apply")
                        waitFor("Apply", true)
                        SystemClock.sleep(450)
                        check(editor.state.value.graph.recoveryOptions(steps[3])?.action == RecoveryAction.Wait)
                        check(editor.state.value.graph.recoveryOptions(steps[3])?.retries == null)
                    }
                    waitFor("Done", true)
                    inst.runOnMainSync { editor.selectEdge(graph.edges[3].id) }
                    capture("edge", "Cancel")
                    inst.runOnMainSync { editor.selectEdge(null); screen.intValue = 2 }
                    capture("devices", "Cross-Device Sync")
                    waitFor("Hardware Remote", true)
                    capture("remote", "Start Remote")
                    if (args.getString("details") == "yes") {
                        waitFor("Volume up", true)
                        waitFor("Single tap", true)
                        waitFor("Up Arrow", true)
                        waitFor("Send Up Arrow")
                        waitFor("Volume up", true)
                        capture("mapped", "Up Arrow")
                    }
                    waitFor("Screen-off controls")
                    waitFor("Start Remote")
                    waitFor("Close", true)
                    SystemClock.sleep(450)
                    waitFor("Rules", true)
                    capture("rules", "Quiet meetings")
                    waitFor("Quiet meetings", true)
                    capture("edit", "Save rule")
                    waitFor("Save rule", true)
                    waitFor("New rule", true)
                    capture("new", "Choose a trigger")
                    waitFor("Choose a trigger", true)
                    capture("triggers", "Social site opens")
                    waitFor("Social site opens", true)
                    SystemClock.sleep(400)
                    waitFor("Flows", true)
                    capture("flows", "Desktop Flows")
                    waitFor("Ask", true)
                    capture("ask", "Ask your desktop")
                    inst.runOnMainSync { screen.intValue = 3 }
                    waitFor("Remote active")
                    waitFor("Stop", true)
                    waitFor("Use your phone’s volume buttons as keyboard shortcuts.")
                    waitFor("Run on Desktop", true)
                    waitFor("Stop Flow", true)
                    waitFor("Run on Desktop")
                }
            }
        } finally {
            if (!oldTip) tips.edit().remove("has_seen_tip_cross_device").commit()
            runBlocking {
                manager.deviceRepository.removeDevice(pc.id)
                manager.ruleRepository.deleteRule(rule.id)
            }
            repo.delete(graph.id)
        }
    }
}

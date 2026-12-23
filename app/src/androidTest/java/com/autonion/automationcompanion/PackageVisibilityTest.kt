package com.autonion.automationcompanion

import android.app.UiAutomation
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.automation.actions.models.AppActionType
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.ui.loadInstalledApps
import com.autonion.automationcompanion.core.settings.ExclusionManager
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.actions.ActionExecutor
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleAction
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.executors.LaunchAppNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.executors.StartNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.AutomationService
import com.autonion.automationcompanion.features.semantic_automation.core.AppLauncher
import com.autonion.automationcompanion.features.system_context_automation.app_specific.engine.AppSpecificAutomationEngine
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.SendHelper
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Opt-in only. Install three synthetic targets with MAIN/LAUNCHER, MAIN/INFO and no filters. */
class PackageVisibilityTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val normal = "com.autonion.i2.visible"
    private val info = "com.autonion.i2.details"
    private val hidden = "com.autonion.i2.hidden"
    private val ui by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }
    private val baseline get() = args.getString("inventory") == "broad"

    @Before fun isolated() {
        assumeTrue(context.packageName.endsWith(".lanpreview") && args.getString("inventory") in setOf("broad","scoped"))
        val manifest = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertEquals(baseline, manifest.requestedPermissions.orEmpty().contains("android.permission.QUERY_ALL_PACKAGES"))
        ExclusionManager.initialize(context)
    }

    @Test fun pickerAndRecorder() = runBlocking {
        val picker = loadInstalledApps(context).map { it.packageName }.toSet()
        val manual = installedLaunchApps(context).map { it.packageName }.toSet()
        val guided = installedLaunchApps(context, assisted = true).map { it.packageName }.toSet()
        Log.i("I2Test", "sdk=${Build.VERSION.SDK_INT} broad=$baseline picker=${picker.size} manual=${manual.size} guided=${guided.size} visible=${normal in picker} info=${info in picker} hidden=${hidden in picker}")
        assertTrue(normal in picker)
        assertTrue(info in picker)
        if (baseline) assertTrue(hidden in picker)
        assertTrue(normal in manual)
        assertFalse(info in manual || hidden in manual)
        assertEquals(Build.VERSION.SDK_INT >= 34, normal in guided)
        assertTrue(AppLauncher.hasExactApp(context, "Iota visible"))
        assertTrue(AppLauncher.hasExactApp(context, normal))
        assertNotNull(context.packageManager.getLaunchIntentForPackage(info))
        assertNull(context.packageManager.getLaunchIntentForPackage(hidden))
        assertFalse(AppLauncher.hasExactApp(context, "com.autonion.i2.absent"))
        assertTrue(runCatching { context.packageManager.getPackageInfo("com.android.settings", 0) }.isSuccess)
    }

    @Test fun exclusionAndSavedReference() = runBlocking {
        val file = context.filesDir.resolve("i2-app-reference.json")
        if (baseline) {
            val graph = FlowGraph(name = "Test", nodes = listOf(StartNode(appPackageName = normal), LaunchAppNode(appPackageName = info)))
            file.writeText(Json.encodeToString(graph))
            ExclusionManager.addPackage(context, hidden)
        }
        assertTrue(ExclusionManager.isExcluded(hidden))
        try {
            ExclusionManager.addPackage(context, normal)
            assertFalse(installedLaunchApps(context, assisted = true).any { it.packageName == normal })
        } finally {
            ExclusionManager.removePackage(context, normal)
        }
        val graph = Json.decodeFromString<FlowGraph>(file.readText())
        assertEquals(normal, (graph.nodes[0] as StartNode).appPackageName)
        assertEquals(info, (graph.nodes[1] as LaunchAppNode).appPackageName)
        launch(normal) { assertEquals(NodeResult.Success, StartNodeExecutor(context).execute(graph.nodes[0], FlowContext(graph))) }
        launch(info) { assertEquals(NodeResult.Success, LaunchAppNodeExecutor(context).execute(graph.nodes[1], FlowContext(graph))) }
        assertTrue(LaunchAppNodeExecutor(context).execute(LaunchAppNode(appPackageName = hidden), FlowContext()) is NodeResult.Failure)
    }

    private suspend fun launch(target: String, action: suspend () -> Unit) {
        ActivityScenario.launch(LocationSlotsActivity::class.java).use {
            waitFor(context.packageName)
            action()
            waitFor(target)
            delay(450)
            check(ui.rootInActiveWindow?.packageName?.toString() == target)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent BACK")).use { it.readBytes() }
            waitFor(context.packageName)
        }
    }

    private suspend fun waitFor(pkg: String) {
        val deadline = SystemClock.elapsedRealtime() + 7000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (ui.rootInActiveWindow?.packageName?.toString() == pkg) return
            delay(100)
        }
        fail("Expected fixture or preview in foreground: $pkg")
    }

    @Test fun desktopAndSystemLaunch() = runBlocking {
        val manager = CrossDeviceAutomationManager.getInstance(context)
        val executor = ActionExecutor(context, manager.networkingManager)
        launch(normal) { executor.execute(RuleAction("launch_app", mapOf("package_name" to normal))) }
        launch(normal) { SendHelper.executeClaimedSystemActions(context, Slot(triggerType = "APP",
            actions = listOf(AutomationAction.AppAction(normal, AppActionType.LAUNCH)))) }
    }

    @Test fun savedAppOpenAndCloseRules() = runBlocking {
        val dao = AppDatabase.get(context).slotDao()
        for (whenToRun in TriggerConfig.App.TriggerOn.entries) {
            val config = TriggerConfig.App(hidden, "Iota hidden", whenToRun)
            val slot = Slot(triggerType = "APP", triggerConfigJson = Json.encodeToString<TriggerConfig>(config),
                actions = listOf(AutomationAction.AppAction(normal, AppActionType.LAUNCH)))
            val key = dao.insert(slot)
            try {
                val engine = AppSpecificAutomationEngine(context)
                val service = AutomationService()
                fun switch(pkg: String) {
                    val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                    event.packageName = pkg
                    engine.onEvent(service, event)
                }
                launch(normal) {
                    switch(hidden)
                    if (whenToRun == TriggerConfig.App.TriggerOn.CLOSE) switch(info)
                }
            } finally {
                dao.getById(key)?.let { dao.delete(it) }
            }
        }
    }
}

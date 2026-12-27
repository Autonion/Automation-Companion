package com.autonion.automationcompanion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.data.DeviceAuthManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.model.FlowEdge
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import com.autonion.automationcompanion.features.flow_automation.model.InputSource
import com.autonion.automationcompanion.features.flow_automation.model.StartNode
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run with -e sdkUpgrade seed on target 36, then -e sdkUpgrade verify after adb install -r.
 * Use the same signed test companion and an otherwise empty API 37 emulator in both runs.
 */
class TargetSdkUpgradeTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val desktop = "sdk-upgrade-desktop"
    private val pin = "a".repeat(64)
    private val endpoint = "https://127.0.0.1:18888"
    private val graph = FlowGraph(
        id = "sdk-upgrade", name = "Saved flow", createdAt = 1000L, updatedAt = 2000L,
        nodes = listOf(
            StartNode(id = "start", appPackageName = "example.fixture"),
            InputNode(id = "input", inputSource = InputSource.Static("sample"))
        ),
        edges = listOf(FlowEdge(id = "edge", fromNodeId = "start", toNodeId = "input"))
    )
    private val schedule = Slot(
        triggerType = "TIME_OF_DAY",
        triggerConfigJson = """{"type":"time_of_day","hour":11,"minute":10}""",
        actions = emptyList(), enabled = false
    )

    @Test fun preservesSavedDataAndRechecksAccess() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("sdkUpgrade")
        assumeTrue(phase in listOf("seed", "verify") && Build.VERSION.SDK_INT == 37 &&
            Build.HARDWARE in setOf("goldfish", "ranchu") &&
            app.packageName == "com.autonion.automationcompanion")
        val seed = phase == "seed"
        assertEquals(if (seed) 36 else 37, app.applicationInfo.targetSdkVersion)
        val prefs = app.getSharedPreferences("sdk_upgrade_test", 0)
        val flows = FlowRepository(app)
        val draft = graph.copy(name = "Unfinished draft")
        val auth = DeviceAuthManager(app)
        val models = LocalServerLLMEngine.getInstance(app)
        val slots = AppDatabase.get(app).slotDao()
        if (seed) {
            check(!prefs.contains("slot") && flows.listAll().isEmpty() && flows.listDrafts().isEmpty())
            check(auth.rememberedDevices().isEmpty() && models.serverUrl.value.isBlank())
            flows.save(graph)
            flows.checkpoint(draft)
            assertTrue(auth.saveTrust(desktop, pin, "synthetic"))
            auth.markAgentPaired(desktop, "synthetic-helper")
            auth.rememberDevice(Device(
                id = desktop, name = "Upgrade fixture", ipAddress = "192.168.10.10", port = 4546,
                agentId = desktop, isSelected = true, isPaired = true, tlsFingerprint = pin
            ))
            models.setServerUrl(endpoint)
            models.setModel("fixture:local")
            assertTrue(prefs.edit().putLong("slot", slots.insert(schedule)).commit())
        }
        val id = prefs.getLong("slot", -1)
        assertTrue(id > 0)
        assertEquals(schedule.copy(id = id), slots.getById(id))
        assertEquals(graph, flows.load(graph.id))
        assertEquals(draft, flows.draft(graph.id))
        assertEquals(endpoint, models.serverUrl.value)
        assertEquals("fixture:local", models.selectedModelName.value)
        assertEquals("synthetic", auth.trustedSecret(desktop, pin))
        val restored = auth.rememberedDevices().single()
        assertTrue(restored.isSelected && restored.isPaired)
        assertEquals(pin, restored.tlsFingerprint)
        assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS))
        // Trust must survive the update, but a cached address is not a network grant.
        assertEquals(!seed, DesktopLan.scoped(app))
        assertEquals(seed, DesktopLan.canConnect(app, restored))
        if (!seed) assertFalse(DesktopLan.canUseAddress(app))
    }
}

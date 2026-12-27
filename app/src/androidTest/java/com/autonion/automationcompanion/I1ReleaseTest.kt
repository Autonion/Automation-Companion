package com.autonion.automationcompanion

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import com.autonion.automationcompanion.features.cross_device_automation.AgentVersion
import com.autonion.automationcompanion.features.cross_device_automation.presentation.AgentReleaseNotice
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.data.DeviceAuthManager
import com.autonion.automationcompanion.features.cross_device_automation.data.InMemoryDeviceRepository
import com.autonion.automationcompanion.features.cross_device_automation.domain.*
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.NetworkingManager
import com.autonion.automationcompanion.features.flow_automation.data.ListFlowsRequest
import com.autonion.automationcompanion.features.flow_automation.data.TriggerFlowRequest
import com.autonion.automationcompanion.features.system_context_automation.location.LOCATION_DISCLOSURE
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class I1ReleaseTest {
    private val args = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun isolated() {
        assumeTrue(Build.MODEL.contains("sdk", true) && args.getString("disposable") == "true")
    }

    private val ui by lazy {
        InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            .apply { serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS } }
    }

    private suspend fun find(label: String): AccessibilityNodeInfo {
        val visible = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.packageName == context.packageName && node.isVisibleToUser) visible.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        val deadline = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < deadline) {
            delay(150)
            if (Build.VERSION.SDK_INT >= 33) ui.clearCache()
            visible.clear()
            ui.windows.forEach { it.root?.let(::visit) }
            visible.firstOrNull { it.text?.toString() == label }?.let { return it }
        }
        error("Could not find ${label.take(30)} in ${visible.mapNotNull { it.text?.take(30) }}")
    }
    private suspend fun press(label: String) {
        val control = generateSequence(find(label)) { it.parent }.first { it.isClickable && it.isEnabled }
        check(control.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    @Test fun newerAgentReminderCanBeDismissedPerRelease() = runBlocking {
        val prefs = context.getSharedPreferences("cross_device_prefs", 0)
        val key = "dismissed_agent_version"
        val previous = prefs.getString(key, null)
        val desktop = Device(id = "fixture", name = "Studio PC", ipAddress = "127.0.0.1", port = 14547,
            isSelected = true, isPaired = true, connectionState = ConnectionState.CONNECTED)
        val versions = mapOf("fixture" to AgentVersion("2.1.0", "1.2.0", "1.2.0"))
        try {
            prefs.edit().remove(key).commit()
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { activity ->
                for (release in listOf("2.2.0", "2.3.0")) {
                    activity.onActivity { host ->
                        host.setContent { AppTheme { AgentReleaseNotice(listOf(desktop), versions, release) } }
                    }
                    find("Autonion Agent $release is available")
                    find("View release")
                    press("Dismiss")
                    withTimeout(3000) { while (prefs.getString(key, null) != release) delay(50) }
                }
            }
        } finally {
            prefs.edit().putString(key, previous).commit()
        }
        Unit
    }

    @Test fun namedWifiDisclosureCanBeDeclined() = runBlocking {
        val dao = AppDatabase.get(context).slotDao()
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION))
        assertTrue(LOCATION_DISCLOSURE.contains("chosen area") && LOCATION_DISCLOSURE.contains("Wi-Fi") &&
            LOCATION_DISCLOSURE.contains("closed or not in use"))
        val id = dao.insert(Slot(triggerType = "WIFI", actions = emptyList(),
            triggerConfigJson = """{"type":"wifi","connectionState":"connected","optionalSsid":"Fixture"}"""))
        try {
            ActivityScenario.launch(WiFiActivity::class.java).use {
                press("Allow")
                find(LOCATION_DISCLOSURE)
                press("CANCEL")
                find("Allow")
                assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION))
                assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
        } finally {
            dao.getById(id)?.let { dao.delete(it) }
        }
        Unit
    }

    /** Loopback-only native prelogin_wire_test running on the test host via adb reverse. */
    @Suppress("DEPRECATION")
    @Test fun nativePrelogin() = runBlocking {
        val pin = requireNotNull(args.getString("helperPin"))
        val auth = DeviceAuthManager(context)
        check(auth.rememberedDevices().isEmpty())
        val store = EncryptedSharedPreferences.create(context, "autonion_secure_auth_prefs",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        val old = store.getString("device_id", null)
        val id = "agent-a"
        val primary = "a".repeat(64)
        val repo = InMemoryDeviceRepository()
        val network = NetworkingManager(context, repo, object : EventReceiver {
            override suspend fun onEventReceived(event: RawEvent) = Unit
        }, auth)
        val messages = CopyOnWriteArrayList<String>()
        val refused = kotlinx.coroutines.CompletableDeferred<Unit>()
        network.listener = object : NetworkingManager.NetworkingListener {
            override fun onPairingFailed(deviceId: String, error: String) { refused.complete(Unit) }
            override fun onDeviceConnected(device: Device) = Unit
            override fun onDeviceDisconnected(deviceId: String) = Unit
            override fun onMessageReceived(deviceId: String, rawJson: String) { messages.add(rawJson) }
        }
        try {
            check(store.edit().putString("device_id", "synthetic-phone").commit())
            check(auth.saveTrust(id, primary, "primary-only"))
            auth.markAgentPaired(id, "A".repeat(43) + "=")
            assertNull(auth.helperTrust(id))
            assertFalse(auth.bindHelper(id, "d".repeat(64), pin))
            assertFalse(auth.bindHelper(id, primary, primary))
            assertFalse(auth.bindHelper(id, primary, "malformed"))
            assertTrue(auth.bindHelper(id, primary, "0".repeat(64)))
            repo.addOrUpdateDevice(Device(id, "Fixture", ipAddress = "127.0.0.1", port = 14547,
                isSelected = true, isServiceOnly = true, agentId = id, isPaired = true, status = DeviceStatus.ONLINE))
            network.start()
            withTimeout(10000) { refused.await() }
            assertFalse(network.hasActiveConnections())
            assertTrue(auth.bindHelper(id, primary, pin))
            assertEquals(pin, DeviceAuthManager(context).helperTrust(id)?.first)
            network.retrySelectedConnections(id, chosen = true)
            withTimeout(15000) { while (!network.hasActiveConnections()) delay(100) }
            assertTrue(AgentTransport.sessions.value.isEmpty())
            assertFalse(network.hasClipboardPeer())
            assertFalse(network.remoteTarget().connected())
            assertFalse(network.sendCommand(id, mapOf("type" to "unrelated")))
            assertTrue(network.sendCommand(id, ListFlowsRequest(transactionId = "list")))
            withTimeout(5000) { while (messages.none { it.contains("unlock-one") }) delay(50) }
            assertTrue(network.sendCommand(id, TriggerFlowRequest(transactionId = "test", flowId = "unlock-one")))
            withTimeout(5000) { while (messages.none { it.contains("completed") }) delay(50) }
            assertEquals(1, messages.count { it.contains("started") })
            assertEquals(1, messages.count { it.contains("completed") })
            // A primary Agent announcement can arrive before the helper socket closes.
            repo.addOrUpdateDevice(Device(id, "Fixture", ipAddress = "127.0.0.1", port = 14546,
                agentId = id, tlsFingerprint = primary, status = DeviceStatus.OFFLINE))
            val signedIn = requireNotNull(repo.getDeviceById(id))
            assertFalse(signedIn.isServiceOnly)
            assertTrue(signedIn.isSelected && signedIn.isPaired)
        } finally {
            network.stop()
            auth.unpairAgent(id)
            store.edit().putString("device_id", old).commit()
        }
        assertNull(auth.helperTrust(id))
    }
}

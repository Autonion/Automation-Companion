package com.autonion.automationcompanion

import android.net.ConnectivityManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.data.DeviceAuthManager
import com.autonion.automationcompanion.features.cross_device_automation.data.InMemoryDeviceRepository
import com.autonion.automationcompanion.features.cross_device_automation.domain.*
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import com.autonion.automationcompanion.features.cross_device_automation.networking.*
import com.autonion.automationcompanion.features.semantic_automation.core.ExtensionBridgeServer
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.*

@RunWith(AndroidJUnit4::class)
class PhaseDLanDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val saved = Device("lan-test-id", "Synthetic desktop", ipAddress = "192.168.10.10",
        port = 4546, agentId = "lan-test-id", isPaired = true, tlsFingerprint = "a".repeat(64),
        isSelected = true)
    private fun preview() {
        val mode = InstrumentationRegistry.getArguments().getString("phaseD")
        assumeTrue(Build.VERSION.SDK_INT >= 37 && (
            (mode == "disposable" && Build.MODEL.contains("sdk", true)) ||
            (mode == "isolated" && app.packageName == "com.autonion.automationcompanion.lanpreview")
        ))
        assertEquals(37, app.applicationInfo.targetSdkVersion)
        assertTrue(DesktopLan.scoped(app))
    }

    @Test fun noCachedAddressOrTxtAuthority() {
        preview()
        assertFalse(DesktopLan.canConnect(app, saved.copy(status = DeviceStatus.ONLINE)))
        val net = checkNotNull(app.getSystemService(ConnectivityManager::class.java).activeNetwork)
        val current = saved.copy(status = DeviceStatus.ONLINE, discoveredNetwork = net)
        assertTrue(DesktopLan.canConnect(app, current))
        assertFalse(DesktopLan.canConnect(app, current.copy(status = DeviceStatus.OFFLINE)))
        val expired = current.copy(status = DeviceStatus.UNADVERTISED, connectionState = ConnectionState.CONNECTED)
        assertFalse(DesktopLan.canConnect(app, expired))
        assertTrue(expired.canKeepSocketFrom(current))
        for (invalid in listOf(
            expired.copy(connectionState = ConnectionState.PAIRING), expired.copy(isPaired = false),
            expired.copy(isSelected = false), expired.copy(isServiceOnly = true), expired.copy(manualAddress = true),
            expired.copy(discoveredNetwork = null), expired.copy(port = 5555),
            expired.copy(tlsFingerprint = "b".repeat(64)), expired.copy(agentId = "other"),
            expired.copy(ipAddress = "192.168.10.11"), expired.copy(status = DeviceStatus.OFFLINE)
        )) assertFalse(invalid.canKeepSocketFrom(current))
        assertSame(net.socketFactory, AgentTransport.client(current).socketFactory)
        val manual = saved.copy(manualAddress = true)
        assertEquals(DesktopLan.canUseAddress(app), DesktopLan.canConnect(app, manual))
        assertFalse(DesktopLan.canConnect(app, manual.copy(isPaired = false)))
        assertFalse(DesktopLan.canConnect(app, manual.copy(isServiceOnly = true)))
    }

    @Test fun directGrantAndRevocation() = runBlocking {
        preview()
        assumeTrue(InstrumentationRegistry.getArguments().getString("phaseD") == "disposable")
        val grant = requireNotNull(InstrumentationRegistry.getArguments().getString("granted")).toBoolean()
        assertEquals(grant, DesktopLan.canUseAddress(app))
        val auth = DeviceAuthManager(app)
        val manual = saved.copy(manualAddress = true)
        val id = saved.id
        val repo = InMemoryDeviceRepository()
        val manager = NetworkingManager(app, repo, object : EventReceiver {
            override suspend fun onEventReceived(event: RawEvent) = Unit
        }, auth)
        try {
            if (grant) {
                assertTrue(auth.saveTrust(id, saved.tlsFingerprint!!, "synthetic"))
                auth.markAgentPaired(id, "synthetic-helper")
                auth.rememberDevice(manual)
            }
            assertTrue("Pairing missing after permission change", auth.isAgentPaired(id))
            val restored = checkNotNull(auth.rememberedDevices().singleOrNull { it.id == id }) {
                "Missing paired desktop endpoint"
            }
            assertTrue(restored.manualAddress)
            assertNull(restored.discoveredNetwork)
            assertEquals(grant, DesktopLan.canConnect(app, restored))
            if (!grant) {
                manager.start()
                withTimeout(5000) { while (repo.getDeviceById(id) == null) delay(50) }
                manager.refreshRoutes()
                delay(600)
                assertEquals(ConnectionState.DISCONNECTED, repo.getDeviceById(id)?.connectionState)
                assertTrue(AgentTransport.sessions.value.isEmpty())
            }
        } finally {
            manager.stop()
            if (!grant) auth.unpairAgent(id)
        }
    }

    @Test fun pickDesktopAndRediscover() = runBlocking {
        preview()
        assumeTrue(InstrumentationRegistry.getArguments().getString("phaseD") == "disposable")
        assumeTrue(InstrumentationRegistry.getArguments().getString("picker") == "true")
        assertFalse(DesktopLan.canUseAddress(app))
        val repo = InMemoryDeviceRepository()
        val hosts = com.autonion.automationcompanion.features.cross_device_automation.host_management.HostManager(app, repo)
        val inst = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val run = args.getString("advertisement")?.toLong() ?: android.os.SystemClock.elapsedRealtime()
        val name = "Autonion Test $run"
        // Android can deliver its cached resolution first. On the second instrumentation
        // run require the new listener's port, just as a live Agent restart would.
        val prior = app.getSharedPreferences("phase_d_picker_fixture", 0)
        val cold = args.getString("cold") == "true"
        val oldPort = if (cold) prior.getInt(name, 0).also { assertTrue(it > 0) } else 0
        val ui = inst.uiAutomation
        suspend fun waitFound(stage: String) {
            check(withTimeoutOrNull(15_000) {
                while (repo.getDeviceById("test-picker")?.let {
                        it.discoveredNetwork != null && it.port != oldPort
                    } != true) delay(100)
                true
            } == true) { "$stage failed. ${hosts.discoveryMessage.value}" }
            val found = requireNotNull(repo.getDeviceById("test-picker"))
            assertEquals(name, found.name)
            assertTrue(found.isSelected)
            assertTrue(DesktopLan.canConnect(app, found))
            assertFalse(DesktopLan.canUseAddress(app))
            assertNotEquals("192.0.2.12", found.ipAddress)
            withContext(Dispatchers.IO) {
                AgentTransport.client(found).socketFactory.createSocket().use { socket ->
                    socket.soTimeout = 3000
                    socket.connect(java.net.InetSocketAddress(found.ipAddress, found.port), 3000)
                    assertEquals('D'.code, socket.getInputStream().read())
                }
                if (!cold) assertTrue(prior.edit().putInt(name, found.port).commit())
            }
        }
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).use { it.readBytes() }
        }
        try {
            shell("am start -W -n com.autonion.test.desktop/.DesktopActivity --el run $run")
            androidx.test.core.app.ActivityScenario.launch(ScreenMlScrollTestActivity::class.java).use {
                inst.runOnMainSync { hosts.startDiscovery() }
                if (cold) {
                    waitFound("Cold start")
                    return@use
                }
                delay(1000)
                assertNull(repo.getDeviceById("test-picker"))
                inst.runOnMainSync { hosts.chooseDesktop() }
                var selected = false
                repeat(100) {
                    if (!selected) {
                        delay(150)
                        val root = ui.rootInActiveWindow
                        val item = root?.findAccessibilityNodeInfosByText(name)?.firstOrNull()
                        if (item != null) {
                            val button = generateSequence(item) { it.parent }.firstOrNull { it.isClickable }
                            selected = button?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
                        }
                    }
                }
                assertTrue("System picker did not offer synthetic desktop: ${hosts.discoveryMessage.value}", selected)
                waitFound("Picker")
                inst.runOnMainSync { hosts.stopDiscovery() }
                repo.clearAllDevices()
                inst.runOnMainSync { hosts.startDiscovery() }
                waitFound("Rediscovery")
            }
        } finally {
            inst.runOnMainSync { hosts.stopDiscovery() }
            shell("am force-stop com.autonion.test.desktop")
            if (cold) prior.edit().remove(name).apply()
        }
    }

    @Test fun extensionBridgeIsLocalAndWorksWithoutPermission() {
        preview()
        assertFalse(DesktopLan.canUseAddress(app))
        val bridge = ExtensionBridgeServer(0)
        assertTrue(bridge.address.address.isLoopbackAddress)
        val client = OkHttpClient()
        val ack = CountDownLatch(1)
        bridge.start()
        try {
            runBlocking { withTimeout(5000) { while (bridge.port == 0) delay(50) } }
            val endpoint = Request.Builder().url("ws://127.0.0.1:${bridge.port}/")
            val rejected = CountDownLatch(1)
            client.newWebSocket(endpoint.header("Origin", "https://example.org").build(),
                object : WebSocketListener() {
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        if (code == 1008) rejected.countDown()
                        webSocket.close(1000, null)
                    }
                })
            assertTrue("A webpage could open the local bridge", rejected.await(5, TimeUnit.SECONDS))
            val ws = client.newWebSocket(endpoint.header("Origin", "moz-extension://test").build(),
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("connection_ack")) ack.countDown()
                    }
                })
            assertTrue(ack.await(5, TimeUnit.SECONDS))
            ws.close(1000, null)
        } finally {
            bridge.stop(1000)
            client.dispatcher.executorService.shutdown()
        }
    }
}

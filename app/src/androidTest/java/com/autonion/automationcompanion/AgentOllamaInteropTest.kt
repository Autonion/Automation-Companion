package com.autonion.automationcompanion

import android.os.Build
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.nlu.IntentClassifier
import com.autonion.automationcompanion.features.omni_chatbot.OmniChatbotViewModel
import com.autonion.automationcompanion.features.omni_chatbot.model.ResponseMode
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import kotlinx.coroutines.cancel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.data.*
import com.autonion.automationcompanion.features.cross_device_automation.domain.*
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import com.autonion.automationcompanion.features.cross_device_automation.networking.NetworkingManager
import com.autonion.automationcompanion.features.semantic_automation.ml.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Companion to the loopback-only ANDROID_INTEROP mode of ollama_gateway_test.dart. */
@RunWith(AndroidJUnit4::class)
class AgentOllamaInteropTest {
    @Test fun pairListRecordChatReconnectAndRevoke() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("fixture") == "true" && Build.MODEL.contains("sdk", true))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pin = requireNotNull(args.getString("fingerprint"))
        val id = "unknown-id"
        val directPort = args.getString("manualPort")?.toInt()
        val route = directPort?.let {
            require(Build.VERSION.SDK_INT >= 37 && context.applicationInfo.targetSdkVersion >= 37)
            checkNotNull(context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork)
        }
        val device = Device(id, "Fixture PC", ipAddress = if (route == null) "127.0.0.1" else "10.0.2.2",
            port = directPort ?: 14546, agentId = id, tlsFingerprint = pin, isSelected = true,
            status = DeviceStatus.ONLINE, discoveredNetwork = route)
        val different = device.copy(tlsFingerprint = "0".repeat(64))
        val bad = AgentTransport.client(different)
        val badRequest = Request.Builder().url("https://${AgentTransport.host(different.tlsFingerprint!!)}:${device.port}/ollama/api/tags").build()
        try {
            bad.newCall(badRequest).execute().use { fail("Wrong certificate was accepted") }
        } catch (_: javax.net.ssl.SSLException) { /* exact certificate required */ }
        val auth = DeviceAuthManager(context)
        check(auth.rememberedDevices().all { it.agentId == id })
        val repo = InMemoryDeviceRepository()
        repo.addOrUpdateDevice(device)
        val network = NetworkingManager(context, repo, object : EventReceiver {
            override suspend fun onEventReceived(event: RawEvent) = Unit
        }, auth)
        val engine = LocalServerLLMEngine.getInstance(context)
        val prefsSync = context.getSharedPreferences("cross_device_prefs", 0)
        assumeTrue(!prefsSync.getBoolean("feature_enabled", false))
        val manager = CrossDeviceAutomationManager.getInstance(context)
        val old = engine.serverUrl.value
        val model = engine.selectedModelName.value
        suspend fun waitUntil(check: suspend () -> Boolean) {
            withTimeout(25000) { while (!check()) delay(100) }
        }
        try {
            network.start()
            waitUntil { repo.getDeviceById(id)?.connectionState == ConnectionState.PAIRING }
            assertTrue(AgentTransport.sessions.value.isEmpty())
            val code = File(context.filesDir, "tls-test.pin")
            waitUntil { code.isFile && code.length() == 6L }
            val otp = code.readText()
            network.submitPairingPin(id, otp, "0".repeat(64))
            delay(300)
            assertTrue(AgentTransport.sessions.value.isEmpty())
            network.submitPairingPin(id, otp, pin)
            waitUntil { AgentTransport.sessions.value[id] != null }
            assertEquals("b".repeat(64), auth.helperTrust(id)?.first)
            if (route != null) {
                val target = network.remoteTarget()
                assertTrue(target.connected())
                // Expiry cannot start a new WebSocket, but the existing session remains usable.
                val original = AgentTransport.sessions.value.getValue(id)
                repo.mutateDevice(id) { it.copy(status = DeviceStatus.UNADVERTISED) }
                delay(300)
                assertSame(original, AgentTransport.sessions.value[id])
                assertTrue(target.connected())
                assertFalse(DesktopLan.canConnect(context, requireNotNull(repo.getDeviceById(id))))
                val tags = Request.Builder().url(original.url + "/api/tags").build()
                original.client.newCall(tags).execute().use { assertTrue(it.isSuccessful) }
                repo.mutateDevice(id) { it.copy(status = DeviceStatus.ONLINE) }
                delay(300)
                assertSame(original, AgentTransport.sessions.value[id])
                assertTrue(target.connected())
            }
            val access = AgentTransport.sessions.value.getValue(id)
            assertEquals(pin, auth.trustedPin(id))
            assertNotEquals(auth.secretForAgent(id), auth.trustedSecret(id, pin))
            engine.setModel("test:absent")
            engine.setServerUrl(access.url)
            engine.initialize()
            assertTrue("Encrypted discovery", "test:local" in engine.availableModels.value)
            assertFalse(engine.availableModels.value.any { it.endsWith(":cloud") })
            assertEquals("test:absent", engine.selectedModelName.value)
            assertEquals(null, engine.chatWithHistory(listOf(OllamaChatMessage("user", "Unavailable"))))
            engine.setModel("test:local")
            assertEquals("Fixture answer", engine.chatSimpleJson("Fixture", "Record", access.url, "test:local"))
            waitUntil { auth.rememberedDevices().any { it.agentId == id && it.isSelected } }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                network.stop()
                assertTrue(AgentTransport.sessions.value.isEmpty())
            }
            waitUntil { access.client.connectionPool.connectionCount() == 0 }
            val saved = Request.Builder().url(access.url + "/api/tags").build()
            try { access.client.newCall(saved).execute().use { fail("Reused a stopped session") } }
            catch (_: IOException) { }
            // Model a cold app launch with the toggle persisted, no service and an empty repository.
            check(!AccessibilityRouter.isServiceConnected())
            // The emulator's host alias reaches only our disposable loopback fixture.
            // A remembered desktop alone must not grant a route on target 37.
            if (directPort != null) {
                auth.rememberDevice(device.copy(isPaired = true, discoveredNetwork = null))
            }
            check(prefsSync.edit().putBoolean("feature_enabled", true).commit())
            ActivityScenario.launch(LocationSlotsActivity::class.java).use {
                if (directPort != null) {
                    waitUntil { manager.deviceRepository.getDeviceById(id) != null }
                    assertTrue(AgentTransport.sessions.value.isEmpty())
                    manager.networkingManager.useAddress(id, "10.0.2.2", directPort)
                    waitUntil { AgentTransport.sessions.value[id]?.device?.manualAddress == true }
                    assertEquals("10.0.2.2", AgentTransport.sessions.value.getValue(id).device.ipAddress)
                    waitUntil { auth.rememberedDevices().any { it.agentId == id && it.manualAddress } }
                }
                waitUntil { AgentTransport.sessions.value[id] != null &&
                    engine.connectionStatus.value == ServerConnectionStatus.CONNECTED }
                val connected = AgentTransport.sessions.value.getValue(id)
                assertEquals(connected.url, engine.serverUrl.value)
                assertEquals("test:local", engine.selectedModelName.value)
                manager.onAccessibilityDisconnected()
                CrossDeviceAutomationManager.restoreIfEnabled(context)
                assertSame(connected, AgentTransport.sessions.value[id])
            }
            val prefs = InferencePreferences(context)
            val previousMode = prefs.mode
            prefs.mode = InferenceMode.SERVER_LLM
            val chat = OmniChatbotViewModel(context, IntentClassifier.getInstance(context),
                CrossDeviceAutomationManager.getInstance(context))
            try {
                waitUntil { chat.faqList.value.isNotEmpty() }
                val question = chat.faqList.value.first().question
                InstrumentationRegistry.getInstrumentation().runOnMainSync { chat.processPrompt(question) }
                waitUntil { chat.messages.value.any { !it.isUser && !it.isStreaming } }
                val reply = chat.messages.value.first { !it.isUser }
                assertEquals("Fixture answer", reply.text)
                assertEquals(ResponseMode.OLLAMA_AI, reply.mode)
                assertNull(reply.actionWidget)
            } finally {
                chat.viewModelScope.cancel()
                prefs.mode = previousMode
            }
            waitUntil { !auth.isAgentPaired(id) && AgentTransport.sessions.value.isEmpty() }
            waitUntil { engine.availableModels.value.isEmpty() && engine.connectionStatus.value == ServerConnectionStatus.DISCONNECTED }
            assertNull(auth.trustedPin(id))
        } finally {
            manager.setFeatureEnabled(false)
            CrossDeviceAutomationManager.restoreIfEnabled(context)
            network.stop()
            auth.unpairAgent(id)
            engine.setServerUrl(old)
            engine.setModel(model)
        }
        Unit
    }
}

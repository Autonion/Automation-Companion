package com.autonion.automationcompanion

import android.os.Build
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.nlu.IntentClassifier
import com.autonion.automationcompanion.features.omni_chatbot.OmniChatbotViewModel
import com.autonion.automationcompanion.features.omni_chatbot.model.ResponseMode
import com.autonion.automationcompanion.features.semantic_automation.consent.CloudApiConsentManager
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.semantic_automation.ml.*
import com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Explicit opt-in only. No live providers, user keys or phone settings. */
class OmniHelpRoutingTest {
    @Test fun askUsesModelWhileBrowsingAndFallbackStayLocal() = runBlocking {
        assumeTrue(Build.MODEL.contains("sdk", true) &&
            InstrumentationRegistry.getArguments().getString("fixture") == "true")
        val instrument = InstrumentationRegistry.getInstrumentation()
        val app = instrument.targetContext.applicationContext
        val local = LocalServerLLMEngine.getInstance(app)
        val cloud = CloudApiLLMEngine.getInstance(app)
        assumeTrue(cloud.apiKey.isBlank() && cloud.baseUrl.isBlank() && cloud.modelName.isBlank())
        val prefs = InferencePreferences(app)
        val previousMode = prefs.mode
        val previousUrl = local.serverUrl.value
        val previousModel = local.selectedModelName.value
        val previousConsent = CloudApiConsentManager.hasConsent(app)
        val listener = ServerSocket(0, 6, InetAddress.getByName("127.0.0.1"))
        val root = "http://127.0.0.1:${listener.localPort}"
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val worker = thread(isDaemon = true) {
            while (!listener.isClosed) {
                try {
                    listener.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream()
                        fun line(): String = buildString {
                            while (true) {
                                val b = input.read()
                                if (b == -1 || b == 10) break
                                if (b != 13) append(b.toChar())
                            }
                        }
                        val path = line().split(" ")[1]
                        var size = 0
                        while (true) {
                            val header = line()
                            if (header.isEmpty()) break
                            if (header.startsWith("Content-Length:", true)) size = header.substringAfter(':').trim().toInt()
                        }
                        val body = ByteArray(size)
                        java.io.DataInputStream(input).readFully(body)
                        if (path != "/api/tags") requests.add(path to body.decodeToString())
                        val reply = when (path) {
                            "/api/tags" -> """{"models":[{"name":"test:local"}]}"""
                            "/v1/chat/completions" -> """{"choices":[{"message":{"content":"Cloud fixture response"}}]}"""
                            else -> {
                                val content = when (requests.size) {
                                    2 -> "https://unsafe.invalid/"
                                    3 -> ""
                                    else -> "Ollama fixture response"
                                }
                                """{"message":{"role":"assistant","content":"$content"},"done":true}"""
                            }
                        }
                        val header = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${reply.toByteArray().size}\r\n\r\n"
                        socket.getOutputStream().write((header + reply).toByteArray())
                    }
                } catch (e: java.net.SocketException) { if (!listener.isClosed) throw e }
            }
        }
        val chat = OmniChatbotViewModel(app, IntentClassifier.getInstance(app), CrossDeviceAutomationManager.getInstance(app))
        suspend fun ask(block: () -> Unit) = withTimeout(20000L) {
            val before = chat.messages.value.map { it.id }.toSet()
            instrument.runOnMainSync { block() }
            chat.messages.first { rows -> rows.any { !it.isUser && it.id !in before && !it.isStreaming } }
                .first { !it.isUser && it.id !in before }
        }
        try {
            val faq = withTimeout(15000L) { chat.faqList.first { it.isNotEmpty() } }
                .first { it.question == "How do I connect my desktop to the Android app?" }
            assertTrue(requests.isEmpty())
            local.setServerUrl(root)
            local.setModel("test:local")
            local.initialize()
            instrument.runOnMainSync { chat.setInferenceMode(InferenceMode.SERVER_LLM) }
            val answer = ask { chat.processPrompt(faq.question) }
            assertEquals(ResponseMode.OLLAMA_AI, answer.mode)
            assertEquals("Ollama fixture response", answer.text)
            assertNull(answer.actionWidget)
            val first = JSONObject(requests.single().second).getJSONArray("messages")
            val user = first.getJSONObject(first.length() - 1).getString("content")
            assertTrue(user.contains(faq.answer) && user.contains(faq.question))
            val rejected = ask { chat.onFAQSelected(faq) }
            assertEquals(ResponseMode.FAQ, rejected.mode)
            assertTrue(rejected.text.contains("safety check") && !rejected.text.contains("unsafe.invalid"))
            val empty = ask { chat.processPrompt(faq.question) }
            assertTrue(empty.text.startsWith(faq.answer) && empty.text.contains("didn’t return"))
            assertEquals(3, requests.count { it.first == "/api/chat" })

            val paraphrase = "How does the Trace assistant in Flow Builder help me record steps on my phone?"
            val freeText = ask { chat.processPrompt(paraphrase) }
            assertEquals(freeText.text, ResponseMode.OLLAMA_AI, freeText.mode)
            assertTrue(requests.last().second.contains(paraphrase))
            assertEquals(4, requests.count { it.first == "/api/chat" })

            // A saved but unverified cloud configuration should not need a separate paid probe.
            check(SecurePrefsHelper.saveConfiguration(app, "custom", "$root/v1/chat/completions", "fixture", "fixture-key"))
            cloud.close()
            assertEquals(CloudApiConnectionStatus.CONFIGURED, cloud.connectionStatus.value)
            CloudApiConsentManager.setConsent(app, true)
            instrument.runOnMainSync { chat.setInferenceMode(InferenceMode.CLOUD_API) }
            withTimeout(3000L) { chat.canAskAssistant.first { it } }
            val reply = ask { chat.onFAQSelected(faq) }
            assertEquals(ResponseMode.CLOUD_AI, reply.mode)
            assertEquals("Cloud fixture response", reply.text)
            assertEquals(CloudApiConnectionStatus.CONNECTED, cloud.connectionStatus.value)
            assertNull(reply.actionWidget)
            assertEquals(1, requests.count { it.first == "/v1/chat/completions" })
            assertTrue(requests.last().second.contains("Ollama fixture response"))
            CloudApiConsentManager.revokeConsent(app)
            assertEquals(ResponseMode.FAQ, ask { chat.processPrompt(faq.question) }.mode)
            assertEquals(5, requests.size)
        } finally {
            chat.viewModelScope.cancel()
            listener.close()
            worker.join(1000)
            SecurePrefsHelper.clearAll(app)
            cloud.close()
            CloudApiConsentManager.setConsent(app, previousConsent)
            prefs.mode = previousMode
            local.close()
            local.setServerUrl(previousUrl)
            local.setModel(previousModel)
        }
        Unit
    }
}

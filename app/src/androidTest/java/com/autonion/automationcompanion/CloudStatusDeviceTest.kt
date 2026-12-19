package com.autonion.automationcompanion

import android.app.UiAutomation
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.omni_chatbot.ui.CloudConnectionBanner
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiConnectionStatus
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudChatIssue
import com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper.Configuration
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

/** Isolated engines only. The interceptor always returns locally, even on a real phone. */
class CloudStatusDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private var config = Configuration("https://fixture.invalid/v1/chat/completions", "fixture", "test-model")
    private var code = 503
    private var calls = 0
    private var payload = """{"choices":[{"message":{"content":"ok"}}]}"""
    private var duringRequest: () -> Unit = {}
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        check(chain.request().url.host == "fixture.invalid")
        calls++
        duringRequest()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(code).message("fixture").header("Retry-After", "7")
            .body((if (code == 200) payload else "private provider details").toResponseBody()).build()
    }.build()
    private val engine = CloudApiLLMEngine(inst.targetContext, { config }, client)
    private val messages = listOf(mapOf("role" to "user", "content" to "fixture"))

    private fun expectBanner(title: String, detail: String) {
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            val labels = mutableListOf<String>()
            fun visit(node: android.view.accessibility.AccessibilityNodeInfo) {
                if (node.isVisibleToUser) node.text?.let { labels.add(it.toString()) }
                for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
            }
            ui.rootInActiveWindow?.let(::visit)
            if (title in labels && labels.any { detail in it } &&
                (title == "Cloud settings saved" || labels.none { "Your first request" in it })) {
                inst.sendStatus(0, android.os.Bundle().apply { putString("stream", "\nCLOUD_TEST $title · $detail\n") })
                return
            }
            SystemClock.sleep(100)
        }
        fail("Expected visible cloud banner $title with $detail")
    }

    @Test fun firstRequestFailsThenRecovers() = runBlocking {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    Surface(color = Color.Black) {
                        CloudConnectionBanner(engine.connectionStatus.collectAsState().value,
                            engine.errorMessage.collectAsState().value, Color.White, true)
                    }
                }
            }
            expectBanner("Cloud settings saved", "Your first request")
            assertEquals(0, calls)
            var issue: CloudChatIssue? = null
            assertNull(engine.chatForQAWithHistory(messages) { issue = it })
            assertEquals(CloudChatIssue.BUSY, issue)
            assertEquals(CloudApiConnectionStatus.ERROR, engine.connectionStatus.value)
            expectBanner("Cloud request failed", "temporarily unavailable (503)")
            assertFalse(engine.errorMessage.value.orEmpty().contains("private"))
            assertTrue(engine.isConfigured)
            assertEquals(1, calls)
            code = 200
            assertEquals("ok", engine.chatForQAWithHistory(messages))
            assertNull(engine.errorMessage.value)
            expectBanner("Cloud API Connected", "Using your configured cloud provider")
            assertEquals(2, calls)

            code = 503
            assertNull(engine.chatForQAWithHistory(messages))
            expectBanner("Cloud request failed", "temporarily unavailable (503)")
            assertEquals(3, calls)
        }
    }

    @Test fun failuresAndLateResults() = runBlocking {
        for ((status, issue) in listOf(401 to CloudChatIssue.AUTH, 402 to CloudChatIssue.CREDIT,
            429 to CloudChatIssue.RATE_LIMIT, 503 to CloudChatIssue.BUSY, 504 to CloudChatIssue.TIMEOUT)) {
            code = status
            var reported: Pair<CloudChatIssue, String?>? = null
            assertNull(engine.chatSimpleJson("system", "question") { error, delay -> reported = error to delay })
            assertEquals(issue to "7", reported)
            assertEquals(issue.description(), engine.errorMessage.value)
            assertEquals(CloudApiConnectionStatus.ERROR, engine.connectionStatus.value)
        }
        code = 503
        engine.initialize()
        assertEquals(CloudChatIssue.BUSY.description(), engine.errorMessage.value)
        code = 200
        engine.initialize()
        assertEquals(CloudApiConnectionStatus.CONNECTED, engine.connectionStatus.value)
        assertNull(engine.errorMessage.value)
        payload = "{}"
        assertNull(engine.chatForQAWithHistory(messages))
        assertEquals(CloudChatIssue.EMPTY.description(), engine.errorMessage.value)
        payload = "invalid"
        assertNull(engine.chatForQAWithHistory(messages))
        assertEquals(CloudChatIssue.MALFORMED.description(), engine.errorMessage.value)
        duringRequest = { throw SocketTimeoutException() }
        assertNull(engine.chatForQAWithHistory(messages))
        assertEquals(CloudChatIssue.TIMEOUT.description(), engine.errorMessage.value)
        engine.close()
        code = 503
        duringRequest = { config = Configuration(config.baseUrl, config.apiKey, "another-model") }
        assertNull(engine.chatForQAWithHistory(messages))
        assertEquals(CloudApiConnectionStatus.CONFIGURED, engine.connectionStatus.value)
        assertNull(engine.errorMessage.value)
    }
}

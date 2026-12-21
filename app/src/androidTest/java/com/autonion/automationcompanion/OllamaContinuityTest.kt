package com.autonion.automationcompanion

import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DeviceManagementScreen
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.OllamaChatMessage
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assert.assertSame
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on a paired API 37 AVD with a selected Ollama model and no general LAN permission. */
@RunWith(AndroidJUnit4::class)
class OllamaContinuityTest {
    @Test fun requestAfterRealDiscoveryExpiry() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveOllama") == "yes" &&
            Build.VERSION.SDK_INT >= 37 && Build.HARDWARE in setOf("ranchu", "goldfish"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        check(!DesktopLan.canUseAddress(app))
        val manager = CrossDeviceAutomationManager.getInstance(app)
        check(manager.isFeatureEnabled())
        val engine = LocalServerLLMEngine.getInstance(app)
        val model = engine.selectedModelName.value
        check(model.isNotBlank())
        val start = SystemClock.elapsedRealtime()
        fun note(message: String) = Log.i("OllamaCheck", "${(SystemClock.elapsedRealtime() - start)/1000}s $message")
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.setContent {
                    AppTheme {
                        Surface(Modifier.fillMaxSize().systemBarsPadding()) { DeviceManagementScreen() }
                    }
                }
            }
            manager.start()
            withTimeout(40000) {
                while (engine.connectionStatus.value != ServerConnectionStatus.CONNECTED ||
                    AgentTransport.sessions.value.values.none { it.url == engine.serverUrl.value }) delay(200)
            }
            val access = AgentTransport.sessions.value.values.single { it.url == engine.serverUrl.value }
            val target = manager.networkingManager.remoteTarget()
            val id = access.device.id
            suspend fun desktop() = checkNotNull(manager.deviceRepository.getDeviceById(id))
            fun checkSession() {
                check(target.connected()) { "Original WebSocket lost" }
                assertSame(access, AgentTransport.sessions.value[id])
                check(engine.connectionStatus.value == ServerConnectionStatus.CONNECTED)
                check(model == engine.selectedModelName.value && access.url == engine.serverUrl.value)
                check(!DesktopLan.canUseAddress(app))
            }
            check(desktop().status == DeviceStatus.ONLINE && desktop().discoveredNetwork != null)
            check(engine.checkModel(access.url, model))
            note("Paired and verified the selected model. Waiting for Android discovery expiry")
            withTimeout(190000) {
                while (desktop().status != DeviceStatus.UNADVERTISED) {
                    checkSession()
                    delay(500)
                }
            }
            note("Discovery expired")
            delay(1500)
            checkSession()
            check(!DesktopLan.canConnect(app, desktop()))
            // Exercise a new pinned TLS connection, even if the pool still has an idle socket.
            access.client.connectionPool.evictAll()
            val request = Request.Builder().url(access.url + "/api/tags").build()
            access.client.newCall(request).execute().use { check(it.isSuccessful) }
            check(engine.checkModel(access.url, model))
            note("Fresh HTTPS model lookup passed while unadvertised")
            val reply = engine.chatWithHistory(
                listOf(OllamaChatMessage("user", "Reply only with the word READY.")), access.url, model
            )
            check(!reply.isNullOrBlank())
            note("Ollama returned a nonempty reply")
            delay(16000)
            checkSession()
            check(engine.checkModel(access.url, model))
            checkSession()
            note("Original Agent session and model still connected after another permission refresh")
        }
        Unit
    }
}

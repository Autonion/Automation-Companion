package com.autonion.automationcompanion

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DeviceManagementScreen
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DeviceManagementViewModel
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/** Requires explicit opt-in, an unlocked phone and an already paired Agent sharing Ollama. */
class CrossDeviceDisconnectTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    @Test fun disconnectWithIdleTlsConnection() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pairedDisconnect") == "leaveOff")
        val manager = CrossDeviceAutomationManager.getInstance(inst.targetContext)
        val desktop = manager.deviceAuthManager.rememberedDevices().single { it.isSelected && !it.isServiceOnly }
        val agentId = requireNotNull(desktop.agentId)
        fun note(value: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\nDISCONNECT $value\n") })
        suspend fun await(label: String, ready: () -> Boolean) = withTimeout(35_000L) {
            note("waiting for $label")
            while (!ready()) delay(100)
        }
        val controller = AtomicReference<DeviceManagementViewModel>()
        try {
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { scene ->
                scene.onActivity { host ->
                    host.setContent {
                        AppTheme {
                            controller.set(viewModel { DeviceManagementViewModel(manager) })
                            Surface(Modifier.fillMaxSize().systemBarsPadding()) { DeviceManagementScreen() }
                        }
                    }
                }
                await("screen") { controller.get() != null }
                val toggle = controller.get()
                repeat(2) { index ->
                    if (!manager.isFeatureEnabled()) {
                        inst.runOnMainSync { toggle.toggleFeature(true) }
                    }
                    await("desktop") { manager.networkingManager.hasActiveConnections() }
                    await("Ollama permission") { AgentTransport.sessions.value[desktop.id] != null }
                    val session = AgentTransport.sessions.value.getValue(desktop.id)
                    val request = Request.Builder().url(session.url + "/api/tags").build()
                    session.client.newCall(request).execute().use { response ->
                        check(response.isSuccessful)
                        response.body.bytes()
                    }
                    val pool = session.client.connectionPool
                    await("idle socket") { pool.idleConnectionCount() > 0 }
                    note("cycle ${index + 1} idle HTTPS connection ready")
                    inst.runOnMainSync { toggle.toggleFeature(false) }
                    check(!manager.isFeatureEnabled() && !toggle.isFeatureEnabled.value)
                    check(AgentTransport.sessions.value.isEmpty())
                    check(!manager.networkingManager.hasActiveConnections())
                    await("pool drained") { pool.connectionCount() == 0 }
                    await("desktop disconnected") { toggle.devices.value.none { it.isConnected } }
                    try {
                        session.client.newCall(request).execute().use { error("Stopped session was reused") }
                    } catch (e: IOException) {
                        check(e.message == "Agent session ended or destination changed")
                    }
                    check(manager.deviceAuthManager.isAgentPaired(agentId))
                    note("cycle ${index + 1} switch off, pool empty, old session rejected, pairing retained")
                }
            }
        } finally {
            inst.runOnMainSync { if (manager.isFeatureEnabled()) manager.setFeatureEnabled(false) }
            // Wait for the setting's asynchronous disk write before the runner kills the process.
            inst.targetContext.getSharedPreferences("cross_device_prefs", 0).edit().commit()
        }
    }
}

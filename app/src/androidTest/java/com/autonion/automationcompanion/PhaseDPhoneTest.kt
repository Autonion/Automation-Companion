package com.autonion.automationcompanion

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import com.autonion.automationcompanion.features.cross_device_automation.networking.NetworkingManager
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DesktopAddressDialog
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DeviceManagementScreen
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** Interactive, explicit opt-in. Only the side-by-side preview can create or remove a test pairing. */
class PhaseDPhoneTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val manager by lazy { CrossDeviceAutomationManager.getInstance(app) }
    private val engine by lazy { LocalServerLLMEngine.getInstance(app) }
    private fun note(value: String) = inst.sendStatus(0, Bundle().apply {
        putString("stream", "\nLANPHONE $value\n")
    })
    private suspend fun await(label: String, seconds: Int = 35, ready: suspend () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + seconds * 1000L
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < until) { "Timeout waiting for $label" }
            delay(150)
        }
    }

    private suspend fun confirmModel(ask: Boolean) {
        await("Agent model sharing", 50) { AgentTransport.sessions.value.size == 1 }
        val session = AgentTransport.sessions.value.values.single()
        if (engine.serverUrl.value.isEmpty()) {
            engine.setServerUrl(session.url)
            engine.initialize()
        }
        await("model list", 45) {
            engine.serverUrl.value == session.url &&
                engine.connectionStatus.value == ServerConnectionStatus.CONNECTED &&
                "qwen3.5:4b" in engine.availableModels.value
        }
        if (ask) engine.setModel("qwen3.5:4b")
        check(engine.selectedModelName.value == "qwen3.5:4b")
        note("PASS pinned Agent lists selected model, manual=${session.device.manualAddress}, scoped=${session.device.discoveredNetwork != null}")
        if (ask) {
            note("Requesting local arithmetic answer")
            val reply = withTimeout(150_000L) {
                engine.chatForQA("Reply only with a number.", "What is 18 plus 24? /no_think")
            }
            check(reply?.trim()?.trimEnd('.') == "42") { "Expected numeric answer, received ${reply?.length ?: 0} characters" }
            note("PASS local Ollama answered 42")
        }
    }

    @Test fun interactive() = runBlocking {
        assumeTrue(args.getString("phaseD") == "isolated" &&
            app.packageName == "com.autonion.automationcompanion.lanpreview" && DesktopLan.scoped(app))
        val step = requireNotNull(args.getString("stage"))
        val net = manager.networkingManager
        val auth = manager.deviceAuthManager
        val saved = auth.rememberedDevices().singleOrNull()
        val direct = step in setOf("deny", "allow", "manual", "revoked")
        // No rule updates, clipboard changes or requests for the user's desktop flows.
        net.listener = object : NetworkingManager.NetworkingListener by manager {
            override fun onDeviceConnected(device: Device) = Unit
            override fun onMessageReceived(deviceId: String, rawJson: String) = Unit
        }
        if (step == "pair") {
            check(saved == null && !DesktopLan.canUseAddress(app))
            manager.setFeatureEnabled(true)
        } else {
            requireNotNull(saved)
            if (direct) {
                manager.setFeatureEnabled(false)
                net.start() // Simulate a network that filters multicast.
            } else if (!manager.isFeatureEnabled()) manager.setFeatureEnabled(true)
        }
        val start = SystemClock.elapsedRealtime()
        val dismissed = AtomicBoolean(false)
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                activity.setContent {
                    AppTheme {
                        Surface(Modifier.fillMaxSize().systemBarsPadding()) {
                            if (!direct) DeviceManagementScreen()
                            else if (step == "allow" || step == "deny") {
                                DesktopAddressDialog(requireNotNull(saved), { dismissed.set(true) }) { ip, port ->
                                    check(ip == saved.ipAddress && port == saved.port)
                                    net.useAddress(saved.id, ip, port)
                                }
                            } else Text("Checking saved desktop access…")
                        }
                    }
                }
            }
            note("READY $step permission=${DesktopLan.canUseAddress(app)}")
            when (step) {
                "deny", "allow" -> {
                    check(!DesktopLan.canUseAddress(app))
                    val device = requireNotNull(saved)
                    check(!DesktopLan.canConnect(app, device))
                    if (step == "deny") {
                        await("cancel after denial", 180) { dismissed.get() }
                        check(!DesktopLan.canUseAddress(app) && !net.hasActiveConnections())
                        note("PASS denied, no direct connection")
                    } else {
                        await("allow and connect", 180) { net.hasActiveConnections() }
                        check(DesktopLan.canUseAddress(app))
                        await("verified direct address") { auth.rememberedDevices().singleOrNull()?.manualAddress == true }
                        confirmModel(true)
                    }
                }
                "revoked" -> {
                    val device = requireNotNull(saved)
                    check(device.manualAddress && device.isPaired && !DesktopLan.canUseAddress(app))
                    await("saved desktop after revocation") { manager.deviceRepository.getDeviceById(device.id) != null }
                    net.refreshRoutes()
                    delay(3000)
                    check(!DesktopLan.canConnect(app, device) && !net.hasActiveConnections())
                    check(AgentTransport.sessions.value.isEmpty())
                    check(auth.isAgentPaired(requireNotNull(device.agentId)))
                    note("PASS revoked permission blocks saved IP and preserves pairing")
                }
                "pair", "cold", "wifi", "manual", "restore", "remove" -> {
                    if (step == "pair" || step == "restore") {
                        await("desktop selection or approved reconnection", 240) {
                            manager.activePairingDevice.value != null || net.hasActiveConnections()
                        }
                        if (!net.hasActiveConnections()) note("PIN required on device")
                    }
                    await("authenticated desktop", if (step == "pair") 160 else 45) { net.hasActiveConnections() }
                    val id = net.connectedDeviceIds().single()
                    val device = checkNotNull(manager.deviceRepository.getDeviceById(id))
                    check(device.isPaired && !device.isServiceOnly)
                    if (step == "manual") check(device.manualAddress && DesktopLan.canUseAddress(app))
                    else if (step != "remove") check(device.discoveredNetwork != null && !device.manualAddress && !DesktopLan.canUseAddress(app))
                    note("PASS $step authenticated after ${SystemClock.elapsedRealtime() - start}ms")
                    if (step == "remove") {
                        check(id == saved?.id)
                        check(net.sendCommand(id, mapOf("type" to "unpair_device")))
                        await("preview revocation") { !auth.isAgentPaired(requireNotNull(device.agentId)) }
                        await("end of preview session") { !net.hasActiveConnections() && AgentTransport.sessions.value.isEmpty() }
                        manager.setFeatureEnabled(false)
                        note("PASS test pairing revoked")
                    } else {
                        confirmModel(step == "pair")
                        if (step == "wifi") {
                            note("READY for WiFi interruption")
                            await("network loss", 120) { !net.hasActiveConnections() && AgentTransport.sessions.value.isEmpty() }
                            note("PASS disconnected and session cleared")
                            await("same desktop after WiFi returns", 100) { id in net.connectedDeviceIds() }
                            check(manager.deviceRepository.getDeviceById(id)?.discoveredNetwork != null)
                            confirmModel(false)
                            note("PASS WiFi reconnected")
                        }
                    }
                }
                else -> error("Unknown phase")
            }
        }
        net.stop()
        Unit
    }
}

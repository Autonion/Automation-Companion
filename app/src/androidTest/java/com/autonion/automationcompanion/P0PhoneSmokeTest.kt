package com.autonion.automationcompanion

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.settings.ExclusionManager
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.OllamaEndpoint
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.LocationAutomationController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in clone checks. Never mock location, clear app data or run a saved automation here. */
@RunWith(AndroidJUnit4::class)
class P0PhoneSmokeTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val ui get() = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val service get() = requireNotNull(AccessibilityRouter.getService())

    private fun note(message: String) = inst.sendStatus(0, Bundle().apply {
        putString("stream", "\nP0SMOKE $message\n")
    })

    private fun await(label: String, timeout: Long = 6000L, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < deadline) { label }
            SystemClock.sleep(100)
        }
    }

    @Test fun physicalChecks() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("phoneDemo") == "fixture" && args.getString("p0phone") == "true")
        assumeTrue(android.os.Process.myUid() / 100000 == 10 && android.os.Build.MODEL == "RMX5061")
        check(FlowExecutionService.activeRun.value == null && !HardwareButtonMapper.isActive.value)
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val failures = mutableListOf<String>()
        fun step(name: String, block: () -> Unit) {
            note("START $name")
            try {
                block()
                note("PASS $name")
            } catch (e: Throwable) {
                note("FAILED $name ${e.javaClass.simpleName} ${e.message?.take(100)}")
                failures.add(name)
            }
        }
        if (args.getString("checkPairedAgent") == "true") {
            step("paired Agent on first visible launch") {
                val local = LocalServerLLMEngine.getInstance(context)
                val url = local.serverUrl.value
                val model = local.selectedModelName.value
                check(OllamaEndpoint.isAgent(url) && model.isNotBlank())
                check(!AccessibilityRouter.isServiceConnected()) { "Service already bound before launch" }
                check(AgentTransport.sessions.value.isEmpty()) { "Agent already connected before launch" }
                val start = SystemClock.elapsedRealtime()
                // No start(), reconnect(), or changes to the Cross-Device switch.
                ActivityScenario.launch(LocationSlotsActivity::class.java).use {
                    await("Selected Agent and model did not return", 45_000) {
                        AgentTransport.sessions.value.values.any { access -> access.url == url } &&
                            local.connectionStatus.value == ServerConnectionStatus.CONNECTED &&
                            model in local.availableModels.value
                    }
                    check(!AccessibilityRouter.isServiceConnected()) { "Service bound during launch" }
                    check(local.serverUrl.value == url && local.selectedModelName.value == model)
                    note("paired Agent, saved model available without Accessibility in ${SystemClock.elapsedRealtime() - start} ms")
                }
            }
        }
        if (args.getString("skipLocation") != "true") {
            step("geofence") { geofence() }
        }
        if (!AccessibilityRouter.isServiceConnected()) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            note("waiting for Accessibility")
            await("Accessibility disconnected", 300_000) { AccessibilityRouter.isServiceConnected() }
        }
        SystemClock.sleep(1300)
        step("event scope") { eventScope() }
        step("hardware remote") { remote() }
        step("excluded fixture") { exclusion() }
        assertTrue("Failures $failures", failures.isEmpty())
    }

    private fun geofence() = runBlocking {
        check(context.getSystemService(LocationManager::class.java).isLocationEnabled)
        for (permission in listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            assertEquals(permission, PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        }
        val dao = AppDatabase.get(context).slotDao()
        check(dao.getLocationSlots().isEmpty()) { "Requires empty location table" }
        val manager = LocationAutomationController
        val notifications = context.getSystemService(NotificationManager::class.java)
        fun notices() = notifications.activeNotifications.filter { it.notification.channelId == "automationcompanion_tracking" }
        val now = System.currentTimeMillis()
        val slot = Slot(lat = 0.12345, lng = -30.12345, radiusMeters = 200f,
            startMillis = now + 3_600_000L, endMillis = now + 7_200_000L, actions = emptyList())
        try {
            val id = manager.save(context, slot)
            assertTrue("Registration", manager.hasCurrentGeofence(context, id))
            assertFalse(id in manager.unmonitoredSlotIds.value)
            check(ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            note("registered, background check")
            SystemClock.sleep(4800L)
            assertEquals(1, manager.monitoringCount(context))
            assertTrue(manager.hasCurrentGeofence(context, id))
            assertNull(dao.getById(id)!!.lastExecutedDay)
            note("notifications enabled=${notifications.areNotificationsEnabled()} posted=${notices().size}")
            if (notifications.areNotificationsEnabled()) {
                assertEquals(0, notices().single().notification.flags and android.app.Notification.FLAG_FOREGROUND_SERVICE)
            } else assertTrue(notices().isEmpty())
        } finally {
            // Also clean up if an exception interrupted save after the insert.
            dao.getLocationSlots().filter {
                it.lat == slot.lat && it.lng == slot.lng && it.startMillis == slot.startMillis && it.actions.isEmpty()
            }.forEach { manager.delete(context, it.id) }
            check(dao.getLocationSlots().isEmpty() && manager.monitoringCount(context) == 0)
            await("Notice remained") { notices().isEmpty() }
            note("geofence removed, zero monitored slots")
        }
    }

    private fun eventScope() {
        val window = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val listener = object : AccessibilityFeature {
            override val eventTypes = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        }
        assertEquals(window, service.serviceInfo.eventTypes)
        try {
            inst.runOnMainSync { AccessibilityRouter.register(listener) }
            assertEquals(window or listener.eventTypes, service.serviceInfo.eventTypes)
        } finally {
            inst.runOnMainSync { AccessibilityRouter.unregister(listener) }
        }
        assertEquals(window, service.serviceInfo.eventTypes)
    }

    private fun remote() {
        val mapper = HardwareButtonMapper
        val mappings = mapper.loadMappings(context)
        val audio = context.getSystemService(AudioManager::class.java)
        fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val before = volume()
        fun filtering() = service.serviceInfo.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0
        fun checkKeys(expected: Boolean) {
            for (code in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)) {
                for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    assertEquals(expected, mapper.onKeyEvent(KeyEvent(action, code)))
                }
            }
        }
        check(!filtering() && !mapper.isActive.value && !audio.isMusicActive)
        checkKeys(false)
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { mapper.activate(it, mappings) }
                await("Filter did not start") { filtering() }
                if (mappings.isEmpty()) checkKeys(true)
                else note("Active key dispatch skipped to protect saved mappings")
            } finally {
                inst.runOnMainSync { mapper.deactivate() }
            }
            await("Filter did not stop") { !filtering() }
            checkKeys(false)
            assertEquals(mappings, mapper.loadMappings(context))
            await("Volume was not restored") { volume() == before }
        }
    }

    private fun exclusion() {
        val pkg = inst.context.packageName
        val exclusion = ExclusionManager
        check(!exclusion.isStrictMode.value && !exclusion.isExcluded(pkg))
        fun canReadWindows() = service.serviceInfo.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS != 0
        ActivityScenario.launch(LocationSlotsActivity::class.java).use {
            check(canReadWindows()) { "Windows unavailable at start" }
            try {
                exclusion.addPackage(context, pkg)
                context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                await("Fixture did not restrict windows") { !canReadWindows() }
            } finally {
                exclusion.removePackage(context, pkg)
                ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
            await("Window access did not return") { canReadWindows() && !exclusion.isExcluded(pkg) }
        }
    }
}

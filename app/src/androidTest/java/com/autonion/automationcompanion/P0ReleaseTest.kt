package com.autonion.automationcompanion

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.system_context_automation.location.LOCATION_DISCLOSURE
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.CLOUD_API_PROVIDERS
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.LocationAutomationController
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.LocationMonitoringNotice
import android.location.Location
import android.os.SystemClock
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Disposable emulator only. These checks use synthetic credentials and an empty location table. */
@RunWith(AndroidJUnit4::class)
class P0ReleaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private fun notice() = notifications.activeNotifications.firstOrNull {
        it.notification.channelId == "automationcompanion_tracking"
    }

    @Before fun isolated() {
        assumeTrue(Build.MODEL.contains("sdk", true) && args.getString("disposable") == "true")
    }

    @Test fun privateLlamaLibraryLoads() {
        assumeTrue(android.os.Process.is64Bit())
        assertTrue(org.codeshipping.llamakotlin.LlamaModel.getVersion().isNotBlank())
        java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val libraries = apk.entries().asSequence().filter { it.name.endsWith("/libllama-android.so") }.toList()
            assertTrue(libraries.isNotEmpty())
            for (entry in libraries) {
                val bytes = apk.getInputStream(entry).use { it.readBytes() }
                val constants = bytes.toString(Charsets.ISO_8859_1)
                assertTrue(entry.name, constants.contains("Prompt redacted"))
                assertFalse(entry.name, constants.contains("Prompt: %.100s"))
            }
        }
    }

    @Test fun locationListAllowsDeclineAndStopWhenNotificationsAreDenied() = runBlocking {
        assumeTrue(!notifications.areNotificationsEnabled())
        assumeTrue(context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
        val dao = AppDatabase.get(context).slotDao()
        check(dao.getLocationSlots().isEmpty())
        val ui = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        suspend fun find(label: String): AccessibilityNodeInfo {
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
        suspend fun press(label: String) {
            val control = generateSequence(find(label)) { it.parent }.first { it.isClickable && it.isEnabled }
            check(control.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        val now = System.currentTimeMillis()
        val id = LocationAutomationController.save(context, Slot(
            lat = 12.9716, lng = 77.5946, radiusMeters = 200f,
            startMillis = now + 3_600_000L, endMillis = now + 7_200_000L, actions = emptyList()
        ))
        try {
            ActivityScenario.launch(LocationSlotsActivity::class.java).use {
                find("Stop all")
                press("Allow")
                assertTrue(LOCATION_DISCLOSURE.contains("Wi-Fi"))
                find(LOCATION_DISCLOSURE)
                press("Cancel")
                press("Stop all")
                withTimeout(12000) { while (dao.getById(id)!!.enabled) delay(100) }
                assertNull(notice())
                assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION))
            }
        } finally {
            LocationAutomationController.delete(context, id)
        }
        Unit
    }

    @Test fun accessibilitySubscriptionsEndWithTheirFeature() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        awaitRecorderTestService(ui)
        val service = requireNotNull(AccessibilityRouter.getService())
        val keyFlag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val base = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val listener = object : AccessibilityFeature {
            override val eventTypes = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        }
        assertEquals(base, service.serviceInfo.eventTypes)
        assertEquals(0, service.serviceInfo.flags and keyFlag)
        try {
            inst.runOnMainSync { AccessibilityRouter.register(listener) }
            assertEquals(base or listener.eventTypes, service.serviceInfo.eventTypes)
        } finally {
            inst.runOnMainSync { AccessibilityRouter.unregister(listener) }
        }
        assertEquals(base, service.serviceInfo.eventTypes)
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { check(startTestRemote(it)) }
                withTimeout(6000) { while (service.serviceInfo.flags and keyFlag == 0) delay(100) }
            } finally {
                inst.runOnMainSync { HardwareButtonMapper.deactivate() }
            }
            withTimeout(6000) { while (service.serviceInfo.flags and keyFlag != 0) delay(100) }
        }
        Unit
    }

    @Test fun retiredLocationServiceAndPermissionAreAbsent() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse(info.requestedPermissions.orEmpty().contains(Manifest.permission.FOREGROUND_SERVICE_LOCATION))
        val service = Intent().setClassName(context.packageName, context.packageName +
            ".features.system_context_automation.location.engine.location_receiver.TrackingForegroundService")
        assertNull(context.packageManager.resolveService(service, 0))
    }

    @Test fun encryptedStorageMigratesKnownKeysAndRejectsInsecureCloudSettings() = runBlocking {
        val secure = SecurePrefsHelper.getSecurePrefs(context)
        // Recorder fixtures may have restored the four settings to their blank defaults.
        assumeTrue(SecurePrefsHelper.getApiKey(context).isBlank() &&
            SecurePrefsHelper.getBaseUrl(context).isBlank() && SecurePrefsHelper.getModelName(context).isBlank())
        check(SecurePrefsHelper.clearAll(context))
        val raw = context.getSharedPreferences("cloud_api_secure_prefs", Context.MODE_PRIVATE)
        val key = "synthetic-p0-secret"
        try {
            check(raw.edit().putString(SecurePrefsHelper.KEY_API_KEY, key).commit())
            SecurePrefsHelper.migrateLegacyEntries(raw, secure)
            assertEquals(key, SecurePrefsHelper.getApiKey(context))
            assertFalse(raw.contains(SecurePrefsHelper.KEY_API_KEY))
            assertFalse(raw.all.values.any { it.toString().contains(key) })
            check(raw.edit().putString(SecurePrefsHelper.KEY_BASE_URL, "https://stale.example").commit())
            SecurePrefsHelper.migrateLegacyEntries(raw, secure)
            assertFalse(raw.contains(SecurePrefsHelper.KEY_BASE_URL))
            assertEquals("", SecurePrefsHelper.getBaseUrl(context))
            val cloud = CloudApiLLMEngine.getInstance(context)
            cloud.saveAndConnect(CLOUD_API_PROVIDERS.first { it.id == "custom" },
                "http://invalid.example/v1/chat/completions", "fixture", "another-secret")
            assertTrue(cloud.errorMessage.value.orEmpty().contains("HTTPS"))
            assertEquals(key, SecurePrefsHelper.getApiKey(context))
            assertEquals("", cloud.baseUrl)
        } finally {
            raw.edit().remove(SecurePrefsHelper.KEY_API_KEY).commit()
            SecurePrefsHelper.clearAll(context)
        }
        Unit
    }

    @Test fun cloudRequestsStayOnTheChosenEndpoint() = runBlocking {
        val engine = CloudApiLLMEngine.getInstance(context)
        assumeTrue(engine.apiKey.isBlank() && engine.baseUrl.isBlank() && engine.modelName.isBlank())
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        val listener = java.net.ServerSocket(0, 4, loopback)
        val trap = java.net.ServerSocket(0, 1, loopback)
        val url = "http://127.0.0.1:${listener.localPort}/v1/chat/completions"
        val target = "http://127.0.0.1:${trap.localPort}/redirect"
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val worker = kotlin.concurrent.thread(isDaemon = true) {
            try {
                repeat(4) { index ->
                    listener.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().bufferedReader()
                        val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                        val length = headers.firstOrNull { it.startsWith("Content-Length:", true) }
                            ?.substringAfter(':')?.trim()?.toInt() ?: 0
                        val body = buildString { repeat(length) { append(input.read().toChar()) } }
                        requests.add(headers.joinToString("\n") + "\n" + body)
                        val response = when (index) {
                            0 -> """{"data":[{"id":"fixture"}]}"""
                            3 -> ""
                            else -> """{"choices":[{"message":{"content":"fixture answer"}}]}"""
                        }
                        val status = if (index == 3) "307 Temporary Redirect\r\nLocation: $target" else "200 OK"
                        socket.getOutputStream().write(("HTTP/1.1 $status\r\nConnection: close\r\n" +
                            "Content-Length: ${response.length}\r\n\r\n$response").toByteArray())
                    }
                }
            } catch (e: java.net.SocketException) { if (!listener.isClosed) throw e }
        }
        try {
            val key = "fixture-secret"
            assertEquals(listOf("fixture"), engine.getAvailableModels(key, url))
            engine.saveAndConnect(CLOUD_API_PROVIDERS.first { it.id == "custom" }, url, "fixture", key)
            val messages = listOf(mapOf("role" to "user", "content" to "fixture question"))
            assertEquals("fixture answer", engine.chatForQAWithHistory(messages))
            assertNull(engine.getAvailableModels(key, url))
            assertEquals(4, requests.size)
            assertTrue(requests.first().startsWith("GET /v1/models "))
            assertTrue(requests[2].contains("fixture question"))
            assertTrue(requests.all { it.contains("Authorization: Bearer $key", ignoreCase = true) })
            trap.soTimeout = 300
            try {
                trap.accept().use { fail("A redirect contacted the wrong server") }
            } catch (_: java.net.SocketTimeoutException) { /* No connection. */ }
        } finally {
            listener.close()
            trap.close()
            worker.join(1000)
            engine.close()
            SecurePrefsHelper.clearAll(context)
        }
        Unit
    }

    /** Start separate instrumentation processes for each phase. Revoke background access before the last. */
    @Test fun registrationAcrossRestartAndPermissionLoss() = runBlocking {
        val phase = args.getString("recovery")
        assumeTrue(phase in listOf("seed", "restart", "revoked"))
        val dao = AppDatabase.get(context).slotDao()
        val marker = context.getSharedPreferences("geofence_test", Context.MODE_PRIVATE)
        if (phase == "seed") {
            check(dao.getLocationSlots().isEmpty())
            val now = System.currentTimeMillis()
            val id = LocationAutomationController.save(context, Slot(
                lat = 12.9716, lng = 77.5946, radiusMeters = 200f,
                startMillis = now + 3_600_000L, endMillis = now + 7_200_000L, actions = emptyList()
            ))
            check(marker.edit().putLong("slot", id).commit())
            assertEquals(1, LocationAutomationController.monitoringCount(context))
        } else {
            val id = marker.getLong("slot", -1)
            check(dao.getLocationSlots().single().id == id)
            try {
                LocationAutomationController.reconcile(context, resetPresence = true)
                val active = phase == "restart"
                assertEquals(if (active) 1 else 0, LocationAutomationController.monitoringCount(context))
                assertEquals(active, LocationAutomationController.hasCurrentGeofence(context, id))
                assertEquals(!active, id in LocationAutomationController.unmonitoredSlotIds.value)
                assertTrue(dao.getById(id)!!.enabled)
                assertFalse(dao.getById(id)!!.isInsideGeofence)
                withTimeout(5000) { while ((notice() != null) != active) delay(100) }
            } finally {
                if (phase == "revoked") {
                    LocationAutomationController.delete(context, id)
                    marker.edit().remove("slot").commit()
                }
            }
        }
        Unit
    }

    @Test fun crossingWithDisplayOff() = runBlocking {
        assumeTrue(args.getString("crossing") == "true")
        val dao = AppDatabase.get(context).slotDao()
        assumeTrue(dao.getLocationSlots().isEmpty())
        val client = LocationServices.getFusedLocationProviderClient(context)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val power = context.getSystemService(android.os.PowerManager::class.java)
        fun key(name: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("input keyevent KEYCODE_$name")
            ).use { it.readBytes() }
        }
        suspend fun fix(inside: Boolean) {
            client.setMockLocation(Location("fused").apply {
                latitude = 12.9716
                longitude = if (inside) 77.5946 else 77.50
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                time = System.currentTimeMillis()
            }).await()
        }
        client.setMockMode(true).await()
        try {
            fix(false)
            val now = System.currentTimeMillis()
            val id = LocationAutomationController.save(context, Slot(
                lat = 12.9716, lng = 77.5946, radiusMeters = 200f,
                startMillis = now + 3_600_000L, endMillis = now + 7_200_000L, actions = emptyList()
            ))
            try {
                assertTrue(LocationAutomationController.hasCurrentGeofence(context, id))
                key("HOME")
                key("SLEEP")
                withTimeout(5000) { while (power.isInteractive) delay(100) }
                for (inside in listOf(true, false)) {
                    withTimeout(60_000L) {
                        while (dao.getById(id)!!.isInsideGeofence != inside) {
                            fix(inside)
                            delay(1500)
                        }
                    }
                    assertNull(dao.getById(id)!!.lastExecutedDay)
                }
            } finally {
                key("WAKEUP")
                LocationAutomationController.delete(context, id)
            }
        } finally {
            client.setMockMode(false).await()
        }
        Unit
    }

    @Test fun notificationAndStop() = runBlocking {
        val dao = AppDatabase.get(context).slotDao()
        assumeTrue(dao.getLocationSlots().isEmpty())
        val realRegistration = args.getString("register") == "true"
        val now = System.currentTimeMillis()
        val id = LocationAutomationController.save(context, Slot(
            lat = 12.9716, lng = 77.5946, radiusMeters = 200f,
            startMillis = now + 3_600_000L, endMillis = now + 7_200_000L, actions = emptyList()
        ))
        try {
            if (realRegistration) {
                assertEquals("Play services registration", 1, LocationAutomationController.monitoringCount(context))
                assertFalse(id in LocationAutomationController.unmonitoredSlotIds.value)
            } else {
                assertTrue(id in LocationAutomationController.unmonitoredSlotIds.value)
                // Test the notification independently even on devices without usable Play services.
                LocationMonitoringNotice.update(context, 1)
            }
            if (args.getString("notifications") == "denied") {
                assertFalse(notifications.areNotificationsEnabled())
                assertNull(notice())
                assertTrue(dao.getById(id)!!.enabled)
                LocationAutomationController.stopAll(context)
            } else {
                assertTrue(notifications.areNotificationsEnabled())
                withTimeout(5000) { while (notice() == null) delay(100) }
                val posted = requireNotNull(notice()).notification
                assertEquals(0, posted.flags and android.app.Notification.FLAG_FOREGROUND_SERVICE)
                assertNotNull(posted.contentIntent)
                posted.actions.single { it.title == "Stop all" }.actionIntent.send()
            }
            withTimeout(12000) { while (dao.getById(id)!!.enabled || notice() != null) delay(100) }
            assertEquals(0, LocationAutomationController.monitoringCount(context))
            assertFalse(id in LocationAutomationController.unmonitoredSlotIds.value)
            LocationAutomationController.reconcile(context)
            assertFalse(dao.getById(id)!!.enabled)
        } finally {
            LocationAutomationController.delete(context, id)
            LocationMonitoringNotice.cancel(context)
        }
    }
}

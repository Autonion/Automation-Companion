package com.autonion.automationcompanion

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.models.NotificationType
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState.CONNECTED
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState.DISCONNECTED
import com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils
import com.autonion.automationcompanion.features.system_context_automation.wifi.engine.WiFiMonitorManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in only on a clean Google APIs AVD with AndroidWifi and notification access. */
@RunWith(AndroidJUnit4::class)
class PhaseAWifiEmulatorTest {
    @Test fun screenOffDisconnectAndReconnect() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("phaseAIsolated") == "yes" && Build.MODEL.contains("sdk", true) &&
            Build.HARDWARE in listOf("ranchu", "goldfish"))
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext
        val dao = AppDatabase.get(app).slotDao()
        assumeTrue(dao.getAllEnabled().isEmpty())
        val notifications = app.getSystemService(NotificationManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        val allowed = PermissionUtils.isLocationPermissionGranted(app)
        assertEquals(args.getString("named") == "yes", allowed)
        val created = mutableMapOf<String, Long>()
        fun shell(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
        suspend fun expect(state: WiFi.ConnectionState) {
            val expected = setOf("PhaseA-Any-$state") + if (allowed) setOf("PhaseA-Test-$state") else emptySet()
            fun titles() = notifications.activeNotifications.mapNotNull {
                it.notification.extras.getString(Notification.EXTRA_TITLE)
            }.filter { it.startsWith("PhaseA-") }.toSet()
            val found = withTimeoutOrNull(35_000) {
                while (!titles().containsAll(expected)) delay(200)
                true
            }
            assertTrue("Missing $state notification, received ${titles()}", found == true)
            delay(500)
            assertEquals(expected, titles())
            expected.forEach { notifications.cancel(it.hashCode()) }
        }
        try {
            for (state in listOf(CONNECTED, DISCONNECTED)) {
                for ((type, name) in mapOf("Any" to null, "Test" to "AndroidWifi", "Other" to "NotThisNetwork")) {
                    val title = "PhaseA-$type-$state"
                    val config = Json.encodeToString(TriggerConfig.serializer(), WiFi(state, name))
                    created[title] = dao.insert(Slot(triggerType = "WIFI", triggerConfigJson = config,
                        actions = listOf(AutomationAction.NotificationAction(title, "Synthetic", NotificationType.SILENT, 0))))
                }
            }
            WiFiMonitorManager.initialize(app)
            expect(CONNECTED)
            shell("input keyevent KEYCODE_SLEEP")
            delay(1100)
            assertFalse(power.isInteractive)
            shell("svc wifi disable")
            expect(DISCONNECTED)
            shell("svc wifi enable")
            // The AVD defers automatic scans while asleep. Request the emulator's own network.
            delay(2500)
            shell("cmd wifi connect-network AndroidWifi open")
            expect(CONNECTED)
            assertFalse(power.isInteractive)
        } finally {
            WiFiMonitorManager.shutdown(app)
            shell("svc wifi enable")
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            for ((title, id) in created) {
                dao.getById(id)?.let { dao.delete(it) }
                notifications.cancel(title.hashCode())
            }
        }
    }
}

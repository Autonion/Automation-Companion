package com.autonion.automationcompanion

import android.app.UiAutomation
import android.os.Build
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.presentation.BATTERY_TIP_SEEN
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DeviceManagementScreen
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on an emulator where cycling Cross-Device Sync is safe. Never changes a battery setting. */
@RunWith(AndroidJUnit4::class)
class CrossDeviceBatteryTipTest {
    @Test fun skipKeepsSyncEnabledAndDoesNotNag() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("batteryTip") == "yes" &&
            Build.VERSION.SDK_INT >= 24 && Build.HARDWARE in setOf("ranchu", "goldfish"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val power = app.getSystemService(PowerManager::class.java)
        assumeTrue(!power.isIgnoringBatteryOptimizations(app.packageName))
        val ui = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val manager = CrossDeviceAutomationManager.getInstance(app)
        val enabled = manager.isFeatureEnabled()
        val prefs = app.getSharedPreferences("cross_device_prefs", 0)
        val seen = if (prefs.contains(BATTERY_TIP_SEEN)) prefs.getBoolean(BATTERY_TIP_SEEN, false) else null
        val toggle = "Cross-Device Sync"
        fun find(label: String, node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || node.packageName != app.packageName) return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target != null) return target
            }
            for (i in 0 until node.childCount) find(label, node.getChild(i))?.let { return it }
            return null
        }
        fun control(label: String): AccessibilityNodeInfo? {
            if (Build.VERSION.SDK_INT >= 34) ui.clearCache()
            return find(label, ui.rootInActiveWindow)
        }
        suspend fun waitFor(condition: () -> Boolean) {
            withTimeout(10000) { while (!condition()) delay(150) }
        }
        suspend fun click(label: String) {
            waitFor { control(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
        }
        suspend fun toggleSync(on: Boolean) {
            click(toggle)
            waitFor { manager.isFeatureEnabled() == on && control(toggle)?.isChecked == on }
        }
        try {
            prefs.edit().remove(BATTERY_TIP_SEEN).apply()
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { scene ->
                scene.onActivity { activity ->
                    manager.setFeatureEnabled(false)
                    activity.setContent {
                        AppTheme {
                            Surface(Modifier.fillMaxSize().systemBarsPadding()) { DeviceManagementScreen() }
                        }
                    }
                }
                toggleSync(true)
                waitFor { control("Open app info") != null }
                click("Not now")
                waitFor { prefs.getBoolean(BATTERY_TIP_SEEN, false) && control("Not now") == null }
                check(manager.isFeatureEnabled())
                toggleSync(false)
                check(AgentTransport.sessions.value.isEmpty())
                toggleSync(true)
                check(control("Not now") == null && control("Open app info") == null)
                check(!power.isIgnoringBatteryOptimizations(app.packageName))
            }
        } finally {
            if (manager.isFeatureEnabled() != enabled) manager.setFeatureEnabled(enabled)
            val restore = prefs.edit()
            if (seen == null) restore.remove(BATTERY_TIP_SEEN) else restore.putBoolean(BATTERY_TIP_SEEN, seen)
            restore.commit()
        }
    }
}

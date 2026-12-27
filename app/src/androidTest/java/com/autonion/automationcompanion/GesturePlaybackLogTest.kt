package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.OverlayService
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class GesturePlaybackLogTest {
    // Opt in with -e playbackLog yes on an idle device with Autonion Accessibility enabled.
    @Test fun onlyActivePlaybackEmitsAStopAndWritesOneLogEntry() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("playbackLog") == "yes")
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val app = inst.targetContext
        if (!AccessibilityRouter.isConnected.value) {
            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            runBlocking { withTimeout(180_000) { AccessibilityRouter.isConnected.first { it } } }
        }
        val service = checkNotNull(AccessibilityRouter.getService())
        val logs = AppDatabase.get(app).executionLogDao().getByCategory(LogCategory.GESTURE_RECORDING)
        val baseline = runBlocking { logs.first().maxOfOrNull { it.id } ?: 0L }
        val bus = LocalBroadcastManager.getInstance(app)
        val stops = AtomicInteger()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                stops.incrementAndGet()
            }
        }
        fun playEmptyLoop() {
            check(ActionManager.getActions().isEmpty())
            bus.sendBroadcastSync(Intent(OverlayService.ACTION_PLAY))
        }
        fun stop() = bus.sendBroadcastSync(Intent(OverlayService.ACTION_STOP))
        bus.registerReceiver(receiver, IntentFilter("PLAYBACK_STOPPED"))
        try {
            inst.runOnMainSync {
                stop()
                service.onInterrupt()
            }
            inst.waitForIdleSync()
            assertEquals(0, stops.get())

            inst.runOnMainSync {
                playEmptyLoop()
                stop()
                stop()
            }
            inst.waitForIdleSync()
            assertEquals(1, stops.get())

            // Natural completion also echoes ACTION_STOP to the overlay.
            inst.runOnMainSync { playEmptyLoop() }
            val entries = runBlocking {
                withTimeout(5_000) {
                    logs.first { rows ->
                        rows.count { it.id > baseline && it.title == "Playback stopped" } >= 2
                    }
                }
            }
            inst.waitForIdleSync()
            assertEquals(2, stops.get())
            val messages = entries.filter { it.id > baseline && it.title == "Playback stopped" }
                .map { it.message }.sorted()
            assertEquals(listOf("Completed 0 loop(s)", "Completed 1 loop(s)"), messages)
        } finally {
            bus.unregisterReceiver(receiver)
        }
    }
}

package com.autonion.automationcompanion

import android.content.ClipData
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import com.autonion.automationcompanion.features.cross_device_automation.event_source.ClipboardMonitor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ClipboardPrivacyTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext

    @Test fun desktopSnapshotsCannotOptAnUnpairedPreviewIntoClipboardSync() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            app.packageName.endsWith(".lanpreview") && Build.VERSION.SDK_INT >= 37)
        val manager = CrossDeviceAutomationManager.getInstance(app)
        assumeTrue(!manager.isFeatureEnabled() && !manager.isClipboardSyncEnabled() &&
            manager.deviceAuthManager.rememberedDevices().isEmpty())
        fun snapshot(payload: String) {
            manager.onMessageReceived("fixture",
                """{"type":"clipboard.sync_state_changed","payload":$payload}""")
        }
        try {
            manager.setFeatureEnabled(true)
            for (payload in listOf("{}", """{"enabled":"true"}""", """{"enabled":true}""")) {
                snapshot(payload)
                assertFalse(manager.isClipboardSyncEnabled())
                assertFalse(manager.clipboardSyncStateFlow.value)
            }
            manager.setClipboardSyncEnabled(true)
            assertTrue(manager.clipboardSyncStateFlow.value)
            snapshot("""{"enabled":false}""")
            assertFalse(manager.isClipboardSyncEnabled())
            manager.setFeatureEnabled(false)
            snapshot("""{"enabled":true}""")
            assertFalse(manager.isClipboardSyncEnabled())
        } finally {
            manager.setClipboardSyncEnabled(false)
            manager.setFeatureEnabled(false)
        }
    }

    @Test fun disabledResumeAndLateChecksNeverReadClipboard() {
        val enabled = AtomicBoolean(false)
        val reads = AtomicInteger()
        val received = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val receiver = object : EventReceiver {
            override suspend fun onEventReceived(event: RawEvent) {
                assertEquals("clipboard.text_copied", event.type)
                assertEquals("sample", event.payload["text"])
                received.countDown()
                try { awaitCancellation() } finally { cancelled.countDown() }
            }
        }
        // Exercise Android's listener lifecycle with synthetic input only.
        val monitor = ClipboardMonitor(receiver, enabled::get) {
            reads.incrementAndGet()
            ClipData.newPlainText("test", "sample")
        }
        try {
            inst.runOnMainSync {
                monitor.start(app)
                monitor.checkNow(app)
                monitor.checkNow(null)
                assertEquals(0, reads.get())
                enabled.set(true)
                monitor.start(app)
                monitor.checkNow(app)
            }
            assertTrue(received.await(5, TimeUnit.SECONDS))
            inst.runOnMainSync {
                enabled.set(false)
                val before = reads.get()
                monitor.checkNow(null)
                monitor.checkNow(app)
                monitor.stop()
                enabled.set(true)
                monitor.checkNow(app)
                assertEquals(before, reads.get())
            }
            assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        } finally {
            inst.runOnMainSync { monitor.stop() }
        }
    }
}

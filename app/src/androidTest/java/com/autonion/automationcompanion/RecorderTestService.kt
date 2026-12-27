package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.AutomationService
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue

/** Starting instrumentation kills the previous app process, including its bound service. Rebind
 * an already-enabled service on the emulator. Preserve the complete original settings value. */
internal fun awaitRecorderTestService(ui: UiAutomation) {
    if (AccessibilityRouter.isServiceConnected()) return
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    val configured = Settings.Secure.getString(ctx.contentResolver,key).orEmpty()
    val component = ComponentName(ctx,AutomationService::class.java)
    val entries = configured.split(':')
    assumeTrue("Enable Autonion Accessibility on the test emulator", entries.any { ComponentName.unflattenFromString(it) == component })
    if (Build.MODEL.contains("sdk", true)) withRecorderServiceDisabled(ui) { SystemClock.sleep(300) }
    val deadline = SystemClock.uptimeMillis() + 6000
    while (!AccessibilityRouter.isServiceConnected() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(100)
    assertTrue("Accessibility service did not bind", AccessibilityRouter.isServiceConnected())
}

internal fun withRecorderServiceDisabled(ui: UiAutomation, verify: () -> Unit) {
    assumeTrue("Permission changes require the disposable emulator", Build.MODEL.contains("sdk", true))
    val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    val configured = Settings.Secure.getString(ctx.contentResolver, key).orEmpty()
    val component = ComponentName(ctx, AutomationService::class.java)
    val remaining = configured.split(':').filter { ComponentName.unflattenFromString(it) != component }
    ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
    try {
        Settings.Secure.putString(ctx.contentResolver, key, remaining.joinToString(":"))
        verify()
    } finally {
        Settings.Secure.putString(ctx.contentResolver, key, configured)
        ui.dropShellPermissionIdentity()
    }
}

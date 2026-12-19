package com.autonion.automationcompanion

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.content.ComponentName
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareRemoteForegroundService
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in only. Physical run requires one Volume Down press about four seconds after screen off. */
@RunWith(AndroidJUnit4::class)
class RestoredRemoteDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val mapper = HardwareButtonMapper
    private val power = app.getSystemService(PowerManager::class.java)
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM)
    private fun levels() = streams.map { audio.getStreamVolume(it) }
    private fun note(text: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\nRESTORE $text\n") })
    private fun activeNotice() = notifications.activeNotifications.firstOrNull { it.id == 2001 }?.notification
    private fun filtering() = checkNotNull(AccessibilityRouter.getService()).serviceInfo.flags and
        AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0

    private fun await(label: String, timeout: Long = 8000, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < end) { label }
            SystemClock.sleep(90)
        }
    }

    private fun stopped() {
        await("Remote or playback still running") {
            !mapper.isActive.value && !mapper.isStarting.value && !filtering() &&
                activeNotice() == null && !audio.isMusicActive && audio.activePlaybackConfigurations.isEmpty()
        }
        inst.runOnMainSync { assertFalse(mapper.audioPlaying) }
    }

    @Test fun remoteUsesConnectedDeviceService() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val info = app.packageManager.getServiceInfo(
            ComponentName(app, HardwareRemoteForegroundService::class.java), 0
        )
        assertFalse(info.exported)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE, info.foregroundServiceType)
        if (Build.VERSION.SDK_INT >= 34) {
            for (permission in listOf(android.Manifest.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE,
                android.Manifest.permission.CHANGE_WIFI_MULTICAST_STATE)) {
                assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(permission))
            }
        }
    }

    @Test fun explicitStartAndTeardown() {
        val mode = InstrumentationRegistry.getArguments().getString("restoredRemote")
        val physical = mode == "physical" && Build.MODEL == "RMX5061" && android.os.Process.myUid() / 100000 == 10
        val emulator = mode == "disposable" && Build.HARDWARE in setOf("goldfish", "ranchu")
        assumeTrue((physical || emulator) && Build.VERSION.SDK_INT >= 28)
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun display(on: Boolean) {
            val key = if (on) "KEYCODE_WAKEUP" else "KEYCODE_SLEEP"
            ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent $key")).use { it.readBytes() }
            await("Display change failed") { power.isInteractive == on }
        }
        if (emulator) awaitRecorderTestService(ui)
        if (!AccessibilityRouter.isServiceConnected()) {
            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            note("waiting for Accessibility")
            await("Accessibility disconnected", 300_000) { AccessibilityRouter.isServiceConnected() }
        }
        val guard = app.getSystemService(KeyguardManager::class.java)
        val original = levels()
        val saved = mapper.loadMappings(app)
        check(!mapper.isActive.value && !mapper.isStarting.value && power.isInteractive)
        check(audio.mode == AudioManager.MODE_NORMAL && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)
        check(notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
        val alarm = app.getSystemService(AlarmManager::class.java).nextAlarmClock
        check(alarm == null || alarm.triggerTime > System.currentTimeMillis() + 180_000)
        check(original.all { it > 2 } && !audio.isVolumeFixed)
        ActivityScenario.launch(WiFiConfigActivity::class.java).use { screen ->
            screen.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            stopped()
            fun start(enabled: Boolean = true): RecordingDesktop {
                val peer = RecordingDesktop()
                screen.onActivity { check(startTestRemote(it, peer, screenOff = enabled)) }
                await("Remote did not start") { mapper.isActive.value && filtering() }
                assertNull(mapper.lastStopReason.value)
                inst.runOnMainSync { assertEquals(enabled, mapper.audioPlaying) }
                if (enabled) await("No active audio track") { audio.isMusicActive }
                else assertFalse(audio.isMusicActive)
                assertEquals(original, levels())
                return peer
            }
            try {
                val missing = RecordingDesktop().apply { online = false }
                screen.onActivity { assertFalse(startTestRemote(it, missing, screenOff = true)) }
                stopped()
                start(false)
                mapper.deactivate()
                stopped()
                note("no audio before start, offline, or disabled")
                start()
                inst.runOnMainSync { mapper.deactivate(); assertFalse(mapper.audioPlaying) }
                stopped()
                assertNull(mapper.lastStopReason.value)
                note("in-app Stop released audio")
                start()
                if (notifications.areNotificationsEnabled()) {
                    await("Missing notification Stop") { activeNotice()?.actions?.any { it.title == "Stop" } == true }
                    activeNotice()!!.actions.first { it.title == "Stop" }.actionIntent.send()
                    stopped()
                    note("notification Stop released audio")
                } else {
                    mapper.deactivate()
                    stopped()
                }
                val lost = start()
                lost.online = false
                mapper.checkConnection()
                stopped()
                lost.online = true
                SystemClock.sleep(450)
                stopped()
                assertEquals("Desktop disconnected. Hardware Remote stopped.", mapper.lastStopReason.value)
                note("disconnect released audio and reconnect did not restart it")
                val failed = start()
                failed.accepts = false
                inst.runOnMainSync {
                    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                        assertTrue(mapper.onKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_VOLUME_UP)))
                    }
                }
                stopped()
                note("failed send released audio")
                val last = start()
                note("screen off now")
                display(false)
                SystemClock.sleep(1600)
                if (physical) {
                    val end = SystemClock.elapsedRealtime() + 17_000
                    while (last.keys.isEmpty() && !power.isInteractive && SystemClock.elapsedRealtime() < end) {
                        SystemClock.sleep(100)
                    }
                    SystemClock.sleep(1000)
                }
                note("off=${!power.isInteractive} keys=${last.keys.toList()} levels=${levels()} playing=${audio.isMusicActive}")
                assertFalse(power.isInteractive)
                assertTrue(audio.isMusicActive)
                last.online = false
                mapper.checkConnection()
                stopped()
                note("screen-off disconnect released audio")
                if (physical) assertEquals(listOf("Down"), last.keys.toList())
            } finally {
                inst.runOnMainSync { mapper.deactivate() }
                if (!power.isInteractive) display(true)
                if (physical) note("unlock to finish")
                if (physical) await("Unlock clone", 160_000) { !guard.isKeyguardLocked && power.isInteractive }
                stopped()
                if (levels() != original && audio.mode == AudioManager.MODE_NORMAL) {
                    screen.onActivity {
                        val stream = AudioManager.STREAM_MUSIC
                        if (audio.getStreamVolume(stream) < original[0]) audio.setStreamVolume(stream, original[0], 0)
                    }
                    SystemClock.sleep(850)
                }
                note("final levels=${levels()} active=${mapper.isActive.value} music=${audio.isMusicActive}")
                assertEquals(saved, mapper.loadMappings(app))
                assertEquals(original, levels())
            }
        }
    }
}

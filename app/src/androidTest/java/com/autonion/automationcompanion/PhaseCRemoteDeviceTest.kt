package com.autonion.automationcompanion

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.engine.DesktopAction
import com.autonion.automationcompanion.features.cross_device_automation.engine.GestureType
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteTarget
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

internal class RecordingDesktop : RemoteTarget {
    @Volatile var online = true
    @Volatile var accepts = true
    val keys = CopyOnWriteArrayList<String>()
    override fun connected() = online
    override fun sendKey(key: String): Boolean {
        if (!online || !accepts) return false
        keys.add(key)
        return true
    }
}

internal fun startTestRemote(context: Context, peer: RecordingDesktop = RecordingDesktop(), screenOff: Boolean = false) =
    HardwareButtonMapper.start(context, mapOf(
        (KeyEvent.KEYCODE_VOLUME_UP to GestureType.SINGLE_TAP) to DesktopAction.SendKey("Up"),
        (KeyEvent.KEYCODE_VOLUME_DOWN to GestureType.SINGLE_TAP) to DesktopAction.SendKey("Down")
    ), peer, screenOff = screenOff)

@RunWith(AndroidJUnit4::class)
class PhaseCRemoteDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val mapper = HardwareButtonMapper
    private val emulator = Build.HARDWARE in setOf("ranchu", "goldfish")
    private fun note(text: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\nPHASEC $text\n") })

    private fun await(label: String, timeout: Long = 6_000, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { label }
            SystemClock.sleep(100)
        }
    }

    @Test fun remoteSession() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("phaseCRemote") == "yes")
        assumeTrue(emulator || (android.os.Process.myUid() / 100000 == 10 && Build.MODEL == "RMX5061"))
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun key(name: String) {
            ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent $name")).use { it.readBytes() }
        }
        if (!AccessibilityRouter.isServiceConnected()) {
            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            note("waiting for Accessibility")
            await("Connect Accessibility", 300_000) { AccessibilityRouter.isServiceConnected() }
        }
        val audio = app.getSystemService(AudioManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        val notices = app.getSystemService(NotificationManager::class.java)
        fun notification() = notices.activeNotifications.firstOrNull { it.id == 2001 }?.notification
        fun filtering() = checkNotNull(AccessibilityRouter.getService()).serviceInfo.flags and
            AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0
        fun stopped() = await("Remote still active") {
            !mapper.isStarting.value && !mapper.isActive.value && !filtering() && notification() == null
        }
        fun tap() = inst.runOnMainSync {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                assertTrue(mapper.onKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_VOLUME_UP)))
            }
        }
        fun levels() = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM)
            .map { audio.getStreamVolume(it) }
        val physicalKeys = InstrumentationRegistry.getArguments().getString("phaseCKeys") == "yes"
        val before = levels()
        val lock = app.getSystemService(android.app.KeyguardManager::class.java)
        val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM)
        fun safe() {
            check(!audio.isMusicActive && audio.mode == AudioManager.MODE_NORMAL)
            check(audio.ringerMode == AudioManager.RINGER_MODE_NORMAL && !audio.isVolumeFixed)
            check(notices.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL)
            val alarm = app.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock
            check(alarm == null || alarm.triggerTime > System.currentTimeMillis() + 180_000)
            if (Build.VERSION.SDK_INT >= 26) check(audio.activePlaybackConfigurations.isEmpty())
        }
        if (physicalKeys) {
            safe()
            check(before.all { it > 2 })
        }
        val saved = mapper.loadMappings(app)
        check(!audio.isMusicActive && !mapper.isActive.value && !mapper.isStarting.value)
        ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
            scenario.onActivity { it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            fun start(): RecordingDesktop {
                val peer = RecordingDesktop()
                scenario.onActivity { check(startTestRemote(it, peer)) }
                await("No key filter") { mapper.isActive.value && filtering() }
                check(!audio.isMusicActive)
                assertEquals(before, levels())
                return peer
            }
            try {
                scenario.onActivity { check(!mapper.start(it, emptyMap(), RecordingDesktop())) }
                stopped()
                val peer = start()
                tap()
                assertEquals(listOf("Up"), peer.keys.toList())
                val stop = notification()?.actions?.firstOrNull { it.title == "Stop" }?.actionIntent
                if (stop != null) {
                    stop.send()
                    note("notification Stop")
                } else {
                    check(!notices.areNotificationsEnabled())
                    mapper.deactivate()
                    note("in-app Stop with notifications off")
                }
                stopped()
                val lost = start()
                lost.online = false
                mapper.checkConnection()
                stopped()
                val failed = start()
                failed.accepts = false
                tap()
                stopped()
                assertTrue(failed.keys.isEmpty())
                note("disconnect and send failure stopped the service")
                val last = start()
                if (physicalKeys) {
                    fun observe(phase: String, timeout: Long) {
                        val startLevels = levels()
                        last.keys.clear()
                        note("press Volume Down $phase")
                        val end = SystemClock.elapsedRealtime() + timeout
                        while (last.keys.isEmpty() && levels() == startLevels && SystemClock.elapsedRealtime() < end) {
                            SystemClock.sleep(100)
                        }
                        SystemClock.sleep(600)
                        note("$phase key delivery=${last.keys.toList()} levels=${levels()} interactive=${power.isInteractive}")
                        check(last.keys.size <= 1 && last.keys.all { it == "Down" })
                    }
                    safe()
                    observe("screen-on", 90_000)
                    safe()
                    key("KEYCODE_SLEEP")
                    await("Screen still on") { !power.isInteractive }
                    SystemClock.sleep(1200)
                    observe("screen-off", 24_000)
                }
                mapper.deactivate()
                stopped()
                assertEquals(saved, mapper.loadMappings(app))
                if (!physicalKeys) assertEquals(before, levels())
                check(!audio.isMusicActive)
                note("remote cleanup complete")
            } finally {
                inst.runOnMainSync { mapper.deactivate() }
                if (physicalKeys) {
                    if (!power.isInteractive) key("KEYCODE_WAKEUP")
                    if (lock.isKeyguardLocked) note("unlock after remote")
                    await("Unlock the phone after key checks", 180_000) {
                        power.isInteractive && !lock.isKeyguardLocked
                    }
                    SystemClock.sleep(1400)
                    if (before != levels()) {
                        safe()
                        scenario.onActivity {
                            streams.forEachIndexed { index, stream ->
                                if (audio.getStreamVolume(stream) < before[index]) {
                                    audio.setStreamVolume(stream, before[index], AudioManager.FLAG_SHOW_UI)
                                }
                            }
                        }
                        SystemClock.sleep(650)
                    }
                    note("key check restored=${levels()}")
                    assertEquals(before, levels())
                }
            }
        }
        if (InstrumentationRegistry.getArguments().getString("phaseCAudio") == "yes") {
            SystemClock.sleep(1800)
            PhaseCAudioDeviceTest().screenOffVolumeReadback()
        }
    }
}

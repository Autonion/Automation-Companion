package com.autonion.automationcompanion

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.UiAutomation
import android.content.Intent
import android.database.ContentObserver
import android.media.AudioManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt in via -e remoteProbe physical. Run only with an operator holding the unlocked clone.
 * For -e routes session, observer or combined, press Volume Down after the screen goes dark.
 * If no callback arrives, acknowledge the press with run-as in the clone by creating
 * cache/remote-probe-next. The combined route limits the partial wake lock to 110 seconds.
 * For -e routes clipOnly, one short audible clip starts before screen off. Press immediately.
 * Unlock the clone when it wakes so the foreground test activity can restore any changed level.
 *
 * A completed test means the comparison ran and cleanup succeeded. Check the REMOTE lines for
 * actual events. An empty callback list alone cannot prove a physical button was pressed.
 * The local recording peer never sends desktop commands.
 */
@RunWith(AndroidJUnit4::class)
class RemoteScreenOffProbeTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val guard = app.getSystemService(KeyguardManager::class.java)
    private val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_ALARM)
    private fun levels() = streams.map { audio.getStreamVolume(it) }
    private fun note(text: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\nREMOTE $text\n") })
    private fun await(timeout: Long, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "Timed out waiting for device" }
            SystemClock.sleep(120)
        }
    }

    private fun idle() = audio.mode == AudioManager.MODE_NORMAL && !audio.isMusicActive &&
        audio.ringerMode == AudioManager.RINGER_MODE_NORMAL && audio.activePlaybackConfigurations.isEmpty() &&
        app.getSystemService(NotificationManager::class.java).currentInterruptionFilter ==
            NotificationManager.INTERRUPTION_FILTER_ALL

    /** Short audible sample for the explicitly opted-in diagnostic, never looped. */
    private fun chimes(): AudioTrack {
        val rate = 16000
        val notes = listOf(392.0, 440.0, 523.25, 587.33, 659.25, 587.33, 523.25, 440.0, 392.0, 329.63)
        val input = ShortArray(rate * notes.size) { index ->
            val t = index % rate / rate.toDouble()
            val envelope = minOf(t * 24, 1.0, (1 - t) * 5)
            (2200 * envelope * sin(2 * PI * notes[index / rate] * t)).toInt().toShort()
        }
        val sample = AudioTrack.Builder().setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        ).setAudioFormat(
            AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        ).setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(input.size * 2).build()
        try {
            check(sample.write(input, 0, input.size) == input.size)
            return sample
        } catch (error: Throwable) {
            sample.release()
            throw error
        }
    }

    @Test fun compareRoutes() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("remoteProbe") == "physical" && Build.MODEL == "RMX5061" &&
            android.os.Process.myUid() / 100000 == 10 && Build.VERSION.SDK_INT >= 28)
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun display(on: Boolean) {
            val key = if (on) "KEYCODE_WAKEUP" else "KEYCODE_SLEEP"
            ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent $key")).use { it.readBytes() }
            await(6000) { power.isInteractive == on }
        }
        if (!AccessibilityRouter.isServiceConnected()) {
            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            note("waiting for Accessibility")
            await(300_000) { AccessibilityRouter.isServiceConnected() }
        }
        check(!HardwareButtonMapper.isActive.value && !HardwareButtonMapper.isStarting.value)
        val desktop = RecordingDesktop()
        val stages = when (args.getString("routes")) {
            "clipOnly" -> listOf(4)
            "clipComparison" -> listOf(3, 4)
            "combined" -> listOf(3)
            "observer" -> listOf(2)
            "session" -> listOf(1)
            else -> listOf(1, 2, 3)
        }
        ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
            val original = levels()
            val marker = File(app.cacheDir, "remote-probe-next")
            marker.delete()
            check(original.all { it > 3 } && !audio.isVolumeFixed)
            val alarm = app.getSystemService(AlarmManager::class.java).nextAlarmClock
            check(alarm == null || alarm.triggerTime > System.currentTimeMillis() + 420_000)
            try {
                scenario.onActivity {
                    it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    check(startTestRemote(it, desktop))
                }
                await(6000) { HardwareButtonMapper.isActive.value && idle() }
                note("started levels=$original")
                val immediate = stages == listOf(4)
                if (!immediate) {
                    display(false)
                    SystemClock.sleep(1800)
                }
                for (stage in stages) {
                    check(power.isInteractive == immediate && idle() && HardwareButtonMapper.isActive.value)
                    val before = levels()
                    desktop.keys.clear()
                    val provider = CopyOnWriteArrayList<Int>()
                    val changes = CopyOnWriteArrayList<Int>()
                    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                        override fun onChange(selfChange: Boolean) {
                            val index = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                            if (index != before.first() && index != changes.lastOrNull()) changes.add(index)
                        }
                    }
                    val session = if (stage == 1 || stage == 3) MediaSession(app, "RemoteProbe") else null
                    val clip = if (stage == 4) chimes() else null
                    val cpu = if (stage == 3) power.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "Autonion:RemoteProbe"
                    ) else null
                    try {
                        cpu?.acquire(110_000)
                        session?.apply {
                            setCallback(object : MediaSession.Callback() {}, Handler(Looper.getMainLooper()))
                            setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 15, 7) {
                                override fun onAdjustVolume(direction: Int) { provider.add(direction) }
                            })
                            setPlaybackState(PlaybackState.Builder()
                                .setState(PlaybackState.STATE_PAUSED, 0L, 0f).build())
                            isActive = true
                            // Check the callback wiring separately from Android's physical button routing.
                            controller.adjustVolume(AudioManager.ADJUST_LOWER, 0)
                            await(4000) { provider.isNotEmpty() }
                            note("stage=$stage controller check=${provider.toList()}")
                            check(provider.toList() == listOf(AudioManager.ADJUST_LOWER))
                            provider.clear()
                        }
                        if (stage >= 2) app.contentResolver.registerContentObserver(
                            Settings.System.CONTENT_URI, true, observer
                        )
                        note("stage=$stage ready levels=$before cpu=${cpu?.isHeld == true}")
                        if (clip != null) {
                            check(idle() && power.isInteractive == immediate)
                            note("Starting one short music sample")
                            clip.play()
                            SystemClock.sleep(650)
                            note("clip playing=${audio.isMusicActive}")
                            if (immediate) display(false)
                            val end = SystemClock.elapsedRealtime() + 9_400
                            while (SystemClock.elapsedRealtime() < end && audio.mode == AudioManager.MODE_NORMAL &&
                                !power.isInteractive && desktop.keys.isEmpty() && changes.isEmpty()) {
                                SystemClock.sleep(120)
                            }
                            clip.stop()
                        } else if (4 in stages) {
                            SystemClock.sleep(14_000)
                        } else {
                            await(100_000) {
                                marker.exists() || power.isInteractive || !idle() || desktop.keys.isNotEmpty() ||
                                    provider.isNotEmpty() || changes.isNotEmpty()
                            }
                        }
                        marker.delete()
                        SystemClock.sleep(700)
                        note("stage=$stage direct=${desktop.keys.toList()} provider=${provider.toList()} " +
                            "observer=${changes.toList()} after=${levels()} off=${!power.isInteractive}")
                        if (stage == 4) await(5000) { idle() }
                        check(!power.isInteractive && idle() && HardwareButtonMapper.isActive.value)
                    } finally {
                        clip?.release()
                        if (cpu?.isHeld == true) cpu.release()
                        if (stage >= 2) app.contentResolver.unregisterContentObserver(observer)
                        session?.release()
                    }
                }
            } finally {
                marker.delete()
                inst.runOnMainSync { HardwareButtonMapper.deactivate() }
                if (!power.isInteractive) display(true)
                note("unlock to finish")
                await(150_000) { power.isInteractive && !guard.isKeyguardLocked }
                await(8000) { idle() }
                if (original != levels()) {
                    scenario.onActivity {
                        streams.forEachIndexed { i, stream ->
                            val current = audio.getStreamVolume(stream)
                            if (current < original[i]) audio.setStreamVolume(stream, original[i], AudioManager.FLAG_SHOW_UI)
                        }
                    }
                    SystemClock.sleep(900)
                }
                note("cleaned up levels=${levels()}")
                assertEquals(original, levels())
                check(!HardwareButtonMapper.isActive.value)
            }
        }
    }
}

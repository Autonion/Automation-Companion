package com.autonion.automationcompanion.features.cross_device_automation.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.autonion.automationcompanion.automation.actions.volume.AndroidVolumeDevice
import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteVolumeEvents.Source

/** Owned by one explicitly started Hardware Remote session. All callbacks run on the main thread. */
internal class RemoteScreenOff(
    private val app: Context,
    private val mapped: Set<Int>,
    private val tap: (Int) -> Unit,
    private val failed: () -> Unit
) : AutoCloseable {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val events = RemoteVolumeEvents()
    private var track: AudioTrack? = null
    private var session: MediaSession? = null
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var registered = false
    private var observing = false
    private var baseline = 0
    private var closed = false

    val playing get() = track?.playState == AudioTrack.PLAYSTATE_PLAYING

    private val display = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            guarded { updateDisplay() }
        }
    }

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = guarded {
            if (!observing) return@guarded
            val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (level == baseline) return@guarded
            val code = if (level > baseline) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
            if (power.isInteractive || code !in mapped || audio.mode != AudioManager.MODE_NORMAL ||
                AndroidVolumeDevice.recentMediaWrite()) {
                baseline = level
                return@guarded
            }

            // Preserve the user's actual starting level. Don't force the phone to 50% or
            // overwrite a later change on Stop. If Android denies restoration, rebase once.
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, baseline, 0)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Media level could not be restored", e)
            }
            baseline = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            emit(code, Source.OBSERVER)
        }
    }

    private fun emit(code: Int, source: Source) {
        if (!power.isInteractive && code in mapped && audio.mode == AudioManager.MODE_NORMAL &&
            events.accept(code, source, SystemClock.elapsedRealtime())) tap(code)
    }

    fun directPress(code: Int) = events.accept(code, Source.KEY, SystemClock.elapsedRealtime())

    fun start() {
        check(!closed && track == null)
        // A static buffer is looped by AudioTrack. No background writer can race Stop or
        // start playing again after this session has been released.
        val sample = ShortArray(8000)
        val output = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(8000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(sample.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = output
        check(output.write(sample, 0, sample.size) == sample.size)
        check(output.setLoopPoints(0, sample.size, -1) == AudioTrack.SUCCESS)
        output.play()
        check(playing)

        val media = MediaSession(app, "HardwareRemote")
        session = media
        media.setCallback(object : MediaSession.Callback() {}, handler)
        media.setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 15, 7) {
            override fun onAdjustVolume(direction: Int) = guarded {
                when (direction) {
                    AudioManager.ADJUST_RAISE -> emit(KeyEvent.KEYCODE_VOLUME_UP, Source.PROVIDER)
                    AudioManager.ADJUST_LOWER -> emit(KeyEvent.KEYCODE_VOLUME_DOWN, Source.PROVIDER)
                }
            }
        })
        media.setPlaybackState(PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(app, display, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
        updateDisplay()
    }

    private fun updateDisplay() {
        if (power.isInteractive) {
            session?.isActive = false
            releaseScreenResources()
        } else if (!observing) {
            baseline = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            app.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
            observing = true
            session?.isActive = true
            cpu = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Autonion:HardwareRemote")
            cpu?.acquire(10 * 60_000L)
            // On newer Android versions high performance Wi-Fi locks are deprecated.
            if (Build.VERSION.SDK_INT < 34) {
                @Suppress("DEPRECATION")
                val wifiManager = app.getSystemService(WifiManager::class.java)
                wifi = wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Autonion:HardwareRemote")
                wifi?.acquire()
            }
        }
    }

    private inline fun guarded(block: () -> Unit) {
        if (closed) return
        try {
            block()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Screen-off remote failed", e)
            failed()
        }
    }

    private fun releaseScreenResources() {
        if (observing) release { app.contentResolver.unregisterContentObserver(observer) }
        observing = false
        cpu?.let { release { if (it.isHeld) it.release() } }
        cpu = null
        wifi?.let { release { if (it.isHeld) it.release() } }
        wifi = null
    }

    override fun close() {
        if (closed) return
        closed = true
        track?.let {
            release { it.stop() }
            release { it.release() }
        }
        track = null
        session?.let {
            release { it.isActive = false }
            release { it.release() }
        }
        session = null
        if (registered) release { app.unregisterReceiver(display) }
        registered = false
        releaseScreenResources()
        handler.removeCallbacksAndMessages(null)
    }

    private inline fun release(block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Remote resource cleanup failed", e)
        }
    }

    private companion object {
        const val TAG = "RemoteScreenOff"
    }
}

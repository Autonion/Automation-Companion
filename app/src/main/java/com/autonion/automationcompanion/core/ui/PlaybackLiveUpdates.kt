package com.autonion.automationcompanion.core.ui

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.autonion.automationcompanion.R

internal object PlaybackPreferences {
    const val LIVE = "live_updates"
    fun store(context: Context) = context.getSharedPreferences("playback_controls", Context.MODE_PRIVATE)
    fun enabled(context: Context) = store(context).getBoolean(LIVE, true)
    fun setEnabled(context: Context, enabled: Boolean) = store(context).edit().putBoolean(LIVE, enabled).apply()
}

/** Shares the service's existing notification. Android decides whether to promote it. */
internal class PlaybackLiveUpdates(
    private val context: Context,
    private val id: Int,
    private val channel: String,
    private val title: String,
    private val onCompact: (Boolean) -> Unit
) : SharedPreferences.OnSharedPreferenceChangeListener {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var stop: PendingIntent? = null
    private var finite = false
    private var requested = false
    private var compact = false
    private var detail = ""
    private var chip = ""
    private var lastPost = 0L
    private val publish = Runnable { post() }
    private val checkPromotion = object : Runnable {
        override fun run() {
            if (!requested || stop == null || Build.VERSION.SDK_INT < 36) return
            val promoted = runCatching {
                manager.activeNotifications.any { it.id == id && it.tag == null &&
                    it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0 }
            }.getOrDefault(false)
            if (compact && !promoted) {
                // Respect a dismissal/demotion for the rest of this run.
                requested = false
                post()
            }
            setCompact(promoted)
            if (requested) handler.postDelayed(this, 1500)
        }
    }

    fun begin(stopAction: PendingIntent, bounded: Boolean, text: String, short: String) {
        stop = stopAction
        finite = bounded
        detail = text
        chip = short
        PlaybackPreferences.store(context).registerOnSharedPreferenceChangeListener(this)
        configure()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (stop != null && (key == null || key == PlaybackPreferences.LIVE)) configure()
    }

    private fun configure() {
        handler.removeCallbacks(checkPromotion)
        requested = finite && Build.VERSION.SDK_INT >= 36 && PlaybackPreferences.enabled(context) &&
            runCatching { manager.areNotificationsEnabled() && manager.canPostPromotedNotifications() }.getOrDefault(false)
        if (!requested) setCompact(false)
        post()
        if (requested) handler.postDelayed(checkPromotion, 400)
    }

    fun update(text: String, short: String) {
        if (stop == null || (detail == text && chip == short)) return
        detail = text
        chip = short
        // Rapid gestures can complete several steps in one second. Publish only the latest one.
        handler.removeCallbacks(publish)
        handler.postAtTime(publish, lastPost + 750)
    }

    private fun post() {
        val action = stop ?: return
        handler.removeCallbacks(publish)
        lastPost = SystemClock.uptimeMillis()
        val builder = NotificationCompat.Builder(context, channel)
            .setContentTitle(title)
            .setContentText(detail)
            .setSmallIcon(R.drawable.ic_notification)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_delete, "Stop", action)
        if (Build.VERSION.SDK_INT >= 36 && requested) {
            builder.setRequestPromotedOngoing(true).setShortCriticalText(chip)
        }
        try {
            manager.notify(id, builder.build())
        } catch (_: SecurityException) {
            requested = false
            setCompact(false)
        }
    }

    private fun setCompact(value: Boolean) {
        if (value == compact) return
        compact = value
        onCompact(value)
    }

    fun end() {
        stop = null
        requested = false
        compact = false
        handler.removeCallbacks(publish)
        handler.removeCallbacks(checkPromotion)
        PlaybackPreferences.store(context).unregisterOnSharedPreferenceChangeListener(this)
    }
}

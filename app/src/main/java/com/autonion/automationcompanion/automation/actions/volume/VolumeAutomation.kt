package com.autonion.automationcompanion.automation.actions.volume

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class AndroidVolumeDevice(private val audio: AudioManager) : VolumeDevice {
    companion object {
        @Volatile private var lastMediaWrite: Long? = null

        // Settings observers do not identify the writer. Never turn a volume rule into a PC key.
        fun recentMediaWrite() = lastMediaWrite?.let { SystemClock.elapsedRealtime() - it in 0..1000 } == true
    }

    override fun range(control: VolumeControl): IntRange {
        if (control == VolumeControl.MODE) return AudioManager.RINGER_MODE_SILENT..AudioManager.RINGER_MODE_NORMAL
        val min = if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(control.stream) else 0
        return min..audio.getStreamMaxVolume(control.stream)
    }

    override fun read(control: VolumeControl): Int = when (control) {
        VolumeControl.MODE -> audio.ringerMode
        else -> audio.getStreamVolume(control.stream)
    }

    override fun write(control: VolumeControl, index: Int) {
        check(!audio.isVolumeFixed)
        if (control == VolumeControl.MODE) {
            audio.ringerMode = index
        } else {
            // Use normal, visible system controls. Don't play audio or take focus from another app.
            if (control == VolumeControl.MEDIA) lastMediaWrite = SystemClock.elapsedRealtime()
            audio.setStreamVolume(control.stream, index, AudioManager.FLAG_SHOW_UI or AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE)
        }
    }
}

internal object VolumeAutomation {
    private const val TAG = "VolumeAutomation"
    private const val CHANNEL = "volume_change_issues"
    private const val NOTICE = 23430
    private val verifier = VolumeVerifier()

    suspend fun apply(
        context: Context, levels: Map<VolumeControl, Int>, category: String, source: String, fromReview: Boolean = false
    ): VolumeResult = withContext(Dispatchers.IO) {
        val audio = context.getSystemService(AudioManager::class.java)
        val result = if (audio != null) verifier.apply(AndroidVolumeDevice(audio), levels)
            else VolumeResult(false, "Android audio service unavailable")
        if (result.matches) {
            DebugLogger.success(context, category, "Volume verified", result.detail, source)
        } else {
            val title = "Couldn’t confirm all volume settings"
            Log.w(TAG, "$source — ${result.detail}")
            DebugLogger.warning(context, category, title, result.detail, source)
            try {
                if (!fromReview) notifyIssue(context, title, result, category)
            } catch (e: RuntimeException) {
                // Reporting must never interrupt the remaining actions in this rule.
                Log.w(TAG, "Unable to post volume warning", e)
            }
        }
        result
    }

    // Android automatically dismisses a notification body tap, but not its action button.
    internal fun dismissReview(context: Context, created: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.activeNotifications.any {
                it.id == NOTICE && it.notification.extras.getLong("reviewCreated", -1) == created
            }) manager.cancel(NOTICE)
    }

    private fun notifyIssue(context: Context, title: String, result: VolumeResult, category: String) {
        val detail = result.detail
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED) return
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return
        if (!notifications.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 26) {
            notifications.createNotificationChannel(NotificationChannel(
                CHANNEL, "Volume changes", NotificationManager.IMPORTANCE_LOW
            ))
        }
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
        if (result.retry.isNotEmpty()) {
            val created = SystemClock.elapsedRealtime()
            notice.addExtras(Bundle().apply { putLong("reviewCreated", created) })
            val review = Intent(context, VolumeReviewActivity::class.java).apply {
                putExtra("created", created)
                putExtra("category", category)
                putExtra("detail", detail)
                result.retry.forEach { (control, index) -> putExtra(control.parameter, index) }
            }
            val open = PendingIntent.getActivity(context, NOTICE, review,
                PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            notice.setContentIntent(open).addAction(0, "Review levels", open)
                .setTimeoutAfter(VolumeReviewActivity.LIFETIME_MS)
        }
        notifications.notify(NOTICE, notice.build())
    }
}

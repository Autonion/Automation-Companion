package com.autonion.automationcompanion.features.cross_device_automation.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autonion.automationcompanion.MainActivity
import com.autonion.automationcompanion.R

/** Only a pending, user-started mapper session may enter the foreground and start remote audio. */
class HardwareRemoteForegroundService : Service() {
    companion object {
        private const val TAG = "HardwareRemoteService"
        private const val CHANNEL_ID = "hardware_remote_channel"
        private const val NOTIFICATION_ID = 2001
        private const val STOP = "ACTION_STOP"
        private const val SESSION = "session"

        internal fun start(context: Context, id: String) {
            val intent = Intent(context, HardwareRemoteForegroundService::class.java).putExtra(SESSION, id)
            checkNotNull(ContextCompat.startForegroundService(context, intent))
        }

        internal fun stop(context: Context) {
            context.stopService(Intent(context, HardwareRemoteForegroundService::class.java))
        }
    }

    private var activeId: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(SESSION)
        if (id != null && intent.action == STOP && id == activeId) {
            close()
        } else if (id != null && intent.action == null && HardwareButtonMapper.pending(id)) {
            activeId = id
            try {
                createNotificationChannel()
                val notification = buildNotification(id)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                HardwareButtonMapper.ready(id)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Failed to start Hardware Remote", e)
                close("Android couldn’t start Hardware Remote.")
            }
        } else if (activeId == null) {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun close(message: String? = null) {
        activeId?.let { HardwareButtonMapper.serviceStopped(it, message) }
        activeId = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = close()

    override fun onDestroy() {
        activeId?.let { HardwareButtonMapper.serviceStopped(it) }
        activeId = null
        super.onDestroy()
    }

    private fun buildNotification(id: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, HardwareRemoteForegroundService::class.java).apply {
            action = STOP
            putExtra(SESSION, id)
        }
        val stopPi = PendingIntent.getService(
            this, id.hashCode(), stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Hardware Remote Active")
            .setContentText(if (HardwareButtonMapper.usesAudio(id)) {
                "Screen-off controls use silent audio. Stop to end the session."
            } else "Volume keys are controlling your desktop")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_close, "Stop", stopPi)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Hardware Remote",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when volume keys control a desktop and lets you stop the remote."
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

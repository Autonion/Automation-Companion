package com.autonion.automationcompanion.features.system_context_automation.location.helpers

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.system_context_automation.location.engine.location_receiver.StopTrackingReceiver

/** Status only. Play services delivers transitions independently of notification access. */
internal object LocationMonitoringNotice {
    // Keep existing channel preferences and replace any previous monitoring notice.
    private const val CHANNEL = "automationcompanion_tracking"
    private const val ID = 1

    fun cancel(context: Context) = update(context, 0)

    fun update(context: Context, registered: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            if (registered == 0 || !manager.areNotificationsEnabled() ||
                (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED)
            ) {
                manager.cancel(ID)
                return
            }
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Location automations", NotificationManager.IMPORTANCE_LOW)
                )
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val stop = PendingIntent.getBroadcast(context, 0,
                Intent(context, StopTrackingReceiver::class.java).setAction(StopTrackingReceiver.ACTION_STOP_TRACKING),
                flags)
            val open = PendingIntent.getActivity(context, 0, Intent(context, LocationSlotsActivity::class.java), flags)
            val notice = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_location)
                .setContentTitle("Location automations")
                .setContentText(if (registered == 1) "Monitoring 1 area" else "Monitoring $registered areas")
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addAction(R.drawable.ic_stop, "Stop all", stop)
                .build()
            manager.notify(ID, notice)
        } catch (e: RuntimeException) {
            // A notification failure must never roll back or interrupt registration and cleanup.
            Log.w("LocationNotice", "Could not update monitoring status", e)
        }
    }
}

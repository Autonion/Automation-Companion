package com.autonion.automationcompanion.features.flow_automation.recorder

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.flow_automation.engine.ScreenCaptureProvider

/** A grant belongs exclusively to the live overlay that requested it. No start is redelivered. */
class RecorderProjectionService : Service() {
    private var capture: ScreenCaptureProvider? = null
    private var owner: RecorderOverlay? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "assisted_flow_capture"
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Recorder screen sharing", NotificationManager.IMPORTANCE_LOW))
        startForeground(6108, NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_camera)
            .setContentTitle("Flow recorder is sharing the screen").setOngoing(true).build())
        val recorder = RecorderOverlay.forGrant(intent?.getStringExtra("recorder"))
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (recorder == null || data == null || capture != null) {
            stopSelf()
            return START_NOT_STICKY
        }
        owner = recorder
        try {
            capture = ScreenCaptureProvider(this).also { provider ->
                provider.onProjectionLost = { recorder.projectionEnded(); stopSelf() }
                provider.start(Activity.RESULT_OK, data)
            }
            recorder.projectionReady(requireNotNull(capture))
        } catch (_: Exception) {
            recorder.projectionEnded()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capture?.stop()
        owner?.projectionEnded()
        super.onDestroy()
    }
}

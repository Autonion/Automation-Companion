package com.autonion.automationcompanion.features.visual_trigger.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.autonion.automationcompanion.core.ui.OverlayStyles
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlaySession
import com.autonion.automationcompanion.features.visual_trigger.ui.VisionEditorActivity
import java.io.File
import java.io.FileOutputStream
import com.autonion.automationcompanion.features.screen_understanding_ml.core.MediaProjectionCore
import kotlinx.coroutines.*

class CaptureOverlayService : Service() {

    companion object {
        private const val TAG = "CaptureOverlay"
        const val EXTRA_CAPTURE_SESSION_ID = "EXTRA_CAPTURE_SESSION_ID"
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var mediaProjectionManager: MediaProjectionManager? = null
    private var projection: MediaProjectionCore? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var captureJob: Job? = null
    private var session: VisionCaptureSession? = null
    private val flowOverlay = FlowOverlaySession {
        // The region editor already delivered any saved preset to the node.
        session = null
        stopSelf()
        true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        mediaProjectionManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "ACTION_START_OVERLAY" -> {
                val resultCode = intent.getIntExtra("EXTRA_RESULT_CODE", 0)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra("EXTRA_RESULT_DATA", Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra("EXTRA_RESULT_DATA")
                }
                session = VisionCaptureSession(
                    activePresetId = intent.getStringExtra("EXTRA_APPEND_TO_PRESET_ID"),
                    presetName = intent.getStringExtra("EXTRA_PRESET_NAME") ?: "New Automation",
                    isFlowMode = intent.getBooleanExtra(FlowOverlayContract.EXTRA_FLOW_MODE, false),
                    flowNodeId = intent.getStringExtra(FlowOverlayContract.EXTRA_FLOW_NODE_ID),
                    flowVisionJson = intent.getStringExtra("EXTRA_FLOW_VISION_JSON"),
                    clearOnStart = intent.getBooleanExtra("EXTRA_CLEAR_ON_START", false)
                )
                flowOverlay.attach(session?.takeIf { it.isFlowMode }?.flowNodeId)
                refreshControls()
                Log.d(TAG, "New capture session=${session?.id}, name=${session?.presetName}")
                
                startForegroundServiceNotification()
                if (resultData == null || !startProjection(resultCode, resultData)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                showOverlay()
                overlayView?.visibility = View.VISIBLE
            }
            "ACTION_SHOW_OVERLAY" -> {
                val current = session ?: run {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                val resultSessionId = intent.getStringExtra(EXTRA_CAPTURE_SESSION_ID)
                if (resultSessionId != current.id) return START_NOT_STICKY
                session = current.afterEditorResult(resultSessionId, intent.getStringExtra("EXTRA_PRESET_ID"))
                refreshControls()
                overlayView?.visibility = View.VISIBLE
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundServiceNotification() {
        val channelId = "vision_capture_channel"
        val channel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel(
                channelId,
                "Vision Capture",
                NotificationManager.IMPORTANCE_LOW
            )
        } else {
            TODO("VERSION.SDK_INT < O")
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Vision Capture Active")
            .setContentText("Use the overlay to capture a screenshot")
            .setSmallIcon(com.autonion.automationcompanion.R.drawable.ic_notification)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1001, notification)
        }
    }

    private fun startProjection(code: Int, data: Intent): Boolean {
        captureJob?.cancel()
        projection?.stopProjection()
        val core = MediaProjectionCore(this, requireNotNull(mediaProjectionManager)) {
            sharingStopped()
            stopSelf()
        }
        projection = core
        return try {
            core.startProjection(code, data)
            core.pauseFrames()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error starting projection", e)
            DebugLogger.error(applicationContext, LogCategory.VISUAL_TRIGGER, "Projection Error", "Error starting projection: ${e.message}", TAG)
            sharingStopped()
            false
        }
    }

    private fun showOverlay() {
        if (overlayView != null) return

        // Check overlay permission before attempting to add window
        if (!OverlayStyles.canDrawOverlays(this)) {
            Log.e(TAG, "Overlay permission not granted — cannot show capture overlay")
            DebugLogger.error(applicationContext, LogCategory.VISUAL_TRIGGER, "Overlay Permission Denied", "Cannot show capture overlay without permission", TAG)
            try {
                val intent = Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open overlay permission settings", e)
            }
            stopSelf()
            return
        }

        val bar = LiveControls(this, true, { stopSelf() })
        overlayView = bar
        refreshControls()
        try {
            windowManager?.addView(bar, bar.params)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to show capture controls", e)
            overlayView = null
            stopSelf()
        }
    }

    private fun refreshControls() {
        val current = session ?: return
        (overlayView as? LiveControls)?.capture(current.activePresetId != null, current.presetName, ::captureScreen) { stopSelf() }
    }

    private fun sharingStopped() {
        val current = session ?: return
        // Do not cover an editor with an unsaved crop or reopen a closed session.
        if (overlayView?.isShown == true && OverlayStyles.canDrawOverlays(this)) {
            val prompt = Intent(this, FlowMediaProjectionActivity::class.java).apply {
                action = FlowMediaProjectionActivity.ACTION_RESTART_CAPTURE
                putExtra("EXTRA_PRESET_NAME", current.presetName)
                putExtra("EXTRA_APPEND_TO_PRESET_ID", current.activePresetId)
                putExtra(FlowOverlayContract.EXTRA_FLOW_MODE, current.isFlowMode)
                putExtra(FlowMediaProjectionActivity.EXTRA_NODE_ID, current.flowNodeId)
                putExtra("EXTRA_FLOW_VISION_JSON", current.flowVisionJson)
                putExtra("EXTRA_CLEAR_ON_START", current.clearOnStart)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { startActivity(prompt) }.isSuccess) return
        }
        android.widget.Toast.makeText(this, "Sharing stopped. Start capture again to add another image.", android.widget.Toast.LENGTH_LONG).show()
    }

    private fun captureScreen() {
        val captureSession = session ?: return
        val core = projection ?: return
        if (captureJob?.isActive == true) return
        overlayView?.visibility = View.GONE
        captureJob = scope.launch {
            var bitmap: Bitmap? = null
            try {
                // Wait for the window to leave the compositor, then request a new frame
                // at the current display size using the existing consent and virtual display.
                delay(150)
                core.refreshDisplaySize()
                withContext(Dispatchers.Default) { bitmap = core.captureFreshBitmap() }
                val snapshot = checkNotNull(bitmap) { "No new frame available" }
                if (projection === core && session?.id == captureSession.id) {
                    saveAndOpenEditor(snapshot, captureSession)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not capture a fresh frame", e)
                android.widget.Toast.makeText(this@CaptureOverlayService, "No frame captured. Try again.", android.widget.Toast.LENGTH_SHORT).show()
                overlayView?.visibility = View.VISIBLE
            } finally {
                bitmap?.recycle()
                core.pauseFrames()
            }
        }
    }

    private fun saveAndOpenEditor(bitmap: Bitmap, captureSession: VisionCaptureSession) {
        try {
            val file = File(cacheDir, "capture_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not encode capture" }
            }

            val intent = Intent(this, VisionEditorActivity::class.java).apply {
                putExtra("IMAGE_PATH", file.absolutePath)
                putExtra(EXTRA_CAPTURE_SESSION_ID, captureSession.id)
                putExtra("EXTRA_PRESET_NAME", captureSession.presetName)
                if (captureSession.activePresetId != null) {
                    putExtra("EXTRA_APPEND_TO_PRESET_ID", captureSession.activePresetId)
                }
                if (captureSession.isFlowMode) {
                    putExtra(FlowOverlayContract.EXTRA_FLOW_MODE, true)
                    putExtra(FlowOverlayContract.EXTRA_FLOW_NODE_ID, captureSession.flowNodeId)
                    captureSession.flowVisionJson?.let { putExtra("EXTRA_FLOW_VISION_JSON", it) }
                    if (captureSession.clearOnStart) putExtra("EXTRA_CLEAR_ON_START", true)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)

            // Keep capture available after the editor returns until the user finishes the session.
        } catch (e: Exception) {
            Log.e(TAG, "Error saving capture", e)
            DebugLogger.error(applicationContext, LogCategory.VISUAL_TRIGGER, "Save Error", "Error saving capture: ${e.message}", TAG)
            android.widget.Toast.makeText(this, "Capture failed. Please try again.", android.widget.Toast.LENGTH_LONG).show()
            overlayView?.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        flowOverlay.detach()
        super.onDestroy()
        scope.cancel()
        session = null
        if (overlayView != null) {
            try { windowManager?.removeView(overlayView) } catch (_: Exception) {}
            overlayView = null
        }
        projection?.stopProjection()
        projection = null
    }
}

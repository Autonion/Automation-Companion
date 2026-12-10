package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.features.flow_automation.model.isRecordedInteraction
import com.autonion.automationcompanion.features.flow_automation.model.GestureNode
import com.autonion.automationcompanion.features.flow_automation.model.missingTargetCondition
import com.autonion.automationcompanion.features.flow_automation.model.MissingTargetAction
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.needsMediaProjection
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "FlowExecutionService"
private const val CHANNEL_ID = "flow_execution_channel"
private const val NOTIFICATION_ID = 6001
private val DBG_CATEGORY = LogCategory.FLOW_BUILDER

/**
 * Foreground service that hosts the FlowExecutionEngine.
 *
 * Shows a persistent notification with the active node name,
 * and a floating overlay with a panic button to stop execution.
 *
 * Supports MediaProjection for visual trigger and screen ML nodes.
 * Pass EXTRA_RESULT_CODE + EXTRA_RESULT_DATA from a MediaProjection
 * consent intent to enable screen capture.
 */
class FlowExecutionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var executionEngine: FlowExecutionEngine
    private lateinit var repository: FlowRepository
    private var screenCaptureProvider: ScreenCaptureProvider? = null
    private var activeFlowId: String? = null
    private var hasRecordedSteps = false
    private var currentStep = ""
    private var recoveryStarted = false

    // Overlay
    private var windowManager: WindowManager? = null
    private var overlayView: FrameLayout? = null

    companion object {
        private const val EXTRA_FLOW_ID = "extra_flow_id"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val ACTION_STOP = "com.autonion.automationcompanion.flow.STOP"

        fun createIntent(
            context: Context,
            flowId: String,
            resultCode: Int? = null,
            resultData: Intent? = null
        ): Intent {
            return Intent(context, FlowExecutionService::class.java).apply {
                putExtra(EXTRA_FLOW_ID, flowId)
                if (resultCode != null) putExtra(EXTRA_RESULT_CODE, resultCode)
                if (resultData != null) putExtra(EXTRA_RESULT_DATA, resultData)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = FlowRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Log.d(TAG, "Stop action received")
            DebugLogger.info(applicationContext, DBG_CATEGORY, "Stop Requested", "Stop action received via notification", TAG)
            stopExecution()
            return START_NOT_STICKY
        }

        val flowId = intent?.getStringExtra(EXTRA_FLOW_ID)
        if (flowId == null) {
            Log.e(TAG, "No flow ID provided")
            DebugLogger.error(applicationContext, DBG_CATEGORY, "Service Error", "No flow ID provided to service", TAG)
            stopSelf()
            return START_NOT_STICKY
        }
        if (activeFlowId == flowId && hasRecordedSteps && !isStopping) return START_NOT_STICKY
        activeFlowId = flowId
        recoveryStarted = false
        isStopping = false

        // Determine if MediaProjection data is present
        val hasMediaProjection = intent.hasExtra(EXTRA_RESULT_CODE) && intent.hasExtra(EXTRA_RESULT_DATA)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasMediaProjection) {
            startForeground(NOTIFICATION_ID, buildNotification("Loading flow..."), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Explicitly use SPECIAL_USE type when no MediaProjection token is available.
            // On SDK 34+ the system enforces the manifest-declared mediaProjection type
            // even when the flag is omitted, causing a SecurityException.
            startForeground(NOTIFICATION_ID, buildNotification("Loading flow..."), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification("Loading flow..."))
        }

        // Initialize MediaProjection-based screen capture if consent data is present
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)

        if (resultCode == android.app.Activity.RESULT_OK && resultData != null) {
            Log.d(TAG, "MediaProjection consent available — initializing ScreenCaptureProvider")
            DebugLogger.info(applicationContext, DBG_CATEGORY, "MediaProjection Ready", "Screen capture initialized for visual nodes", TAG)
            screenCaptureProvider = ScreenCaptureProvider(this).also {
                it.onProjectionLost = {
                    recoverProjection()
                }
                it.start(resultCode, resultData)
            }
        }

        // Create the engine with the (possibly null) capture provider
        executionEngine = FlowExecutionEngine(applicationContext, screenCaptureProvider)

        startFlowExecution(flowId)

        return START_NOT_STICKY
    }

    private fun startFlowExecution(flowId: String) {
        val graph = repository.load(flowId)
        if (graph == null) {
            Log.e(TAG, "Flow not found: $flowId")
            DebugLogger.error(applicationContext, DBG_CATEGORY, "Flow Not Found", "Could not load flow with ID: $flowId", TAG)
            stopSelf()
            return
        }

        Log.d(TAG, "Starting flow execution: ${graph.name}")
        DebugLogger.info(applicationContext, DBG_CATEGORY, "Service Starting Flow", "Loaded flow '${graph.name}' (${graph.nodes.size} nodes, ${graph.edges.size} edges)", TAG)

        val reachable = graph.reachableNodes()
        if (screenCaptureProvider == null && reachable.any { it is VisualTriggerNode || (it is ScreenMLNode && it.needsMediaProjection()) }) {
            DebugLogger.warning(applicationContext, DBG_CATEGORY, "No MediaProjection", "A reachable step needs screen capture. Run the flow with screen sharing enabled.", TAG)
        }
        hasRecordedSteps = reachable.any { it.isRecordedInteraction() }
        if (reachable.none { (it is VisualTriggerNode && (it.recordedImage != null || it.assistedPackage != null)) ||
            (it is GestureNode && it.recordedSwipe != null) || it.missingTargetCondition?.action == MissingTargetAction.SWIPE_UP }) showOverlay()

        // Observe state changes
        scope.launch {
            executionEngine.state.collect { state ->
                when (state) {
                    is FlowExecutionState.Running -> {
                        currentStep = state.currentNodeLabel
                        updateNotification("Running: ${state.currentNodeLabel}")
                        updateOverlayStatus(state.currentNodeLabel)
                        // Bug #15 fix: Broadcast state to ViewModel
                        broadcastState("com.autonion.automationcompanion.flow.STATE_RUNNING") {
                            putExtra("node_id", state.currentNodeId)
                            putExtra("node_label", state.currentNodeLabel)
                        }
                    }
                    is FlowExecutionState.Completed -> {
                        Log.d(TAG, "Flow completed")
                        DebugLogger.success(applicationContext, DBG_CATEGORY, "Flow Complete", "Flow finished — stopping service", TAG)
                        updateNotification("Flow completed")
                        broadcastState("com.autonion.automationcompanion.flow.STATE_COMPLETED")
                        stopExecution(reportStopped = false)
                    }
                    is FlowExecutionState.Error -> {
                        Log.e(TAG, "Flow error: ${state.message}")
                        DebugLogger.error(applicationContext, DBG_CATEGORY, "Flow Error", "Error: ${state.message}", TAG)
                        if (hasRecordedSteps) android.widget.Toast.makeText(this@FlowExecutionService,
                            state.message, android.widget.Toast.LENGTH_LONG).show()
                        updateNotification("Error: ${state.message}")
                        broadcastState("com.autonion.automationcompanion.flow.STATE_ERROR") {
                            putExtra("message", state.message)
                        }
                        stopExecution(reportStopped = false)
                    }
                    is FlowExecutionState.Stopped -> {
                        stopExecution()
                    }
                    else -> { /* Idle, NodeCompleted — no action needed */ }
                }
            }
        }

        executionEngine.execute(graph, scope)
    }

    // ─── Notification ────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Flow Execution",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows status while a flow is running"
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, FlowExecutionService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Flow Running")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        if (recoveryStarted) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun recoverProjection() {
        if (hasRecordedSteps) {
            val message = "$currentStep: Screen sharing stopped. Review the flow before running it again."
            broadcastState("com.autonion.automationcompanion.flow.STATE_ERROR") { putExtra("message", message) }
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
            stopExecution(reportStopped = false)
            return
        }
        if (recoveryStarted) return
        val flowId = activeFlowId ?: run {
            Log.e(TAG, "MediaProjection lost without an active flow ID")
            stopExecution()
            return
        }

        recoveryStarted = true
        val recoveryIntent = FlowMediaProjectionActivity.flowRecoveryIntent(this, flowId)
        val recoveryPendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            recoveryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen capture stopped")
            .setContentText("Tap to allow capture and restart the flow")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(recoveryPendingIntent)
            .addAction(android.R.drawable.ic_menu_view, "Allow capture", recoveryPendingIntent)
            .setOngoing(false)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)

        Log.w(TAG, "MediaProjection lost; requesting fresh consent for flow $flowId")
        DebugLogger.warning(
            applicationContext,
            DBG_CATEGORY,
            "Screen capture lost",
            "Waiting for a fresh system screen-capture grant; the flow will restart after approval",
            TAG
        )

        if (Settings.canDrawOverlays(this)) {
            runCatching { startActivity(recoveryIntent) }
                .onFailure { Log.w(TAG, "Could not open screen-capture consent automatically", it) }
        }

        stopExecution(detachNotification = true)
    }

    // ─── Floating Overlay (Panic Button + Status) ────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        // Guard: overlay permission required
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission not granted — skipping floating overlay")
            return
        }
        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

            val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 16
                y = 200
            }

            overlayView = FrameLayout(this).apply {
                // Simple overlay: status text + stop button
                val statusText = TextView(this@FlowExecutionService).apply {
                    id = android.R.id.text1
                    text = "Flow Running"
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 12f
                    setPadding(16, 8, 16, 8)
                }

                val stopButton = ImageButton(this@FlowExecutionService).apply {
                    setImageResource(android.R.drawable.ic_delete)
                    setBackgroundColor(0xFFFF1744.toInt())
                    setPadding(24, 24, 24, 24)
                    setOnClickListener {
                        executionEngine.stop()
                    }
                }

                setBackgroundColor(0xCC1A1C1E.toInt())
                setPadding(16, 8, 16, 8)
                addView(statusText)
                addView(stopButton)
            }

            windowManager?.addView(overlayView, params)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show overlay: ${e.message}")
        }
    }

    private fun updateOverlayStatus(nodeLabel: String) {
        overlayView?.findViewById<TextView>(android.R.id.text1)
            ?.let { it.text = "▶ $nodeLabel" }
    }

    private fun removeOverlay() {
        try {
            overlayView?.let { windowManager?.removeView(it) }
            overlayView = null
        } catch (e: Exception) {
            Log.e(TAG, "Error removing overlay: ${e.message}")
        }
    }

    // ─── State Broadcasting ──────────────────────────────────────────────

    /**
     * Bug #15 fix: Broadcast execution state to the ViewModel via LocalBroadcastManager.
     */
    private fun broadcastState(action: String, extras: (android.content.Intent.() -> Unit)? = null) {
        val intent = android.content.Intent(action)
        extras?.invoke(intent)
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(applicationContext)
            .sendBroadcast(intent)
    }

    // ─── Lifecycle ───────────────────────────────────────────────────────

    private var isStopping = false

    private fun stopExecution(detachNotification: Boolean = false, reportStopped: Boolean = true) {
        if (isStopping) return  // Prevent re-entrant calls
        isStopping = true
        // Cleanup also puts the engine in Stopped. Preserve the result already shown in the editor.
        if (reportStopped) broadcastState("com.autonion.automationcompanion.flow.STATE_STOPPED")
        if (::executionEngine.isInitialized) executionEngine.stop()
        screenCaptureProvider?.stop()
        screenCaptureProvider = null
        removeOverlay()
        stopForeground(if (detachNotification) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isStopping && ::executionEngine.isInitialized) executionEngine.stop()
        screenCaptureProvider?.stop()
        screenCaptureProvider = null
        removeOverlay()
        scope.cancel()
    }
}

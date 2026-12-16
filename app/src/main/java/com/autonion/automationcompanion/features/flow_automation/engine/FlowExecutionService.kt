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
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.Job

private const val TAG = "FlowExecutionService"
private const val CHANNEL_ID = "flow_execution_channel"
private const val NOTIFICATION_ID = 6001
private val DBG_CATEGORY = LogCategory.FLOW_BUILDER

/**
 * Foreground service that hosts the FlowExecutionEngine.
 *
 * Shows a persistent notification with the active node type,
 * and a floating overlay with a panic button to stop execution.
 *
 * Supports MediaProjection for visual trigger and screen ML nodes.
 * Pass the activity result from the MediaProjection consent dialog to [start].
 */
class FlowExecutionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var executionEngine: FlowExecutionEngine
    private lateinit var repository: FlowRepository
    private var screenCaptureProvider: ScreenCaptureProvider? = null
    private var run: FlowRun? = null
    private var hasRecordedSteps = false
    private var currentNodeId: String? = null
    private var isStopping = false
    private var observer: Job? = null
    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null

    companion object {
        private const val EXTRA_FLOW_ID = "extra_flow_id"
        private const val EXTRA_RUN_ID = "extra_run_id"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val ACTION_STOP = "com.autonion.automationcompanion.flow.STOP"
        private const val STATE_PREFIX = "com.autonion.automationcompanion.flow.STATE_"
        private val registry = FlowRunRegistry()
        val activeRun = registry.activeRun

        /** Called on the main thread from the editor, flow list or consent activity. */
        fun start(
            context: Context,
            flowId: String,
            resultCode: Int? = null,
            resultData: Intent? = null,
            recoverRunId: String? = null
        ): Boolean {
            val run = registry.reserve(flowId, recoverRunId)
            if (run == null) {
                val reason = if (activeRun.value != null) "Stop the running flow before starting another."
                    else "This run has expired. Start the flow again."
                Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                return false
            }
            val intent = Intent(context, FlowExecutionService::class.java).apply {
                putExtra(EXTRA_FLOW_ID, run.flowId)
                putExtra(EXTRA_RUN_ID, run.runId)
                if (resultCode != null && resultData != null) {
                    putExtra(EXTRA_RESULT_CODE, resultCode)
                    putExtra(EXTRA_RESULT_DATA, resultData)
                }
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: RuntimeException) {
                registry.release(run)
                Toast.makeText(context, "Could not start the flow. Open the app and try again.", Toast.LENGTH_LONG).show()
                false
            }
        }

        fun matches(event: Intent, flowId: String): Boolean =
            event.getStringExtra(EXTRA_FLOW_ID) == flowId && registry.matches(flowId, event.getStringExtra(EXTRA_RUN_ID))

        private fun stopIntent(context: Context, run: FlowRun) = Intent(context, FlowExecutionService::class.java).apply {
            action = ACTION_STOP
            // PendingIntent equality ignores extras. Keep old notifications bound to their run.
            data = android.net.Uri.fromParts("flow-stop", run.runId, null)
            putExtra(EXTRA_FLOW_ID, run.flowId)
            putExtra(EXTRA_RUN_ID, run.runId)
        }

        fun stop(context: Context, flowId: String) {
            val run = activeRun.value?.takeIf { it.flowId == flowId } ?: return
            context.startService(stopIntent(context, run))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repository = FlowRepository(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = activeRun.value
        if (intent == null || active == null || !matches(intent, active.flowId)) {
            if (active == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_STOP) {
            if (run == active) finishRun(FlowExecutionState.Stopped)
            return START_NOT_STICKY
        }
        if (run != null) return START_NOT_STICKY
        run = active
        isStopping = false
        currentNodeId = null
        try {
            startForegroundRun(intent, active.flowId)
        } catch (e: Exception) {
            Log.e(TAG, "Flow startup failed: ${e.javaClass.simpleName}")
            finishRun(FlowExecutionState.Error(null, "Could not start the flow. Check permissions and try again."))
        }
        return START_NOT_STICKY
    }

    private fun startForegroundRun(intent: Intent, flowId: String) {
        val hasMediaProjection = intent.hasExtra(EXTRA_RESULT_CODE) && intent.hasExtra(EXTRA_RESULT_DATA)
        val notification = buildNotification("Loading flow…")
        if (Build.VERSION.SDK_INT >= 34 || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasMediaProjection)) {
            val type = if (hasMediaProjection) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            startForeground(NOTIFICATION_ID, notification, type)
        } else startForeground(NOTIFICATION_ID, notification)

        val graph = repository.load(flowId)
        if (graph == null) {
            finishRun(FlowExecutionState.Error(null, "Could not load this flow."))
            return
        }
        val reachable = graph.reachableNodes()
        hasRecordedSteps = reachable.any { it.isRecordedInteraction() }
        if (Build.VERSION.SDK_INT < 34 && hasRecordedSteps) {
            val step = reachable.first { it.isRecordedInteraction() }
            finishRun(FlowExecutionState.Error(step.id, "Assisted steps require Android 14 or later."))
            return
        }
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == android.app.Activity.RESULT_OK && resultData != null) {
            val provider = ScreenCaptureProvider(this)
            screenCaptureProvider = provider
            provider.onProjectionLost = {
                scope.launch {
                    if (screenCaptureProvider === provider && !isStopping) {
                        if (hasRecordedSteps) finishRun(FlowExecutionState.Error(currentNodeId,
                            "Screen sharing stopped. Review the flow before running it again."))
                        else finishRun(FlowExecutionState.Stopped, recover = true)
                    }
                }
            }
            provider.start(resultCode, resultData)
        }
        if (isStopping) return
        if (screenCaptureProvider == null && reachable.any { it is VisualTriggerNode || (it is ScreenMLNode && it.needsMediaProjection()) }) {
            finishRun(FlowExecutionState.Error(null, "Run this flow with screen sharing enabled."))
            return
        }

        // Overlays can cover assisted image and swipe targets. The notification and
        // in-app Stop controls remain bound to this run even when the orb is hidden.
        if (reachable.none { (it is VisualTriggerNode && (it.recordedImage != null || it.assistedPackage != null)) ||
            (it is GestureNode && it.recordedSwipe != null) || it.missingTargetCondition?.action == MissingTargetAction.SWIPE_UP }) showOverlay()

        executionEngine = FlowExecutionEngine(applicationContext, screenCaptureProvider)
        observer = scope.launch {
            executionEngine.state.collect { state ->
                when (state) {
                    is FlowExecutionState.Running -> {
                        currentNodeId = state.currentNodeId
                        updateNotification("Running: ${state.currentNodeLabel}")
                        updateOverlayStatus(state.currentNodeLabel)
                        broadcastState("RUNNING") {
                            putExtra("node_id", state.currentNodeId)
                            putExtra("node_label", state.currentNodeLabel)
                        }
                    }
                    FlowExecutionState.Completed, FlowExecutionState.Stopped, is FlowExecutionState.Error -> finishRun(state)
                    else -> Unit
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
        val stopIntent = stopIntent(this, requireNotNull(run))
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
        if (isStopping) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun requestFreshConsent(owner: FlowRun) {
        val recoveryIntent = FlowMediaProjectionActivity.flowRecoveryIntent(this, owner.flowId, owner.runId)
        val recoveryPendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            recoveryIntent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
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

        Log.w(TAG, "MediaProjection lost; requesting fresh consent for flow ${owner.flowId}")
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

            overlayView = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                // Simple overlay: status text + stop button
                val statusText = TextView(this@FlowExecutionService).apply {
                    id = android.R.id.text1
                    text = "Flow Running"
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 12f
                    setPadding(16, 8, 16, 8)
                }

                val stopButton = ImageButton(this@FlowExecutionService).apply {
                    setImageResource(android.R.drawable.ic_media_pause)
                    contentDescription = "Stop flow"
                    minimumHeight = (48 * resources.displayMetrics.density).toInt()
                    minimumWidth = minimumHeight
                    setBackgroundColor(0xFFFF1744.toInt())
                    setPadding(24, 24, 24, 24)
                    setOnClickListener {
                        finishRun(FlowExecutionState.Stopped)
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

    /** Deliver synchronously on main while the lease is still valid, including terminal events. */
    private fun broadcastState(status: String, extras: Intent.() -> Unit = {}) {
        val owner = run ?: return
        val intent = Intent(STATE_PREFIX + status).apply {
            putExtra(EXTRA_FLOW_ID, owner.flowId)
            putExtra(EXTRA_RUN_ID, owner.runId)
            extras()
        }
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(applicationContext)
            .sendBroadcastSync(intent)
    }

    private fun finishRun(state: FlowExecutionState, recover: Boolean = false) {
        val owner = run ?: return
        if (isStopping) return
        isStopping = true
        observer?.cancel()
        screenCaptureProvider?.onProjectionLost = null
        scope.launch {
            // Do not admit another start while a cancelled executor still owns a
            // gesture, a frame or the shared native matcher.
            if (::executionEngine.isInitialized) executionEngine.cancelAndJoin()
            releaseResources()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            try {
                when (state) {
                    FlowExecutionState.Completed -> broadcastState("COMPLETED")
                    is FlowExecutionState.Error -> {
                        if (hasRecordedSteps) Toast.makeText(this@FlowExecutionService,
                            state.message, Toast.LENGTH_LONG).show()
                        broadcastState("ERROR") {
                            putExtra("message", state.message)
                            putExtra("node_id", state.nodeId)
                        }
                    }
                    else -> broadcastState("STOPPED")
                }
            } finally {
                run = null
                registry.release(owner, allowRecovery = recover)
            }
            if (recover) requestFreshConsent(owner)
        }
    }

    private fun releaseResources() {
        screenCaptureProvider?.let { provider ->
            provider.onProjectionLost = null
            runCatching { provider.stop() }.onFailure { Log.w(TAG, "Could not release capture", it) }
        }
        screenCaptureProvider = null
        removeOverlay()
    }

    override fun onDestroy() {
        val owner = run
        scope.cancel()
        releaseResources()
        if (owner != null) {
            // External service teardown can pre-empt finishRun. Hold the reservation
            // until all children of the service scope have actually terminated.
            broadcastState("STOPPED")
            scope.coroutineContext[Job]?.invokeOnCompletion { registry.release(owner) }
        }
        super.onDestroy()
    }
}

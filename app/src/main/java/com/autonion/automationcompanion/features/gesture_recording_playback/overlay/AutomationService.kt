package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import kotlinx.coroutines.Job
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.PointF
import android.os.Build
import android.util.Log
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import android.view.accessibility.AccessibilityEvent
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.system_context_automation.app_specific.engine.AppSpecificAutomationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import com.autonion.automationcompanion.core.settings.ExclusionManager

class AutomationService : AccessibilityService() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var playbackJob: Job? = null
    private val isPlaying get() = playbackJob != null
    private var loopCount = 1
    private var currentLoop = 0
    private var infiniteLoop = false

    private val playbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                OverlayService.ACTION_PLAY -> startPlayback()
                OverlayService.ACTION_STOP -> stopPlayback()
                OverlayService.ACTION_LOOP_COUNT_CHANGED -> {
                    val count = intent.getIntExtra(OverlayService.EXTRA_LOOP_COUNT, 1)
                    setLoopCount(count)
                }
            }
        }
    }

    private var appSpecificEngine: AppSpecificAutomationEngine? = null

    private var defaultFlags: Int = 0
    private var remoteKeys: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d("AutomationService", "Service connected")
        
        // Initialize ExclusionManager
        com.autonion.automationcompanion.core.settings.ExclusionManager.initialize(this)
        
        // Store default flags
        serviceInfo?.let {
            defaultFlags = it.flags
            Log.d("AutomationService", "Default flags stored: $defaultFlags")
        }
        
        if (appSpecificEngine == null) {
            appSpecificEngine = AppSpecificAutomationEngine(this)
            AccessibilityRouter.register(appSpecificEngine!!)
        }
        
        AccessibilityRouter.onServiceConnected(this)
        remoteKeys?.cancel()
        remoteKeys = scope.launch {
            HardwareButtonMapper.isActive.collect { active ->
                try {
                    val info = checkNotNull(serviceInfo)
                    val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
                    val flags = if (active) info.flags or flag else info.flags and flag.inv()
                    if (flags != info.flags) {
                        info.flags = flags
                        serviceInfo = info
                    }
                } catch (error: RuntimeException) {
                    Log.w("AutomationService", "Couldn’t update remote key filtering", error)
                    if (active) HardwareButtonMapper.deactivate()
                }
            }
        }
        setupBroadcastReceiver()

        // Start Cross-Device Automation Manager (Background Persistence)
        com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager.getInstance(this).start()

        // Start ExtensionBridgeServer (Semantic Automation) in the background so the browser extension can instantly connect anytime
        com.autonion.automationcompanion.features.semantic_automation.core.ExtensionBridgeServer.getInstance(this)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        // Only intercept if we actually handle it to preserve normal volume behavior when inactive
        if (HardwareButtonMapper.onKeyEvent(event)) {
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Intercept Window State Changed to check for excluded apps
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { packageName ->
                checkExclusion(packageName)
            }
        }
        AccessibilityRouter.onEvent(this, event)
    }

    private fun checkExclusion(packageName: String) {
        val isExcluded = com.autonion.automationcompanion.core.settings.ExclusionManager.isExcluded(packageName)
        val isStrictMode = com.autonion.automationcompanion.core.settings.ExclusionManager.isStrictMode.value
        val info = serviceInfo ?: return
        val restrictedFlags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        
        if (isExcluded) {
            stopPlayback(reason = "This app is excluded from automation.")
            if (isStrictMode) {
                Log.w("AutomationService", "Strict Mode: Disabling service due to excluded app $packageName")
                // Notify user
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    showDisabledNotification(packageName)
                }
                // Disable service
                disableSelf()
                return
            }

            // Remove flags that might trigger detection
            val newFlags = info.flags and (restrictedFlags or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR).inv()
            
            if (info.flags != newFlags) {
                Log.i("AutomationService", "Entering restricted mode for excluded app: $packageName")
                info.flags = newFlags
                serviceInfo = info
            }
        } else {
            // Restore the flags changed for exclusions, preserving a recorder's scoped editor session.
            val restored = (info.flags and restrictedFlags.inv()) or (defaultFlags and restrictedFlags)
            if (info.flags != restored) {
                Log.i("AutomationService", "Restoring full access from $packageName")
                info.flags = restored
                serviceInfo = info
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun showDisabledNotification(triggerPackage: String) {
        // We warn the user that the service killed itself
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val channelId = "automation_status_channel"
        
        // Ensure channel exists (re-using checking code usually in App)
        val channel = android.app.NotificationChannel(
            channelId,
            "Automation Status",
            android.app.NotificationManager.IMPORTANCE_HIGH
        )
        notificationManager.createNotificationChannel(channel)

        val intent = Intent(this, com.autonion.automationcompanion.ui.components.AccessibilityDisclosureActivity::class.java)
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent, android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val notification = android.app.Notification.Builder(this, channelId)
            .setContentTitle("Automation Service Disabled")
            .setContentText("Disabled for security ($triggerPackage). Tap to review Accessibility access.")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(999, notification)
    }

    private fun setupBroadcastReceiver() {
        val intentFilter = IntentFilter().apply {
            addAction(OverlayService.ACTION_PLAY)
            addAction(OverlayService.ACTION_STOP)
            addAction(OverlayService.ACTION_LOOP_COUNT_CHANGED)
        }

        LocalBroadcastManager.getInstance(this).unregisterReceiver(playbackReceiver)
        LocalBroadcastManager.getInstance(this).registerReceiver(
            playbackReceiver,
            intentFilter
        )
    }

    private fun startPlayback() {
        if (isPlaying) return
        Log.d("AutomationService", "Starting playback")
        DebugLogger.info(
            this, LogCategory.GESTURE_RECORDING,
            "Playback started",
            "Starting gesture playback (loops=${if (infiniteLoop) "∞" else loopCount.toString()})",
            "AutomationService"
        )

        currentLoop = 0
        playbackJob = scope.launch {
            // Add initial delay to allow overlay window to settle after mode switch
            delay(500)

            while (isPlaying && (infiniteLoop || currentLoop < loopCount)) {
                Log.d("AutomationService", "Loop $currentLoop started")
                executeActions()
                ensureActive()
                currentLoop++
                if (!infiniteLoop && currentLoop >= loopCount) {
                    stopPlayback(completed = true)
                    break
                }
                delay(100) // Small delay between loops
            }
        }
        broadcastPlaybackState(true)
    }

    private fun stopPlayback(completed: Boolean = false, reason: String? = null) {
        // Service interrupts, teardown and the overlay's echoed Stop can all arrive while idle.
        val job = playbackJob ?: return
        playbackJob = null
        job.cancel()
        Log.d("AutomationService", "Playback stopped")
        DebugLogger.info(
            this, LogCategory.GESTURE_RECORDING,
            "Playback stopped",
            "Completed $currentLoop loop(s)",
            "AutomationService"
        )
        if (reason != null) DebugLogger.warning(this, LogCategory.GESTURE_RECORDING,
            "Playback stopped", reason, "AutomationService")
        broadcastPlaybackState(false, completed, reason)
    }

    private suspend fun executeActions() {
        // Ensure we are getting a list of actions
        val actions = ActionManager.getActions()
        Log.d("AutomationService", "Executing ${actions.size} actions")
        DebugLogger.info(
            this@AutomationService, LogCategory.GESTURE_RECORDING,
            "Executing ${actions.size} actions",
            "Loop ${currentLoop + 1}: running ${actions.count { it.isEnabled }} enabled actions",
            "AutomationService"
        )

        var step = 0
        for (i in actions.indices) {
            val action = actions[i]
            currentCoroutineContext().ensureActive()
            if (!action.isEnabled) continue

            LocalBroadcastManager.getInstance(this).sendBroadcast(Intent(OverlayService.ACTION_PROGRESS)
                .putExtra(OverlayService.EXTRA_CURRENT_LOOP, currentLoop + 1)
                .putExtra(OverlayService.EXTRA_CURRENT_STEP, ++step))
            if (action.delayBefore > 0) delay(action.delayBefore)
            // A fold can happen during the delay, before the overlay has received its new layout.
            if (action.screen != null && action.screen != GestureScreen.current(this)) {
                stopPlayback(reason = "Review the markers after the screen size changed.")
                return
            }
            Log.d("AutomationService", "Executing action: ${action.type}")
            if (action.type != ActionType.WAIT && !canPlayHere()) {
                stopPlayback(reason = "Open an unlocked app outside Settings and permission screens.")
                return
            }
            val completed = try {
                executeAction(action)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: RuntimeException) {
                false
            }
            if (!completed) {
                stopPlayback(reason = "Android blocked or interrupted the gesture. Check the screen before retrying.")
                return
            }

            // Respect user-configured delay; only add a minimal settling time if
            // the user explicitly set 0ms to allow near-simultaneous dispatch.
            if (action.delayAfter > 0) delay(action.delayAfter)
        }
    }

    // Check again after every requested delay. A permission dialog or lock screen can
    // appear after Play and must never receive the next point in a repeating preset.
    private fun canPlayHere(): Boolean = runCatching {
        if (getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(android.os.PowerManager::class.java).isInteractive) return false
        val focused = windows.firstOrNull { it.isFocused } ?: return false
        if (focused.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) return false
        val root = focused.root ?: return false
        val pkg = try { root.packageName?.toString() } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }
        pkg != null && pkg.isNotBlank() && !ExclusionManager.isExcluded(pkg) &&
            pkg !in setOf("android", "com.android.systemui", "com.android.settings",
                "com.android.permissioncontroller", "com.google.android.permissioncontroller",
                "com.android.packageinstaller", "com.google.android.packageinstaller",
                "com.coloros.safecenter", "com.oplus.safecenter", "com.oplus.securitypermission")
    }.getOrDefault(false)

    private suspend fun executeAction(action: Action): Boolean = when (action.type) {
        ActionType.CLICK -> action.points.isNotEmpty() && performClick(action.points[0], action.duration)
        ActionType.SWIPE -> action.points.size >= 2 && performSwipe(action.points[0], action.points[1], action.duration)
        ActionType.LONG_CLICK -> action.points.isNotEmpty() && performLongClick(action.points[0], action.duration)
        ActionType.WAIT -> {
            delay(action.duration)
            true
        }
    }

    private suspend fun performClick(point: PointF, duration: Long): Boolean {
        Log.d("AutomationService", "Performing Click at ${point.x}, ${point.y} with duration $duration")
        val clickPath = Path().apply {
            moveTo(point.x, point.y)
            lineTo(point.x, point.y) // Zero-length = stationary tap, no drift
        }

        // Use at least 50ms or the action duration if larger
        val strokeDuration = if (duration < 50) 50 else duration

        val gestureBuilder = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(clickPath, 0, strokeDuration))

        return withTimeoutOrNull(strokeDuration + 3000L) { dispatchGestureSuspending(gestureBuilder.build()) } == true
    }

    private suspend fun performSwipe(start: PointF, end: PointF, duration: Long): Boolean {
        Log.d("AutomationService", "Performing Swipe from ${start.x},${start.y} to ${end.x},${end.y} with duration $duration")

        // Straight line from start to end — exactly follows the user's set path
        val swipePath = Path().apply {
            moveTo(start.x, start.y)
            lineTo(end.x, end.y)
        }

        // Enforce a minimum swipe duration for smooth rendering
        val strokeDuration = if (duration < 300) 300 else duration

        val gestureBuilder = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(swipePath, 0, strokeDuration))

        return withTimeoutOrNull(strokeDuration + 3000L) { dispatchGestureSuspending(gestureBuilder.build()) } == true
    }

    private suspend fun performLongClick(point: PointF, duration: Long): Boolean {
        Log.d("AutomationService", "Performing Long Click at ${point.x}, ${point.y} with duration $duration")
        val clickPath = Path().apply {
            moveTo(point.x, point.y)
            lineTo(point.x, point.y) // Zero-length = stationary hold, no drift
        }

        // Use the action duration for long click (minimum 100ms)
        val strokeDuration = (if (duration < 100) 500 else duration).coerceAtMost(GestureDescription.getMaxGestureDuration())

        val gestureBuilder = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(clickPath, 0, strokeDuration))

        return withTimeoutOrNull(strokeDuration + 3000L) { dispatchGestureSuspending(gestureBuilder.build()) } == true
    }

    private suspend fun dispatchGestureSuspending(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { continuation ->
            try {
                val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d("AutomationService", "Gesture completed")
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.d("AutomationService", "Gesture cancelled")
                        if (continuation.isActive) continuation.resume(false)
                    }
                }, null)

                if (!dispatched) {
                    Log.e("AutomationService", "Gesture dispatch failed immediately")
                    DebugLogger.error(
                        this@AutomationService, LogCategory.GESTURE_RECORDING,
                        "Gesture dispatch failed",
                        "Gesture could not be dispatched to accessibility service",
                        "AutomationService"
                    )
                    if (continuation.isActive) continuation.resume(false)
                }
            } catch (e: Exception) {
                Log.e("AutomationService", "Error dispatching gesture", e)
                DebugLogger.error(
                    this@AutomationService, LogCategory.GESTURE_RECORDING,
                    "Gesture error",
                    "Exception: ${e.message}",
                    "AutomationService"
                )
                if (continuation.isActive) continuation.resume(false)
            }
        }
    }

    private fun broadcastPlaybackState(isPlaying: Boolean, completed: Boolean = false, reason: String? = null) {
        val intent = Intent(
            if (isPlaying) "PLAYBACK_STARTED" else "PLAYBACK_STOPPED"
        )
        intent.putExtra(OverlayService.EXTRA_FINISHED, completed)
        if (reason != null) intent.putExtra(OverlayService.EXTRA_STOP_REASON, reason)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    override fun onInterrupt() {
        stopPlayback()
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(playbackReceiver)
        super.onDestroy()
        stopPlayback()
        scope.cancel()
        AccessibilityRouter.onServiceDestroyed()
        
        // The Agent connection belongs to the user's Cross-Device toggle.
        com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
            .getInstance(this).onAccessibilityDisconnected()
    }

    fun setLoopCount(count: Int) {
        loopCount = count
        infiniteLoop = count <= 0
    }
}

package com.autonion.automationcompanion.features.visual_trigger.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.util.Log
import com.autonion.automationcompanion.AccessibilityFeature
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.visual_trigger.models.VisionAction
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex

/** Flow playback owns its slot until Android finishes an already dispatched gesture.
 * Other vision clients retain their normal cancellable waits. */
internal object AwaitGestureCompletion : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<AwaitGestureCompletion>
}

internal suspend fun awaitGestureResult(result: Deferred<Boolean>, timeoutMs: Long): Boolean {
    suspend fun waitForCallback() = withTimeoutOrNull(timeoutMs) { result.await() } ?: false
    if (currentCoroutineContext()[AwaitGestureCompletion.Key] == null) return waitForCallback()
    val completed = withContext(NonCancellable) { waitForCallback() }
    currentCoroutineContext().ensureActive()
    return completed
}

object VisionActionExecutor : AccessibilityFeature {
    private val gestureMutex = Mutex()

    private var serviceRef: java.lang.ref.WeakReference<AccessibilityService>? = null

    init {
        AccessibilityRouter.register(this)
    }

    override fun onServiceConnected(service: AccessibilityService) {
        serviceRef = java.lang.ref.WeakReference(service)
        Log.d("VisionActionExecutor", "Connected to AccessibilityService")
    }

    override fun onServiceDisconnected() {
        serviceRef = null
        Log.d("VisionActionExecutor", "Disconnected from AccessibilityService")
    }
    
    fun isConnected(): Boolean = serviceRef?.get() != null

    fun maxConcurrentTapCount(): Int = GestureDescription.getMaxStrokeCount()

    suspend fun execute(action: VisionAction, point: PointF, bounds: android.graphics.Rect? = null): Boolean {
        val service = serviceRef?.get() ?: return false
        
        return when (action) {
            is VisionAction.Click -> dispatchClick(service, point)
            is VisionAction.LongClick -> dispatchLongClick(service, point)
            is VisionAction.Scroll -> dispatchScroll(service, point, action.direction, bounds)
        }
    }

    suspend fun executeMultiTap(points: List<PointF>, durationMs: Long = 50): Boolean {
        val service = serviceRef?.get() ?: run {
            Log.w("VisionActionExecutor", "Tap rejected: accessibility service disconnected")
            return false
        }
        if (points.isEmpty()) return false

        val maxStrokeCount = maxConcurrentTapCount()
        if (points.size > maxStrokeCount) {
            Log.w("VisionActionExecutor", "Too many concurrent taps: ${points.size} > $maxStrokeCount")
            return false
        }

        val builder = GestureDescription.Builder()
        points.forEach { point ->
            val path = Path().apply {
                moveTo(point.x, point.y)
                lineTo(point.x, point.y)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(1, 1000)))
        }

        return dispatchGesture(service, builder.build())
    }

    suspend fun dispatchPath(path: Path, duration: Long): Boolean {
        val service = serviceRef?.get() ?: return false
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(service, gesture)
    }

    private suspend fun dispatchClick(service: AccessibilityService, point: PointF): Boolean {
        val path = Path().apply {
            moveTo(point.x, point.y)
            lineTo(point.x, point.y) 
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        
        return dispatchGesture(service, gesture)
    }
    
    private suspend fun dispatchLongClick(service: AccessibilityService, point: PointF): Boolean {
        val path = Path().apply {
            moveTo(point.x, point.y)
            lineTo(point.x, point.y)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 1000)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        
        return dispatchGesture(service, gesture)
    }
    
    private suspend fun dispatchScroll(service: AccessibilityService, point: PointF, direction: com.autonion.automationcompanion.features.visual_trigger.models.ScrollDirection, bounds: android.graphics.Rect?): Boolean {
        val path = Path()
        val startX = point.x
        val startY = point.y
        val displayHeight = service.resources.displayMetrics.heightPixels.toFloat()
        val distance = if (bounds == null) displayHeight * 0.5f else minOf(displayHeight * 0.5f,
            2f * minOf(startY - bounds.top, bounds.bottom - 1 - startY))
        if (distance <= 0) return false

        // "Scroll Down" means reveal bottom -> Swipe UP
        // "Scroll Up" means reveal top -> Swipe DOWN
        
        when (direction) {
            com.autonion.automationcompanion.features.visual_trigger.models.ScrollDirection.UP -> {
                 // Scroll Up -> Content moves down -> Swipe Down
                 val sy = startY - distance / 2
                 val ey = startY + distance / 2
                 path.moveTo(startX, sy)
                 path.cubicTo(startX, sy + (ey - sy) * 0.33f, startX, sy + (ey - sy) * 0.66f, startX, ey)
            }
            com.autonion.automationcompanion.features.visual_trigger.models.ScrollDirection.DOWN -> {
                 // Scroll Down -> Content moves up -> Swipe Up
                 val sy = startY + distance / 2
                 val ey = startY - distance / 2
                 path.moveTo(startX, sy)
                 path.cubicTo(startX, sy + (ey - sy) * 0.33f, startX, sy + (ey - sy) * 0.66f, startX, ey)
            }
            // Left/Right omitted for brevity but similar logic
            else -> return false
        }

        val stroke = GestureDescription.StrokeDescription(path, 0, 500)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        
        return dispatchGesture(service, gesture)
    }

    private suspend fun dispatchGesture(service: AccessibilityService, gesture: GestureDescription): Boolean {
        if (!gestureMutex.tryLock()) {
            Log.w("VisionActionExecutor", "Gesture rejected: another gesture is in flight")
            return false
        }
        return try {
            val duration = (0 until gesture.strokeCount).maxOf { gesture.getStroke(it).startTime + gesture.getStroke(it).duration }
            val result = CompletableDeferred<Boolean>()
            currentCoroutineContext().ensureActive()
            val accepted = service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    result.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    result.complete(false)
                }
            }, null)
            accepted && awaitGestureResult(result, duration + 1000L)
        } finally {
            gestureMutex.unlock()
        }
    }
}

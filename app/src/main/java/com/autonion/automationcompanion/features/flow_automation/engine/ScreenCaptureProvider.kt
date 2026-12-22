package com.autonion.automationcompanion.features.flow_automation.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.util.Log
import android.view.WindowManager
import com.autonion.automationcompanion.features.visual_trigger.core.VisionMediaProjection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.autonion.automationcompanion.features.visual_trigger.core.VisionFrame
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "ScreenCaptureProvider"

interface FlowCaptureFrames {
    fun isActive(): Boolean = true
    /** Request a new capture of a static display before a one-shot image check. */
    fun requestFreshFrame() {}
    suspend fun captureFrame(timeoutMs: Long = 3000L): Bitmap?
    suspend fun <T> withLatestFrame(timeoutMs: Long = 3000L, block: (VisionFrame) -> T): T?
}

/**
 * Shared screen capture provider that wraps [VisionMediaProjection].
 *
 * Used by VisualTriggerNodeExecutor and ScreenMLNodeExecutor to get
 * live screen frames without each executor managing its own MediaProjection.
 */
class ScreenCaptureProvider(private val context: Context) : FlowCaptureFrames {

    private var projection: VisionMediaProjection? = null
    @Volatile private var isStarted = false

    /** Optional callback invoked when the OS revokes the MediaProjection externally. */
    var onProjectionLost: (() -> Unit)? = null

    /**
     * Initialize and start the MediaProjection screen capture.
     * Must be called from a foreground service context.
     */
    fun start(resultCode: Int, resultData: Intent) {
        if (isStarted) {
            Log.d(TAG, "Already started, skipping")
            return
        }

        val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE)
            as MediaProjectionManager
        val metrics = getRealDisplayMetrics()

        projection = VisionMediaProjection(context, mpManager) {
            // Projection revoked by the OS — mark as stopped and notify consumer
            Log.w(TAG, "MediaProjection lost externally")
            isStarted = false
            projection = null
            onProjectionLost?.invoke()
        }.also { vmp ->
            vmp.startProjection(
                resultCode, resultData,
                metrics.width, metrics.height, metrics.densityDpi
            )
        }
        isStarted = true
        Log.d(TAG, "Screen capture started: ${metrics.width}x${metrics.height}")
    }

    /**
     * Capture the latest screen frame. Waits up to [timeoutMs] for a frame.
     * Returns null if no frame arrives in time.
     */
    override suspend fun captureFrame(timeoutMs: Long): Bitmap? {
        val vmp = projection ?: run {
            Log.e(TAG, "captureFrame called but projection is not started")
            return null
        }
        return try {
            withTimeoutOrNull(timeoutMs) {
                vmp.screenCaptureFlow.first()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error capturing frame", e)
            null
        }
    }

    /**
     * Stop the screen capture and release resources.
     */
    fun stop() {
        projection?.stopProjection()
        projection = null
        isStarted = false
        Log.d(TAG, "Screen capture stopped")
    }

    override fun isActive(): Boolean = isStarted

    internal fun suspendFrames() { projection?.detachReader() }

    override fun requestFreshFrame() {
        val session = checkNotNull(projection) { "Screen sharing stopped." }
        val metrics = getRealDisplayMetrics()
        // Reattaching a fresh surface to the granted virtual display also drops queued
        // frames from the previous screen. A static screen may never enqueue another on its own.
        session.resizeCapture(metrics.width, metrics.height, metrics.densityDpi)
    }

    private data class CaptureDisplayMetrics(
        val width: Int,
        val height: Int,
        val densityDpi: Int
    )

    private fun getRealDisplayMetrics(): CaptureDisplayMetrics {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            CaptureDisplayMetrics(bounds.width(), bounds.height(), context.resources.configuration.densityDpi)
        } else {
            val displayMetrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(displayMetrics)
            CaptureDisplayMetrics(displayMetrics.widthPixels, displayMetrics.heightPixels, displayMetrics.densityDpi)
        }
    }

    override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? {
        val vmp = projection ?: return null
        return withTimeoutOrNull(timeoutMs) { vmp.frames.map(block).first() }
    }
}

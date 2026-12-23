package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.graphics.Region
import android.graphics.RegionIterator
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** API 30–33 has no per-window screenshot or explicit secure-window result. Android
 * redacts protected layers in the display capture. Do not count other layers as
 * evidence that the selected app is visible, or retain any of their pixels. */
internal object DisplayFrameGuard {
    private val captureLock = Mutex()
    private var nextCaptureAt = 0L

    // Android 11 throttles at one second. The newer display API allows shorter intervals.
    // Wait before obtaining the foreground stamp and never reuse a previous frame.
    suspend fun <T> capture(block: suspend () -> T): T = captureLock.withLock {
        delay((nextCaptureAt - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        nextCaptureAt = SystemClock.uptimeMillis() + if (Build.VERSION.SDK_INT == 30) 1010L else 350L
        block()
    }

    fun visibleArea(service: AccessibilityService, stamp: WindowStamp): Region {
        val windows = service.windows.filter { it.displayId == Display.DEFAULT_DISPLAY }
        val target = windows.singleOrNull { it.id == stamp.id && it.isFocused &&
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: throw RecorderWindowChanged()
        val visible = Region().also(target::getRegionInScreen)
        visible.op(stamp.bounds, Region.Op.INTERSECT)
        // Non-interactive system bars are not always listed in Accessibility windows.
        val bars = service.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        visible.op(Rect(bars.left, bars.top, stamp.width - bars.right, stamp.height - bars.bottom), Region.Op.INTERSECT)
        for (other in windows) {
            if (other.layer <= target.layer) continue
            val bounds = Rect().also(other::getBoundsInScreen)
            if (visible.quickReject(bounds)) continue
            if (other.type == AccessibilityWindowInfo.TYPE_APPLICATION || other.isInPictureInPictureMode)
                throw RecorderWindowChanged("Close the other window and try again.")
            visible.op(bounds, Region.Op.DIFFERENCE)
        }
        // WindowManager can still report the dismissed point picker for one frame.
        if (visible.isEmpty) throw RecorderWindowChanged("Uncover the app before checking this screen.")
        return visible
    }

    /** A uniform or fully redacted frame cannot establish absence. Fail closed even for a
     * genuinely empty screen. Sample only inside visible rectangles, away from shadows. */
    fun checkReadable(bitmap: Bitmap, visible: Region) {
        val rect = Rect()
        val pieces = RegionIterator(visible)
        val step = (minOf(bitmap.width, bitmap.height) / 160).coerceAtLeast(2)
        val margin = step * 3
        // Stop or the keyboard may split two different solid parts of the same app.
        var first = 0
        var count = 0
        var lit = 0
        var varied = false
        while (pieces.next(rect)) {
            rect.inset(margin, margin)
            if (rect.isEmpty) continue
            for (y in rect.top until rect.bottom step step) {
                for (x in rect.left until rect.right step step) {
                    val pixel = bitmap.getPixel(x, y)
                    if (pixel ushr 24 < 240) continue
                    if (count++ == 0) first = pixel
                    if (pixel and 0x00f0f0f0 != 0) lit++
                    if (!varied) varied = differs(first, pixel)
                }
            }
        }
        if (!varied || lit < 16 || lit * 100 < count) throw Unreadable()
    }

    class Unreadable : IllegalStateException("The selected screen is blank or protected. Recording and replay stop here.")

    // Equal average brightness can still represent distinct controls.
    private fun differs(a: Int, b: Int): Boolean =
        kotlin.math.abs((a shr 16 and 255) - (b shr 16 and 255)) >= 16 ||
        kotlin.math.abs((a shr 8 and 255) - (b shr 8 and 255)) >= 16 ||
        kotlin.math.abs((a and 255) - (b and 255)) >= 16

    fun maskedCopy(bitmap: Bitmap, visible: Region): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = Rect()
        val pieces = RegionIterator(visible)
        while (pieces.next(rect)) canvas.drawBitmap(bitmap, rect, rect, null)
        return out
    }
}

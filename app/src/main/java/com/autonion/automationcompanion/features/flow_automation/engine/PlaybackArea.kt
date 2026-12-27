package com.autonion.automationcompanion.features.flow_automation.engine

import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityWindowInfo
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs

/** The actual Stop view belongs to one run. Never identify it by package, title or size. */
internal class PlaybackArea(val controls: () -> LiveControls?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PlaybackArea>
}

internal class PlaybackBar(private val owner: PlaybackArea, private val view: LiveControls, val id: Int) {
    var bounds = screenBounds()
        private set

    private fun screenBounds(): Rect {
        val xy = IntArray(2)
        view.getLocationOnScreen(xy)
        return Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
    }

    /** Display scaling can round each window edge by one pixel. Only use that as
     * a reason to check the exact Stop root, never to relax the actual tap bounds.
     * Android 11–12L can also report the entire previous window after docking. */
    fun matches(window: AccessibilityWindowInfo, rect: Rect = bounds): Boolean {
        if (id < 0 || window.id != id || rect.isEmpty) return false
        val reported = Rect().also(window::getBoundsInScreen)
        if (reported == rect) return true
        if (Build.VERSION.SDK_INT !in 30..32 && !reported.isRoundingOf(rect)) return false
        val root = window.root ?: return false
        return root.refresh() && root.windowId == id && Rect().also(root::getBoundsInScreen) == rect
    }

    private fun Rect.isRoundingOf(rect: Rect) = !isEmpty &&
        abs(left - rect.left) <= 1 && abs(top - rect.top) <= 1 &&
        abs(right - rect.right) <= 1 && abs(bottom - rect.bottom) <= 1

    /** On initial placement and after a layout change, Accessibility may still have
     * the previous frame's bounds. Do not treat that as a different window or hide Stop. */
    suspend fun awaitPlacement() {
        val service = AccessibilityRouter.getService() ?: return
        repeat(12) {
            if (owner.controls() !== view || !view.isShown) return
            bounds = screenBounds()
            val window = service.windows.firstOrNull { it.id == id } ?: return
            if (matches(window)) return
            delay(32)
            RecorderWindow.refreshWindows(service)
        }
        // imageBounds will still reject any mismatch, including movement during a scan.
    }

    private var targets: List<PointF> = emptyList()

    /** Only move for an actual collision. Keep the same touchable window throughout. */

    suspend fun avoid(points: List<PointF>) {
        targets = points
        moveAway(points)
    }

    /** Display captures include Stop. Expose the old strip without covering a confirmed tap. */
    suspend fun expose(rect: Rect) {
        val strip = listOf(rect.left.toFloat(), rect.exactCenterX(), rect.right - 1f).flatMap { x ->
            listOf(PointF(x, rect.top.toFloat()), PointF(x, rect.exactCenterY()), PointF(x, rect.bottom - 1f))
        }
        moveAway(targets + strip)
    }

    private suspend fun moveAway(points: List<PointF>) {
        fun overlaps(rect: Rect) = points.any { rect.contains(it.x.toInt(), it.y.toInt()) }
        withContext(Dispatchers.Main.immediate) {
            check(owner.controls() === view && view.isShown) { "Playback controls changed." }
            bounds = screenBounds()
            if (!overlaps(bounds)) return@withContext
            view.dockAwayFrom(points)
            val moved = withTimeoutOrNull(1_000L) {
                while (true) {
                    delay(32)
                    val rect = screenBounds()
                    if (overlaps(rect)) continue
                    val service = AccessibilityRouter.getService() ?: break
                    RecorderWindow.refreshWindows(service)
                    if (service.windows.any { matches(it, rect) }) {
                        bounds = rect
                        return@withTimeoutOrNull true
                    }
                }
                false
            }
            check(moved == true) { "Move Stop away from the target and try again." }
        }
    }
}

internal suspend fun playbackBar(): PlaybackBar? {
    val owner = currentCoroutineContext()[PlaybackArea] ?: return null
    return withContext(Dispatchers.Main.immediate) {
        val view = owner.controls()?.takeIf { it.isShown } ?: return@withContext null
        val node = view.createAccessibilityNodeInfo()
        @Suppress("DEPRECATION")
        val id = try { node.windowId } finally { node.recycle() }
        PlaybackBar(owner, view, id).also { it.awaitPlacement() }
    }
}

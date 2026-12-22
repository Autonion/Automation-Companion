package com.autonion.automationcompanion.features.flow_automation.engine

import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.core.ui.LiveControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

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

    /** On initial placement and after a layout change, Accessibility may still have
     * the previous frame's bounds. Do not treat that as a different window or hide Stop. */
    suspend fun awaitPlacement() {
        val service = AccessibilityRouter.getService() ?: return
        repeat(12) {
            if (owner.controls() !== view || !view.isShown) return
            bounds = screenBounds()
            val window = service.windows.firstOrNull { it.id == id } ?: return
            if (!bounds.isEmpty && bounds == Rect().also(window::getBoundsInScreen)) return
            delay(32)
            if (Build.VERSION.SDK_INT >= 33) service.clearCache()
        }
        // imageBounds will still reject any mismatch, including movement during a scan.
    }

    /** Only move for an actual collision. Keep the same touchable window throughout. */
    suspend fun avoid(points: List<PointF>) {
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
                    if (Build.VERSION.SDK_INT >= 33) service.clearCache()
                    if (service.windows.any { it.id == id && Rect().also(it::getBoundsInScreen) == rect }) {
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

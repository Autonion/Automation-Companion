package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.autonion.automationcompanion.AccessibilityRouter
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal data class WindowStamp(val id: Int, val generation: Long, val bounds: Rect, val width: Int, val height: Int)
internal class RecorderWindowChanged : IllegalStateException("The screen changed. Find the control again.")
internal data class RecorderControl(val selector: RecordedSelector, val bounds: Rect, val node: AccessibilityNodeInfo,
                                    val rowName: String? = null) {
    val isTextField get() = node.isEditable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    val draft get() = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
    fun isSearchControl() = listOfNotNull(selector.description, selector.text, selector.resourceId?.substringAfterLast('/'))
        .any { Regex("(?i)(?:^|[^a-z])search(?:[^a-z]|$)").containsMatchIn(it) }
    fun isSearchBox() = isTextField && isSearchControl()
    fun rowSelector(): RecordedSelector? = rowName?.let { selector.copy(text = null, description = null, chatRowName = it) }
    fun matches(target: RecordedSelector) = if (target.chatRowName == null) selector == target else rowSelector() == target
}
internal data class RecorderSnapshot(val stamp: WindowStamp, val controls: List<RecorderControl>,
                                    val fields: List<RecorderControl>, val titles: List<RecordedChatTitle>,
                                    val headers: List<RecordedChatTitle>) {
    fun field(target: RecordedSelector) = fields.singleOrNull {
        // Some editors remove their hint when populated. Keep the structural ID and require a unique field.
        if (!target.resourceId.isNullOrBlank()) it.selector.copy(text = target.text, description = target.description) == target
        else it.selector == target
    }
    fun messageField(message: RecordedMessage): RecorderControl {
        check(titles.count { it == message.title } == 1) { "The recorded chat title is missing or ambiguous." }
        return checkNotNull(field(message.field)) { "The recorded message field is missing or ambiguous." }
    }

    fun openChat(query: String): RecordedChatTitle? {
        if (fields.none { field ->
                val labels = listOfNotNull(field.selector.resourceId, field.selector.text, field.selector.description)
                labels.none { it.contains("search", true) || it.contains("filter", true) }
            }) return null
        return headers.singleOrNull { query.isBlank() || RecorderHints.nameMatches(query, it.label) }
    }
}

/** All entry points are explicit scan, add, test or run requests. No event handler reads a tree. */
internal object RecorderWindow {
    private fun service() = checkNotNull(AccessibilityRouter.getService()) { "Enable Accessibility and try again." }

    fun stamp(pkg: String): WindowStamp {
        val service = service()
        check(Build.VERSION.SDK_INT >= 34) { "Protected-window checks require Android 14 or later." }
        check(pkg.isNotBlank() && pkg !in setOf(service.packageName, "android", "com.android.systemui",
            "com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            service.packageManager.resolveActivity(android.content.Intent("android.content.pm.action.REQUEST_PERMISSIONS"), 0)?.activityInfo?.packageName,
            "com.android.packageinstaller", "com.google.android.packageinstaller")) { "Choose an application screen." }
        check(!com.autonion.automationcompanion.core.settings.ExclusionManager.isExcluded(pkg)) {
            "This app is excluded from automation."
        }
        val windows = service.windows
        val window = windows.singleOrNull { it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        check(window != null && window.displayId == android.view.Display.DEFAULT_DISPLAY &&
            window.root?.packageName?.toString() == pkg) { "Open the selected app and find the control again." }
        check(windows.none { it.isActive && it.id != window.id && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }) {
            "Dismiss the other active window and try again."
        }
        val wm = service.getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val bounds = Rect().also(window::getBoundsInScreen)
        check(bounds.intersect(0, 0, metrics.widthPixels, metrics.heightPixels)) { "The app window is hidden." }
        return WindowStamp(window.id, AccessibilityRouter.windowGeneration, bounds, metrics.widthPixels, metrics.heightPixels)
    }

    fun verify(pkg: String, expected: WindowStamp) {
        if (stamp(pkg) != expected) throw RecorderWindowChanged()
    }

    /** The platform rejects FLAG_SECURE here. Close the hardware buffer without mapping or retaining pixels. */
    private suspend fun checkShareable(id: Int): Int {
        check(Build.VERSION.SDK_INT >= 34)
        val service = service()
        return suspendCancellableCoroutine { continuation ->
            service.takeScreenshotOfWindow(id, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    result.hardwareBuffer.close()
                    continuation.resume(0)
                }
                override fun onFailure(errorCode: Int) { continuation.resume(errorCode) }
            })
        }
    }

    private suspend fun verifiedWindow(pkg: String, expected: WindowStamp?): WindowStamp {
        repeat(3) { attempt ->
            if (Build.VERSION.SDK_INT >= 33) service().clearCache()
            val current = stamp(pkg)
            if (expected != null && current != expected) throw RecorderWindowChanged()
            val result = checkShareable(current.id)
            if (result == 0) {
                if (stamp(pkg) == current) return current
                if (expected != null || attempt == 2) throw RecorderWindowChanged()
            } else {
                android.util.Log.d("RecorderGuide", "Window check returned Android code $result (attempt ${attempt + 1})")
                when (result) {
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                        error("Android marked this window as protected. Recording and replay stop here.")
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS ->
                        error("Android denied Accessibility access. Check that the service is enabled.")
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT,
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW,
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> if (attempt == 2)
                        error("Android could not verify the current window (code $result). Wait for the chat or app screen to settle and retry.")
                    else -> error("Android could not verify this display or window (code $result).")
                }
            }
            // Retry only the read-only check. Each attempt reacquires the foreground app window.
            delay(550)
        }
        error("The window check did not complete.")
    }

    suspend fun scan(pkg: String, expected: WindowStamp? = null, chatTitle: String? = null,
                     discoverChat: Boolean = false): RecorderSnapshot {
        val current = verifiedWindow(pkg, expected)
        val root = service().windows.singleOrNull { it.id == current.id }?.root
        check(root != null && root.packageName == pkg) { "The app window is unavailable." }
        val controls = mutableListOf<RecorderControl>()
        val fields = mutableListOf<RecorderControl>()
        val titles = mutableListOf<RecordedChatTitle>()
        val headers = mutableListOf<RecordedChatTitle>()
        var count = 0
        data class RowName(var label: String? = null, var score: Int = 0) {
            fun offer(value: String?, rank: Int) {
                if (rank <= score) return
                label = value?.lineSequence()?.map(String::trim)?.firstOrNull(String::isNotEmpty) ?: return
                score = rank
            }
        }
        // Return a descendant label for clickable containers whose label belongs to a child.
        fun visit(node: AccessibilityNodeInfo, parentId: String?, parentRole: String?, depth: Int,
                  enclosingRow: RowName?, inHeader: Boolean): String? {
            check(++count <= 10000 && depth < 120) { "This window is too complex to verify." }
            if (!node.isVisibleToUser) return null
            check(!node.isPassword && !(Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)) {
                "This screen contains protected fields."
            }
            check(node.packageName?.toString() == pkg) { "The screen contains another app's controls." }
            val role = node.className?.toString().orEmpty()
            val id = node.viewIdResourceName
            val text = node.text?.toString()?.takeIf { it.isNotBlank() }
            val desc = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            val canSetText = node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
            val editor = node.isEditable || canSetText
            val clickable = node.isEnabled && node.isClickable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            val row = if (clickable) RowName() else enclosingRow
            val viewName = id.orEmpty().substringAfterLast('/').lowercase()
            val named = viewName.endsWith("name") || viewName.endsWith("title") || viewName.endsWith("subject")
            val header = inHeader || viewName.contains("toolbar") || viewName.contains("actionbar") || viewName.contains("action_bar")
            if (!editor) {
                row?.offer(text, if (named) 4 else 2)
                row?.offer(desc, if (named) 3 else 1)
                if (discoverChat && (text != null || desc != null) && (node.isHeading || named || (header && text != null && !clickable))) {
                    val b = Rect().also(node::getBoundsInScreen)
                    if (b.centerY() in current.bounds.top..(current.bounds.top + current.bounds.height() / 4))
                        headers.add(RecordedChatTitle(text ?: requireNotNull(desc), role, id))
                }
            }
            if (chatTitle != null && !editor && (chatTitle.equals(text, true) || chatTitle.equals(desc, true))) {
                titles.add(RecordedChatTitle(chatTitle, role, id))
            }
            var childLabel: String? = null
            for (i in 0 until node.childCount) {
                val child = checkNotNull(node.getChild(i)) { "Screen changed during capture. Try again." }
                val childText = visit(child, id ?: parentId, role, depth + 1, row, header)
                if (childLabel == null) childLabel = childText
            }
            if (node.isEnabled && canSetText) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.intersect(current.bounds)) {
                    val selector = RecordedSelector(pkg, role, id, node.hintText?.toString(),
                        desc?.takeIf { it != text }, parentId, parentRole)
                    fields.add(RecorderControl(selector, bounds, node))
                }
            }
            if (clickable) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.intersect(current.bounds)) {
                    val selector = RecordedSelector(pkg, role, id, text ?: childLabel, desc, parentId, parentRole)
                    controls.add(RecorderControl(selector, bounds, node, row?.label))
                }
                return null
            }
            // A surrounding button may inherit a child label. Keep typed values out of its model description.
            return if (editor) null else desc ?: text ?: childLabel
        }
        visit(root, null, null, 0, null, false)
        verify(pkg, current)
        return RecorderSnapshot(current, controls, fields, titles, headers)
    }

    /** Restrict image authoring and dispatch to the unobscured application content. */
    fun imageBounds(pkg: String, stamp: WindowStamp): Rect {
        verify(pkg, stamp)
        val windows = service().windows
        val target = windows.single { it.id == stamp.id }
        val area = Rect(stamp.bounds)
        for (other in windows.filter { it.layer > target.layer }) {
            val cover = Rect().also(other::getBoundsInScreen)
            if (!Rect.intersects(area, cover)) continue
            // System status and navigation bars may cover full-width edges of an edge-to-edge app.
            if (other.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                if (cover.top <= area.top) { area.top = maxOf(area.top, cover.bottom); continue }
                if (cover.bottom >= area.bottom) { area.bottom = minOf(area.bottom, cover.top); continue }
            }
            error("Close the window covering the target app and try again (window type ${other.type}).")
        }
        check(!area.isEmpty) { "The app window is covered." }
        return area
    }
}

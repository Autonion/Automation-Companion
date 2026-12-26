package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.engine.PlaybackBar

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.autonion.automationcompanion.AccessibilityRouter
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal data class WindowStamp(val id: Int, val generation: Long, val bounds: Rect, val width: Int, val height: Int)
internal open class RecorderWindowChanged(message: String = "The screen changed. Find the control again.") : IllegalStateException(message)
internal class StopPlacementChanged : RecorderWindowChanged("Finish moving Stop and try again.")
internal data class RecorderControl(val selector: RecordedSelector, val bounds: Rect, val node: AccessibilityNodeInfo,
                                    val rowName: String? = null, val fieldPath: List<Int>? = null) {
    val isTextField get() = node.isEditable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    val draft get() = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
    fun isSearchControl() = listOfNotNull(selector.description, selector.text, selector.resourceId?.substringAfterLast('/'))
        .any { Regex("(?i)(?:^|[^a-z])search(?:[^a-z]|$)").containsMatchIn(it) }
    fun isSearchBox() = isTextField && isSearchControl()
    fun rowSelector(): RecordedSelector? = rowName?.let { selector.copy(text = null, description = null, chatRowName = it) }
    fun selectorFor(target: RecordedSelector) = if (target.chatRowName == null) selector else rowSelector()
}
internal data class VisibleText(val source: RecordedTextSource, val text: String, val bounds: Rect)

internal data class RecorderSnapshot(val stamp: WindowStamp, val controls: List<RecorderControl>,
                                    val fields: List<RecorderControl>, val titles: List<RecordedChatTitle>,
                                    val headers: List<RecordedChatTitle>, val texts: List<VisibleText> = emptyList(),
                                    val selectedItems: List<RecordedSelector> = emptyList(),
                                    val scrollAreas: List<AccessibilityNodeInfo> = emptyList()) {
    fun matchingTexts(source: RecordedTextSource): List<VisibleText> {
        if (source.path != null) return texts.filter { it.source == source }
        val matches = texts.filter { it.source.copy(parentId = source.parentId, path = null) == source }
        return matches.filter { it.source.parentId == source.parentId }.ifEmpty { matches }
    }
    fun textAt(source: RecordedTextSource) = matchingTexts(source).singleOrNull()
    fun sourceFor(text: VisibleText): RecordedTextSource {
        val byId = text.source.copy(path = null)
        return if (byId.resourceId != null && textAt(byId) != null) byId else text.source
    }
    fun matchingControls(target: RecordedSelector) = target.resolve(controls) { it.selectorFor(target) }
    fun matchingFields(target: RecordedSelector): List<RecorderControl> {
        if (!target.requiresFocus) return target.resolve(fields, field = true) { it.selector }
        val candidates = fields.filter { target.matchesFocusedField(it.selector, it.fieldPath, fields.size) }
        // Focus must agree with the saved identity. Focus alone must not choose
        // between two otherwise identical candidates on a changed screen.
        if (candidates.size > 1) return candidates
        return candidates.filter { it.node.isFocused }.map { it.copy(selector = target) }
    }

    /** A search hint can change after launch or after typing. An unchanged ID and editable role still identify the field. */
    fun searchFields(target: RecordedSelector): List<RecorderControl> = matchingFields(target).ifEmpty {
        if (target.requiresFocus || target.resourceId.isNullOrBlank()) emptyList() else fields.filter {
            it.selector.packageName == target.packageName && it.selector.resourceId == target.resourceId && it.selector.role == target.role
        }
    }

    fun fieldAfterImageTap(): RecorderControl? = fields.singleOrNull { it.node.isFocused }?.let { field ->
        // Keep focus as a requirement even for a currently unique selector. If the
        // approved field has no unique identity, bind it to its tree position too.
        field.copy(selector = field.selector.copy(requiresFocus = true,
            focusPath = if (this.field(field.selector) == null) field.fieldPath else null))
    }
    fun field(target: RecordedSelector) = matchingFields(target).singleOrNull()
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

    suspend fun awaitForeground(pkg: String, forImage: Boolean = false) {
        requireEligible(pkg)
        var obstruction: String? = null
        val ready = withTimeoutOrNull(8_000L) {
            var previous: WindowStamp? = null
            var since = SystemClock.uptimeMillis()
            while (true) {
                val current = runCatching { stamp(pkg) }.getOrNull()?.takeIf { stamp ->
                    if (!forImage) true else try {
                        imageBounds(pkg, stamp)
                        obstruction = null
                        true
                    } catch (change: RecorderWindowChanged) {
                        obstruction = change.message
                        false
                    }
                }
                val now = SystemClock.uptimeMillis()
                if (current != previous) since = now
                if (current != null && now - since >= 650L) break
                previous = current
                delay(100)
            }
            true
        }
        check(ready == true) {
            obstruction ?: "The selected app did not reach the foreground. Open it and check this screen again."
        }
    }

    fun requireEligible(pkg: String, service: android.content.Context = service()) {
        check(AssistedRecording.supported) { "Assisted steps require Android 11 or later." }
        check(pkg.isNotBlank() && pkg !in setOf(service.packageName, "android", "com.android.systemui",
            "com.android.settings", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            service.packageManager.resolveActivity(android.content.Intent("android.content.pm.action.REQUEST_PERMISSIONS"), 0)?.activityInfo?.packageName,
            "com.android.packageinstaller", "com.google.android.packageinstaller")) { "Choose an application screen." }
        check(!com.autonion.automationcompanion.core.settings.ExclusionManager.isExcluded(pkg)) {
            "This app is excluded from automation."
        }
    }

    /** Wait only for focus to return from the recorder IME. Stop at the first app,
     * including a protected one, then apply the same foreground checks as usual. */
    suspend fun awaitAppFocus() {
        val service = service()
        val deadline = SystemClock.uptimeMillis() + 1_200L
        while (SystemClock.uptimeMillis() < deadline && service.windows.none {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused &&
                it.displayId == android.view.Display.DEFAULT_DISPLAY
        }) delay(50)
    }

    /** A display handoff can briefly leave no focused app. Never follow a different app or a lock. */
    suspend fun awaitResize(pkg: String, previous: WindowStamp): Boolean {
        val service = service()
        val keyguard = service.getSystemService(android.app.KeyguardManager::class.java)
        val deadline = SystemClock.uptimeMillis() + 2500L
        var candidate: WindowStamp? = null
        var since = 0L
        while (SystemClock.uptimeMillis() < deadline) {
            if (keyguard.isKeyguardLocked || AccessibilityRouter.getService() !== service) return false
            val focused = service.windows.firstOrNull { it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            val owner = focused?.root?.packageName?.toString()
            if (owner != null && owner != pkg) return false
            val current = if (owner == null) null else try { stamp(pkg) } catch (_: IllegalStateException) { null }
            if (current != candidate) {
                candidate = current
                since = SystemClock.uptimeMillis()
            }
            if (current != null && SystemClock.uptimeMillis() - since >= 350L) {
                return previous.width != current.width || previous.height != current.height
            }
            delay(100)
        }
        return false
    }

    /** Discover an app only after the user asks to inspect the screen. */
    fun foregroundPackage(): String {
        val service = service()
        val window = service.windows.singleOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused &&
                it.displayId == android.view.Display.DEFAULT_DISPLAY
        }
        val pkg = checkNotNull(window?.root?.packageName?.toString()) { "Open one app in full screen, then try again." }
        requireEligible(pkg, service)
        val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        check(service.packageManager.queryIntentActivities(home, 0).none { it.activityInfo.packageName == pkg } &&
            service.packageManager.getLaunchIntentForPackage(pkg) != null &&
            !service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
            "Open the app you want to automate first."
        }
        stamp(pkg)
        return pkg
    }

    fun stamp(pkg: String): WindowStamp {
        requireEligible(pkg)
        val service = service()
        check(!service.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) {
            "Unlock the device before recording or running assisted steps."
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

    /** Capture only the approved app window for the on-device element editor. */
    suspend fun editorBitmap(pkg: String, stamp: WindowStamp): android.graphics.Bitmap {
        if (Build.VERSION.SDK_INT >= 34) delay(550) // Window screenshots are rate limited.
        return windowBitmap(pkg, stamp)
    }

    /** A protected or inaccessible window must fail the run, never count as a missing image. */
    private class ScreenshotThrottled : IllegalStateException("Wait for the app window to settle and retry.")

    suspend fun windowBitmap(pkg: String, stamp: WindowStamp): android.graphics.Bitmap {
        repeat(3) {
            try { return captureWindow(pkg, stamp) }
            catch (_: ScreenshotThrottled) { delay(175) }
        }
        return captureWindow(pkg, stamp)
    }

    private suspend fun captureWindow(pkg: String, stamp: WindowStamp, inspectOnly: Boolean = false): android.graphics.Bitmap {
        if (Build.VERSION.SDK_INT >= 34) return captureBitmap(pkg, stamp, inspectOnly)
        check(AssistedRecording.supported)
        return DisplayFrameGuard.capture { captureBitmap(pkg, stamp, inspectOnly) }
    }

    private suspend fun captureBitmap(pkg: String, stamp: WindowStamp, inspectOnly: Boolean): android.graphics.Bitmap {
        verify(pkg, stamp)
        val service = service()
        val display = Build.VERSION.SDK_INT < 34
        val visible = if (display) DisplayFrameGuard.visibleArea(service, stamp) else null
        val bitmap = suspendCancellableCoroutine<android.graphics.Bitmap> { continuation ->
            val callback = object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    result.hardwareBuffer.use { buffer ->
                        val hardware = android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                        val copy = hardware?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        hardware?.recycle()
                        if (copy == null) continuation.resumeWith(Result.failure(IllegalStateException("Could not read the app window.")))
                        else continuation.resume(copy) { _, value, _ -> value.recycle() }
                    }
                }
                override fun onFailure(errorCode: Int) {
                    val error = when (errorCode) {
                        AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> ScreenshotThrottled()
                        AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> RecorderWindowChanged()
                        AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                            IllegalStateException("Android marked this window as protected. Recording and replay stop here.")
                        else -> IllegalStateException("Could not capture the selected window ($errorCode).")
                    }
                    continuation.resumeWith(Result.failure(error))
                }
            }
            if (Build.VERSION.SDK_INT >= 34) {
                service.takeScreenshotOfWindow(stamp.id, service.mainExecutor, callback)
            } else {
                service.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, service.mainExecutor, callback)
            }
        }
        try {
            verify(pkg, stamp)
            if (visible != null) {
                val after = DisplayFrameGuard.visibleArea(service, stamp)
                if (visible != after || bitmap.width != stamp.width || bitmap.height != stamp.height)
                    throw RecorderWindowChanged()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { DisplayFrameGuard.checkReadable(bitmap, visible) }
                if (inspectOnly) return bitmap
                return DisplayFrameGuard.maskedCopy(bitmap, visible).also { bitmap.recycle() }
            }
            if (bitmap.width == stamp.width && bitmap.height == stamp.height) return bitmap
            check(bitmap.width == stamp.bounds.width() && bitmap.height == stamp.bounds.height()) { "Window size changed. Open the editor again." }
            return android.graphics.Bitmap.createBitmap(stamp.width, stamp.height, android.graphics.Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).drawBitmap(bitmap, stamp.bounds.left.toFloat(), stamp.bounds.top.toFloat(), null)
                bitmap.recycle()
            }
        } catch (e: Exception) { bitmap.recycle(); throw e }
    }

    // Android 11/12 cache the bounds and visibility of windows even after our
    // overlays move. Reapply the unchanged service info to invalidate that cache
    // on versions without clearCache(). Keep all flags and subscriptions intact.
    internal fun refreshWindows(service: AccessibilityService) {
        if (Build.VERSION.SDK_INT >= 33) service.clearCache()
        else service.serviceInfo?.let { service.serviceInfo = it }
    }

    private suspend fun verifiedWindow(pkg: String, expected: WindowStamp?): WindowStamp {
        repeat(3) { attempt ->
            refreshWindows(service())
            val current = stamp(pkg)
            if (expected != null && current != expected) throw RecorderWindowChanged()
            // Older Android exposes only the composited display. Check it before reading any
            // labels. Never infer an absent target from denied or blank capture.
            val result = if (Build.VERSION.SDK_INT >= 34) checkShareable(current.id) else {
                try {
                    captureWindow(pkg, current, inspectOnly = true).recycle()
                    0
                } catch (_: ScreenshotThrottled) {
                    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                }
            }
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

    /** Typing into our overlay can change the keyboard generation. Only rebind
     * on the same app window, then require the caller to match the chosen control again. */
    suspend fun reviewedScan(pkg: String, previous: WindowStamp, chatTitle: String? = null,
                             discoverChat: Boolean = false, readText: Boolean = false): RecorderSnapshot {
        val current = scan(pkg, chatTitle = chatTitle, discoverChat = discoverChat, readText = readText)
        if (current.stamp.copy(generation = previous.generation) != previous) throw RecorderWindowChanged()
        return current
    }

    suspend fun scan(pkg: String, expected: WindowStamp? = null, chatTitle: String? = null,
                     discoverChat: Boolean = false, readText: Boolean = false): RecorderSnapshot {
        repeat(3) { attempt ->
            try {
                return scanOnce(pkg, expected, chatTitle, discoverChat, readText)
            } catch (changed: RecorderWindowChanged) {
                if (expected != null || attempt == 2) throw changed
                delay(180)
            }
        }
        error("The app screen did not settle.")
    }

    private suspend fun scanOnce(pkg: String, expected: WindowStamp?, chatTitle: String?,
                                 discoverChat: Boolean, readText: Boolean): RecorderSnapshot {
        val current = verifiedWindow(pkg, expected)
        val root = service().windows.singleOrNull { it.id == current.id }?.root
        check(root != null && root.packageName == pkg) { "The app window is unavailable." }
        val controls = mutableListOf<RecorderControl>()
        val fields = mutableListOf<RecorderControl>()
        val titles = mutableListOf<RecordedChatTitle>()
        val headers = mutableListOf<RecordedChatTitle>()
        val texts = mutableListOf<VisibleText>()
        val selectedItems = mutableListOf<RecordedSelector>()
        val scrollAreas = mutableListOf<AccessibilityNodeInfo>()
        val path = mutableListOf<Int>()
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
            if (node.isEnabled && node.isScrollable) scrollAreas.add(node)
            if (readText && editor && !node.isShowingHintText && !text.isNullOrBlank()) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.intersect(current.bounds)) texts.add(VisibleText(
                    RecordedTextSource(pkg, role, id, parentId, path.toList()), text, bounds))
            }
            val clickable = node.isEnabled && node.isClickable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            val row = if (clickable) RowName() else enclosingRow
            val viewName = id.orEmpty().substringAfterLast('/').lowercase()
            val named = viewName.endsWith("name") || viewName.endsWith("title") || viewName.endsWith("subject")
            val header = inHeader || viewName.contains("toolbar") || viewName.contains("actionbar") || viewName.contains("action_bar")
            if (!editor) {
                if (readText && (text != null || desc != null)) {
                    val bounds = Rect().also(node::getBoundsInScreen)
                    if (bounds.intersect(current.bounds)) texts.add(VisibleText(
                        RecordedTextSource(pkg, role, id, parentId, path.toList(), text == null),
                        text ?: requireNotNull(desc), bounds))
                }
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
                val child = node.getChild(i) ?: throw RecorderWindowChanged()
                path.add(i)
                val childText = visit(child, id ?: parentId, role, depth + 1, row, header)
                path.removeAt(path.lastIndex)
                if (childLabel == null) childLabel = childText
            }
            if (node.isEnabled && canSetText) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.intersect(current.bounds)) {
                    val selector = RecordedSelector(pkg, role, id, node.hintText?.toString(),
                        desc?.takeIf { it != text }, parentId, parentRole)
                    fields.add(RecorderControl(selector, bounds, node, fieldPath = path.toList()))
                }
            }
            if (clickable || (node.isSelected && node.isEnabled && !editor && id != null)) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (bounds.intersect(current.bounds)) {
                    val selector = RecordedSelector(pkg, role, id, text ?: childLabel, desc, parentId, parentRole)
                    if (clickable) controls.add(RecorderControl(selector, bounds, node, row?.label))
                    else selectedItems.add(selector)
                }
                if (clickable) return null
            }
            // A surrounding button may inherit a child label. Keep typed values out of its model description.
            return if (editor) null else desc ?: text ?: childLabel
        }
        visit(root, null, null, 0, null, false)
        verify(pkg, current)
        return RecorderSnapshot(current, controls, fields, titles, headers, texts, selectedItems, scrollAreas)
    }

    /** Restrict image authoring and dispatch to the unobscured application content. */
    // Some devices expose the collapsed sidebar handle as an unknown window type (-1).
    // Exclude the whole edge strip from both the captured pixels and the dispatch area.
    internal fun trimSideHandle(area: Rect, cover: Rect, displayWidth: Int): Boolean {
        if (cover.isEmpty || cover.width() > displayWidth / 20 || cover.height() <= cover.width()) return false
        when {
            cover.left == 0 -> area.left = maxOf(area.left, cover.right)
            cover.right == displayWidth -> area.right = minOf(area.right, cover.left)
            else -> return false
        }
        return true
    }

    fun imageBounds(pkg: String, stamp: WindowStamp, bar: PlaybackBar? = null): Rect {
        verify(pkg, stamp)
        val windows = service().windows
        val target = windows.singleOrNull { it.id == stamp.id } ?: throw RecorderWindowChanged()
        val area = Rect(stamp.bounds)
        // Some phones expose a separate system window for the camera housing.
        // Restrict the entire image and action area to the display's safe insets.
        @Suppress("DEPRECATION")
        val cutout = service().getSystemService(WindowManager::class.java).defaultDisplay.cutout
        if (cutout != null) {
            check(area.intersect(cutout.safeInsetLeft, cutout.safeInsetTop,
                stamp.width - cutout.safeInsetRight, stamp.height - cutout.safeInsetBottom)) {
                "The app window is covered."
            }
        }
        for (other in windows.filter { it.displayId == target.displayId && it.layer > target.layer }) {
            val cover = Rect().also(other::getBoundsInScreen)
            if (!Rect.intersects(area, cover)) continue
            // Only the actual, stationary Stop window can be handled separately by playback.
            if (bar != null && bar.id >= 0 && other.id == bar.id && other.type == AccessibilityWindowInfo.TYPE_SYSTEM &&
                !other.isActive && !other.isFocused && !other.isInPictureInPictureMode) {
                if (!bar.matches(other)) throw StopPlacementChanged()
                continue
            }
            if ((other.type == -1 || other.type == AccessibilityWindowInfo.TYPE_SYSTEM) &&
                !other.isActive && !other.isFocused && !other.isInPictureInPictureMode &&
                trimSideHandle(area, cover, stamp.width)) continue
            // System status and navigation bars may cover full-width edges of an edge-to-edge app.
            if (other.type == AccessibilityWindowInfo.TYPE_SYSTEM && !cover.contains(area)) {
                if (cover.left <= area.left && cover.right >= area.right) {
                    if (cover.top <= area.top) { area.top = cover.bottom; continue }
                    if (cover.bottom >= area.bottom) { area.bottom = cover.top; continue }
                }
                if (cover.top <= area.top && cover.bottom >= area.bottom) {
                    if (cover.left <= area.left) { area.left = cover.right; continue }
                    if (cover.right >= area.right) { area.right = cover.left; continue }
                }
            }
            val message = when {
                other.isInPictureInPictureMode -> "Close the picture-in-picture window and try again."
                other.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "Close the keyboard and try again."
                else -> "Close the window covering the target app and try again."
            }
            when (other.type) {
                AccessibilityWindowInfo.TYPE_SYSTEM, AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> throw RecorderWindowChanged(message)
            }
            error(message)
        }
        check(!area.isEmpty) { "The app window is covered." }
        return area
    }
}

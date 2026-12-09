package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.FlowCaptureFrames
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.*
import kotlin.coroutines.resume

internal object RecordedTapRunner {
    suspend fun run(node: FlowNode, frames: FlowCaptureFrames? = null, expected: WindowStamp? = null,
                    afterMs: Long = 0L, chatAfterTap: RecordedMessage? = null): NodeResult = withContext(Dispatchers.Main.immediate) {
        try {
            when (node) {
                is ScreenMLNode -> {
                    val selector = requireNotNull(node.recordedSelector)
                    check(selector.identifiable) { "Choose a control with a stable label or ID." }
                    val message = node.recordedMessage
                    val destination = chatAfterTap?.takeIf { expected == null && message == null && !it.send &&
                        it.field.packageName == selector.packageName && it.title.label == selector.chatRowName }
                    var scan = RecorderWindow.scan(selector.packageName, expected, (message ?: destination)?.title?.label)
                    if (node.recordedSearchResult && expected == null) {
                        val deadline = android.os.SystemClock.elapsedRealtime() + 6000L
                        while (scan.controls.none { it.matches(selector) } && android.os.SystemClock.elapsedRealtime() < deadline) {
                            delay(400)
                            scan = RecorderWindow.scan(selector.packageName)
                        }
                    }
                    if (node.recordedSearchQuery != null) {
                        check(message == null) { "The recorded step has conflicting actions." }
                        submitSearch(scan, selector, node.recordedSearchQuery)
                    } else if (message != null && !message.send) {
                        check(selector == message.field) { "The recorded text entry field is inconsistent." }
                        enterText(scan, message)
                        android.util.Log.d("RecorderGuide", "Verified approved text in the selected chat")
                    } else {
                        if (message != null) check(RecordedEditor.draft(scan, message) == MessageDraft.APPROVED) {
                            "The selected chat does not contain the approved draft."
                        }
                        val matches = scan.controls.filter { it.matches(selector) }
                        if (matches.isEmpty() && destination != null && scan.titles.count { it == destination.title } == 1 &&
                            scan.field(destination.field) != null) {
                            android.util.Log.d("RecorderGuide", "Verified that the recorded conversation is already open")
                            return@withContext NodeResult.Success
                        }
                        check(matches.isNotEmpty()) {
                            if (selector.chatRowName != null) "The recorded chat row is missing. Open the list where you selected the chat and run again."
                            else "The recorded control is missing."
                        }
                        check(matches.size == 1) { "More than one control matches." }
                        RecorderWindow.verify(selector.packageName, scan.stamp)
                        ensureActive()
                        check(matches.single().node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "The control declined the tap." }
                    }
                }
                is VisualTriggerNode -> imageTap(node, checkNotNull(frames) { "Screen sharing is required." }, expected, afterMs)
                else -> error("Choose a recorded tap.")
            }
            NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            NodeResult.Failure(e.message ?: "The target could not be verified.")
        }
    }

    private suspend fun submitSearch(initial: RecorderSnapshot, target: RecordedSelector, query: String) {
        require(query.isNotBlank() && query.length <= 200) { "Review the recorded search query." }
        val pkg = target.packageName
        suspend fun refresh(): RecorderSnapshot {
            delay(180)
            return RecorderWindow.scan(pkg).also {
                check(it.stamp.id == initial.stamp.id) { "The search window changed." }
            }
        }
        fun field(scan: RecorderSnapshot) = checkNotNull(scan.field(target)) { "The recorded search field is missing or ambiguous." }
        var scan = initial
        if (!field(scan).node.isFocused) {
            field(scan).node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            scan = refresh()
        }
        val input = field(scan)
        check(input.node.isFocused) { "Focus the recorded search field and retry." }
        check(input.draft.isEmpty() || input.draft == query) { "The search field already contains a different query. Review it before retrying." }
        if (input.draft.isEmpty()) {
            val arguments = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
            }
            check(input.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) { "The search field declined text entry." }
            scan = refresh()
        }
        val typed = field(scan)
        check(typed.node.isFocused && typed.draft == query) { "The search field did not show the approved query." }
        RecorderWindow.verify(pkg, scan.stamp)
        val submit = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
        check(typed.node.actionList.any { it.id == submit } && typed.node.performAction(submit)) {
            "The query is entered. This field did not accept the keyboard Search action."
        }
    }

    private suspend fun enterText(initial: RecorderSnapshot, message: RecordedMessage) {
        val pkg = message.field.packageName
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message.text)
        }
        suspend fun readBack(): RecorderSnapshot {
            delay(180)
            return RecorderWindow.scan(pkg, chatTitle = message.title.label).also {
                check(it.stamp.id == initial.stamp.id) { "The chat window changed during text entry." }
            }
        }
        var scan = initial
        var requestedFocus = false
        var openedKeyboard = false
        var refreshed = 0
        var writes = 0
        while (true) {
            val field = scan.messageField(message)
            val draft = try {
                RecordedEditor.draft(scan, message).also { RecorderWindow.verify(pkg, scan.stamp) }
            } catch (changed: RecorderWindowChanged) {
                // The keyboard can resize the chat while Android binds the editor. Recheck the
                // same window, title and field before any write. Keep the original write count.
                if (++refreshed > 2) throw changed
                scan = readBack()
                continue
            }
            currentCoroutineContext().ensureActive()
            when (draft) {
                MessageDraft.APPROVED -> return
                MessageDraft.DIFFERENT -> error("This chat has a different unsent draft. Review it before retrying.")
                MessageDraft.UNAVAILABLE -> {
                    if (!field.node.isFocused && !requestedFocus) {
                        requestedFocus = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    } else {
                        check(!openedKeyboard && field.node.isClickable) { "Android couldn’t verify this message box. Open its keyboard and retry." }
                        openedKeyboard = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
                MessageDraft.EMPTY -> {
                    check(writes < 2) { "I couldn’t verify the approved text in the selected chat’s message field." }
                    if (writes == 1 && !field.node.isFocused && !requestedFocus) {
                        requestedFocus = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    } else {
                        writes++
                        field.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        android.util.Log.d("RecorderGuide", "Requested text entry in the verified empty editor")
                    }
                }
            }
            scan = readBack()
        }
    }

    suspend fun appFrame(frames: FlowCaptureFrames, pkg: String, stamp: WindowStamp,
                         area: Rect, afterMs: Long): Bitmap {
        check(RecorderWindow.imageBounds(pkg, stamp).contains(area)) { "The recorded search area is covered." }
        val frame = withContext(Dispatchers.Default) {
            withTimeoutOrNull(3500L) {
                var bitmap: Bitmap? = null
                while (bitmap == null) {
                    val valid = frames.withLatestFrame { frame ->
                        if (frame.width == stamp.width && frame.height == stamp.height && frame.observedAtMs >= afterMs) {
                            val full = frame.toBitmap()
                            try {
                                bitmap = Bitmap.createBitmap(full, area.left, area.top, area.width(), area.height())
                            } finally {
                                if (bitmap !== full) full.recycle()
                            }
                        }
                        true
                    }
                    if (valid != true) break
                }
                bitmap
            }
        }
        checkNotNull(frame) { "No current full-display frame. Check screen sharing and try again." }
        try {
            check(RecorderWindow.imageBounds(pkg, stamp).contains(area)) { "The screen changed during capture." }
            return frame
        } catch (e: Exception) {
            frame.recycle()
            throw e
        }
    }

    fun origin(frame: Bitmap, template: Bitmap): Int {
        fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
        return ExactCropMatcher.uniqueOrigin(pixels(frame), frame.width, frame.height,
            pixels(template), template.width, template.height)
    }

    private suspend fun imageTap(node: VisualTriggerNode, frames: FlowCaptureFrames, expected: WindowStamp?, afterMs: Long) {
        val image = requireNotNull(node.recordedImage)
        val stamp = RecorderWindow.scan(image.packageName, expected).stamp
        check(stamp.width == image.displayWidth && stamp.height == image.displayHeight) { "Display size changed. Re-record this crop." }
        val area = Rect(node.searchRegionX, node.searchRegionY, node.searchRegionX + node.searchRegionWidth,
            node.searchRegionY + node.searchRegionHeight)
        check(!area.isEmpty) { "The saved search area is invalid." }
        val frame = appFrame(frames, image.packageName, stamp, area, maxOf(afterMs, AccessibilityRouter.lastWindowChangeMs))
        val center = try {
            withContext(Dispatchers.Default) {
                val template = checkNotNull(BitmapFactory.decodeFile(node.templateImagePath)) { "The saved crop is missing." }
                try {
                    val offset = origin(frame, template)
                    Pair(area.left + offset % frame.width + template.width / 2f,
                        area.top + offset / frame.width + template.height / 2f)
                } finally { template.recycle() }
            }
        } finally { frame.recycle() }
        check(RecorderWindow.imageBounds(image.packageName, stamp).contains(area)) { "The target window changed." }
        currentCoroutineContext().ensureActive()
        val service = checkNotNull(AccessibilityRouter.getService()) { "Accessibility disconnected." }
        val path = Path().apply { moveTo(center.first, center.second) }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 50L)).build()
        val completed = suspendCancellableCoroutine { continuation ->
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) { continuation.resume(true) }
                override fun onCancelled(gestureDescription: GestureDescription) { continuation.resume(false) }
            }
            if (!service.dispatchGesture(gesture, callback, null)) continuation.resume(false)
        }
        check(completed) { "The tap was interrupted." }
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.InputMethod
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import com.autonion.automationcompanion.AccessibilityFeature
import com.autonion.automationcompanion.AccessibilityRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class MessageDraft { EMPTY, APPROVED, DIFFERENT, UNAVAILABLE }

/** Inspect the verified editor only when its accessibility text could be a spoken prompt. */
internal object RecordedEditor {
    private val inputSession = Mutex()

    private fun unavailable(reason: String): MessageDraft {
        Log.d("RecorderGuide", "Editor verification unavailable ($reason)")
        return MessageDraft.UNAVAILABLE
    }

    suspend fun draft(scan: RecorderSnapshot, message: RecordedMessage): MessageDraft {
        val field = scan.messageField(message)
        val reported = field.draft
        if (reported.isEmpty()) return MessageDraft.EMPTY
        // Native text navigation identifies actual text even when the literal message is "Message".
        if (reported == message.text && field.node.movementGranularities and
            AccessibilityNodeInfo.MOVEMENT_GRANULARITY_CHARACTER != 0) return MessageDraft.APPROVED
        if (!field.node.isFocused) return unavailable("no focused editor")
        return inputSession.withLock {
            val state = if (Build.VERSION.SDK_INT >= 33) inspectFocused(scan, message, field) else MessageDraft.UNAVAILABLE
            if (state == MessageDraft.UNAVAILABLE) checkEditorLength(scan, message, field) else state
        }
    }

    @androidx.annotation.RequiresApi(33)
    private suspend fun inspectFocused(scan: RecorderSnapshot, message: RecordedMessage, field: RecorderControl): MessageDraft {
        val service = AccessibilityRouter.getService() ?: return unavailable("service disconnected")
        val pkg = message.field.packageName
        val id = field.selector.resourceId ?: return unavailable("missing field ID")
        val resources = try { service.packageManager.getResourcesForApplication(pkg) }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { return unavailable("app resources unavailable") }
        fun stillFocused() = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) == field.node
        RecorderWindow.verify(pkg, scan.stamp)
        if (!stillFocused()) return unavailable("input focus changed")

        val flag = AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
        val settings = service.serviceInfo ?: return unavailable("service disconnected")
        val temporary = settings.flags and flag == 0
        if (temporary) service.serviceInfo = settings.apply { flags = flags or flag }
        try {
            // Binding the accessibility input connection is asynchronous, even for an already-focused editor.
            fun binding(): Pair<EditorInfo, InputMethod.AccessibilityInputConnection>? {
                val input = service.inputMethod ?: return null
                val editor = input.currentInputEditorInfo ?: return null
                if (editor.packageName != pkg || editor.fieldId <= 0) return null
                val name = try { resources.getResourceName(editor.fieldId) }
                    catch (_: Resources.NotFoundException) { return null }
                return if (name == id) input.currentInputConnection?.let { editor to it } else null
            }
            val bound = withTimeoutOrNull(1800L) {
                var current = binding()
                while (current == null) {
                    delay(50)
                    current = binding()
                }
                current
            } ?: return unavailable("no matching input connection")

            // Recheck protection and chat identity after binding, before asking about editor content.
            val fresh = RecorderWindow.scan(pkg, scan.stamp, message.title.label)
            val currentField = fresh.messageField(message)
            if (currentField.node != field.node || currentField.draft != field.draft || !stillFocused() ||
                service.inputMethod?.currentInputEditorInfo !== bound.first) return unavailable("editor changed")
            val state = withContext(Dispatchers.IO) {
                // Include one extra character on either side to distinguish an exact draft from a prefix.
                val span = message.text.length + 1
                val sample = bound.second.getSurroundingText(span, span, 0)
                if (sample == null) {
                    Log.d("RecorderGuide", "Editor returned no surrounding text")
                    return@withContext MessageDraft.UNAVAILABLE
                }
                // Legacy input connections return -1 even for a valid response. Match its
                // relative selection to the actual cursor before treating it as the entire draft.
                val start = currentField.node.textSelectionStart
                val end = currentField.node.textSelectionEnd
                when {
                    sample.offset < 0 && (start < 0 || end < 0 || minOf(start, end) != sample.selectionStart ||
                        maxOf(start, end) != sample.selectionEnd) -> unavailable("unanchored surrounding text")
                    sample.offset > 0 -> MessageDraft.DIFFERENT
                    sample.text.isEmpty() && sample.selectionStart == 0 && sample.selectionEnd == 0 -> MessageDraft.EMPTY
                    sample.text.toString() == message.text -> MessageDraft.APPROVED
                    else -> MessageDraft.DIFFERENT
                }
            }
            RecorderWindow.verify(pkg, fresh.stamp)
            if (!stillFocused() || service.inputMethod?.currentInputEditorInfo !== bound.first) return unavailable("editor changed")
            Log.d("RecorderGuide", "Verified focused editor state: $state")
            return state
        } finally {
            if (temporary) service.serviceInfo?.let { current ->
                if (current.flags and flag != 0) service.serviceInfo = current.apply { flags = flags and flag.inv() }
            }
        }
    }

    /** A TextView selection event carries its editable length even when its input connection
     * cannot return surrounding text. Request a fresh event only from the approved field. */
    private suspend fun checkEditorLength(scan: RecorderSnapshot, message: RecordedMessage, field: RecorderControl): MessageDraft {
        val pkg = message.field.packageName
        val service = AccessibilityRouter.getService() ?: return unavailable("service disconnected")
        val fresh = RecorderWindow.scan(pkg, scan.stamp, message.title.label)
        val editor = fresh.messageField(message)
        val node = editor.node
        if (node != field.node || service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) != node ||
            editor.draft != field.draft) return unavailable("editor changed")
        // Preserve a selection/caret inside an existing draft. Its position can prove that
        // the draft is too long, but cannot by itself confirm the approved text.
        val cursor = maxOf(node.textSelectionStart, node.textSelectionEnd)
        if (cursor > 0) return if (cursor > message.text.length) MessageDraft.DIFFERENT else MessageDraft.UNAVAILABLE
        var length: Int? = null
        var changed = false
        val since = SystemClock.uptimeMillis()
        val listener = object : AccessibilityFeature {
            override val eventTypes = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED
            override fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
                if (event.eventTime < since || event.windowId != scan.stamp.id || event.packageName != pkg) return
                when (event.eventType) {
                    AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> if (event.source == node) changed = true
                    AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                        if (event.fromIndex == 0 && event.toIndex == 0 && event.itemCount >= 0 && event.source == node)
                            length = event.itemCount
                    }
                }
            }
        }
        AccessibilityRouter.register(listener)
        try {
            // Setting an unchanged selection emits no event. Clear and immediately restore the
            // insertion point at zero without entering, selecting, deleting or sending text.
            val atStart = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 0)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION)
            if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, atStart)) return unavailable("cursor check declined")
            val count = withTimeoutOrNull(1000L) {
                while (length == null && !changed) delay(25)
                length
            } ?: return unavailable("no current editor length")
            val confirmed = RecorderWindow.scan(pkg, fresh.stamp, message.title.label).messageField(message)
            if (changed || confirmed.node != node || confirmed.draft != editor.draft ||
                service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) != node) return unavailable("editor changed during cursor check")
            val state = when (count) {
                0 -> MessageDraft.EMPTY
                message.text.length -> MessageDraft.UNAVAILABLE
                else -> MessageDraft.DIFFERENT
            }
            Log.d("RecorderGuide", "Verified editor state from selection event: $state")
            return state
        } finally {
            AccessibilityRouter.unregister(listener)
        }
    }
}

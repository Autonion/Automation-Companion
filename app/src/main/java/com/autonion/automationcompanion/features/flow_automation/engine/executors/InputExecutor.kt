package com.autonion.automationcompanion.features.flow_automation.engine.executors

import android.util.Log
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTapRunner
import com.autonion.automationcompanion.features.flow_automation.engine.NodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.model.FlowContext
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import com.autonion.automationcompanion.features.flow_automation.model.InputSource
import com.autonion.automationcompanion.features.semantic_automation.core.AccessibilityTreeReader
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "InputExecutor"

class InputExecutor : NodeExecutor {

    override suspend fun execute(node: FlowNode, context: FlowContext): NodeResult {
        val inputNode = node as? InputNode
            ?: return NodeResult.Failure("Expected InputNode but got ${node::class.simpleName}")

        inputNode.recordedField?.let { selector ->
            val source = inputNode.inputSource
            val value = when (source) {
                is InputSource.Static -> source.text
                is InputSource.FromContext -> context.getString(source.key)?.let { if (inputNode.firstLineOnly) it.lineSequence().first() else it }
                is InputSource.Clipboard -> null
            }
            if (inputNode.appendOnNewLine && (source !is InputSource.FromContext || inputNode.submitAfterInput))
                return NodeResult.Failure("Appending requires a text source and cannot submit the field.")
            if (source !is InputSource.Clipboard && value.isNullOrEmpty()) return NodeResult.Failure("The flow has no text to insert.")
            if (inputNode.submitAfterInput && value != null) {
                if (value.isBlank() || value.length > 200) return NodeResult.Failure("Review the search query. Use 1–200 characters.")
                val scan = RecordedTapRunner.awaitSearchField(selector, inputNode.ifMissing, (inputNode.timeoutMs - 2_000L).coerceIn(0L, 6_000L))
                val reopened = context.consumeOpenedFallback(inputNode.id, scan.stamp.id)
                RecordedTapRunner.submitSearch(scan, selector, value, inputNode.replaceSearchQuery ?: reopened)
                return NodeResult.Success
            }
            val (scan, field) = RecordedTapRunner.findTarget(selector.packageName, inputNode.ifMissing) { it.matchingFields(selector) }
            val draft = field.draft
            if (draft.isNotEmpty() && !inputNode.appendOnNewLine) return NodeResult.Failure("The approved input field already contains text.")
            val expected = if (inputNode.appendOnNewLine) {
                if (draft.isEmpty()) return NodeResult.Failure("Open the existing note before appending.")
                draft + (if (draft.endsWith('\n')) "" else "\n") + value
            } else value
            RecorderWindow.verify(selector.packageName, scan.stamp)
            currentCoroutineContext().ensureActive()
            if (inputNode.appendOnNewLine && (!field.node.refresh() || field.draft != draft))
                return NodeResult.Failure("The note changed before the append. Review it and try again.")
            val ok = if (source is InputSource.Clipboard) field.node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                else field.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, expected)
                })
            if (!ok) return NodeResult.Failure("The selected field declined the input.")
            delay(180)
            val fresh = RecorderWindow.scan(selector.packageName)
            val updated = fresh.field(selector)
            if (fresh.stamp.id != scan.stamp.id || updated == null || updated.draft.isEmpty() ||
                (expected != null && expected != updated.draft)) return NodeResult.Failure("Could not verify text in the selected field.")
            if (inputNode.submitAfterInput) {
                RecorderWindow.verify(selector.packageName, fresh.stamp)
                currentCoroutineContext().ensureActive()
                if (!updated.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id))
                    return NodeResult.Failure("The selected field declined the submit action.")
            }
            return NodeResult.Success
        }

        if (!AccessibilityTreeReader.isAvailable()) {
            return NodeResult.Failure("AccessibilityService is not connected")
        }

        if (inputNode.inputSource is InputSource.Clipboard) {
            Log.d(TAG, "Attempting to paste clipboard into focused field")
            val pasteSuccess = AccessibilityTreeReader.performPasteOnFocused()
            if (!pasteSuccess) {
                return NodeResult.Failure("Could not find a focused editable element or failed to paste clipboard")
            }

            if (inputNode.submitAfterInput) {
                delay(300)
                val submitSuccess = AccessibilityTreeReader.performImeAction()
                if (!submitSuccess) {
                    Log.w(TAG, "Failed to submit IME action after clipboard paste")
                }
            }

            return NodeResult.Success
        }

        val textToInput = when (val source = inputNode.inputSource) {
            is InputSource.Static -> source.text
            is InputSource.FromContext -> context.get<Any>(source.key)?.toString() ?: ""
            is InputSource.Clipboard -> ""
        }

        Log.d(TAG, "Attempting text entry")

        // By default, try setting text on the currently focused field.
        val success = AccessibilityTreeReader.performSetTextOnFocused(textToInput)

        if (!success) {
            return NodeResult.Failure("Could not find a focused editable element or failed to set text")
        }

        if (inputNode.submitAfterInput) {
            delay(300) // Small delay before submission
            val submitSuccess = AccessibilityTreeReader.performImeAction()
            if (!submitSuccess) {
                Log.w(TAG, "Failed to submit IME action after text input")
            }
        }

        return NodeResult.Success
    }
}

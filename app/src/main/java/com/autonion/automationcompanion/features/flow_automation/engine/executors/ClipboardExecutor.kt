package com.autonion.automationcompanion.features.flow_automation.engine.executors

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.NodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.model.ClipboardNode
import com.autonion.automationcompanion.features.flow_automation.model.ClipboardOperation
import com.autonion.automationcompanion.features.flow_automation.model.FlowContext
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.model.InputSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ClipboardExecutor"

/** Null can be Android denying a background read. Only a readable, empty item is a miss. */
internal fun readCurrentClipboardText(node: ClipboardNode, context: FlowContext, text: String?): NodeResult {
    context.remove(node.contextKey)
    return when {
        text == null -> NodeResult.Failure("Android did not provide clipboard text at this step.", allowRecovery = false)
        text.isEmpty() && context.graph?.missKey(node) != null -> NodeResult.NoImageMatch(node.contextKey)
        text.isEmpty() -> NodeResult.Failure("The clipboard contains no text.", allowRecovery = false)
        else -> {
            context.put(node.contextKey, text)
            NodeResult.Success
        }
    }
}

class ClipboardExecutor(private val appContext: Context?) : NodeExecutor {

    override suspend fun execute(node: FlowNode, context: FlowContext): NodeResult {
        val clipboardNode = node as? ClipboardNode
            ?: return NodeResult.Failure("Expected ClipboardNode but got ${node::class.simpleName}")

        val checkText = clipboardNode.operation == ClipboardOperation.READ && context.graph?.missKey(node) != null
        val needsFreshText = clipboardNode.requireCurrentText || checkText
        val ctx = AccessibilityRouter.getService() ?: appContext
            ?: return NodeResult.Failure("App context not available")

        return withContext(Dispatchers.Main) {
            try {
                val clipboardManager = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@withContext NodeResult.Failure("ClipboardManager not available")

                when (clipboardNode.operation) {
                    ClipboardOperation.READ -> {
                        val clipData = clipboardManager.primaryClip
                        val text = clipData?.let {
                            if (it.itemCount == 0) "" else it.getItemAt(0).coerceToText(ctx)?.toString()
                        }
                        if (needsFreshText) {
                            readCurrentClipboardText(clipboardNode, context, text)
                        } else if (text != null) {
                            Log.d(TAG, "Read text from clipboard")
                            context.put(clipboardNode.contextKey, text)
                            NodeResult.Success
                        } else if (context.contains(clipboardNode.contextKey)) {
                            Log.w(TAG, "Clipboard unavailable. Using the previous context value.")
                            NodeResult.Success
                        } else {
                            Log.w(TAG, "Clipboard is empty")
                            context.put(clipboardNode.contextKey, "")
                            NodeResult.Success
                        }
                    }
                    ClipboardOperation.WRITE -> {
                        val textToWrite = resolveTextToWrite(clipboardNode, context)
                        if (clipboardNode.requireCurrentText && textToWrite.isEmpty())
                            return@withContext NodeResult.Failure("The flow has no text to copy.")
                        val clip = ClipData.newPlainText("automation", textToWrite)
                        clipboardManager.setPrimaryClip(clip)
                        Log.d(TAG, "Wrote text to clipboard")
                        NodeResult.Success
                    }
                }
            } catch (e: Exception) {
                if (needsFreshText) {
                    if (clipboardNode.operation == ClipboardOperation.READ) context.remove(clipboardNode.contextKey)
                    return@withContext NodeResult.Failure("Clipboard access failed.", allowRecovery = false)
                }
                if (clipboardNode.operation == ClipboardOperation.READ && context.contains(clipboardNode.contextKey)) {
                    Log.w(TAG, "Clipboard read failed. Using the previous context value.")
                    return@withContext NodeResult.Success
                }
                Log.e(TAG, "Clipboard operation failed")
                NodeResult.Failure("Clipboard operation failed.")
            }
        }
    }

    private fun resolveTextToWrite(node: ClipboardNode, context: FlowContext): String {
        return when (val source = node.inputSource) {
            is InputSource.Static -> {
                if (source.text.isEmpty() && context.contains(node.contextKey)) {
                    context.get<Any>(node.contextKey)?.toString() ?: ""
                } else {
                    source.text
                }
            }
            is InputSource.FromContext -> {
                val key = source.key.ifBlank { node.contextKey }
                context.get<Any>(key)?.toString() ?: ""
            }
            is InputSource.Clipboard -> context.get<Any>(node.contextKey)?.toString() ?: ""
        }
    }
}

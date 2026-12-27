package com.autonion.automationcompanion.features.flow_automation.ui.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas.flowEditorColors
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodeConfigPanel
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.NodePalette
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DisposableHandle
import java.util.UUID

/** A transient picker above the recorded app. Finishing it restores that app's current screen. */
internal class RecorderNodePickerActivity : ComponentActivity() {
    private data class Session(val editor: FlowEditorViewModel, val result: CompletableDeferred<FlowNode?>)

    companion object {
        private const val SESSION_ID = "recorder_picker_session"
        private val sessions = mutableMapOf<String, Session>()

        suspend fun open(context: Context, editor: FlowEditorViewModel, result: CompletableDeferred<FlowNode?>): FlowNode? {
            val id = UUID.randomUUID().toString()
            sessions[id] = Session(editor, result)
            try {
                context.startActivity(Intent(context, RecorderNodePickerActivity::class.java)
                    .putExtra(SESSION_ID, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
                return result.await()
            } finally {
                sessions.remove(id)
                result.cancel()
            }
        }
    }

    private var completion: DisposableHandle? = null
    private var session: Session? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val current = sessions[intent.getStringExtra(SESSION_ID)]
        if (current == null) {
            finishAndRemoveTask()
            return
        }
        session = current
        completion = current.result.invokeOnCompletion {
            runOnUiThread { if (!isFinishing && !isDestroyed) finishAndRemoveTask() }
        }
        val editor = current.editor
        setContent {
            AppTheme {
                val state by editor.state.collectAsState()
                val cancel = { editor.finishRecordedChoice(false) }
                BackHandler(onBack = cancel)
                Column(Modifier.fillMaxSize().background(flowEditorColors().canvasBg).systemBarsPadding(),
                    verticalArrangement = Arrangement.Bottom) {
                    val draft = state.recordedNodeDraft
                    if (draft == null) {
                        NodePalette(onAddNode = { editor.addNode(it) }, onDismiss = cancel)
                    } else {
                        TextButton(onClick = cancel) { Text("Cancel selection") }
                        NodeConfigPanel(node = draft, onUpdateNode = editor::updateNode, onDeleteNode = cancel,
                            onLaunchOverlay = { node ->
                                if (Settings.canDrawOverlays(this@RecorderNodePickerActivity)) editor.launchOverlayForNode(node, taskId)
                                else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
                            }, onDone = { editor.finishRecordedChoice(true) })
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        completion?.dispose()
        if (isFinishing) session?.result?.complete(null)
        super.onDestroy()
    }
}

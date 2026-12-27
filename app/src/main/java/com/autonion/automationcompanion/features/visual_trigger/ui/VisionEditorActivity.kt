package com.autonion.automationcompanion.features.visual_trigger.ui

import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderNodeEditor
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
import com.autonion.automationcompanion.features.visual_trigger.service.CaptureOverlayService
import com.autonion.automationcompanion.ui.theme.AppTheme

class VisionEditorActivity : ComponentActivity() {
    private var savedPath: String? = null

    private var recording: kotlinx.coroutines.DisposableHandle? = null

    override fun onDestroy() {
        recording?.dispose()
        if (isFinishing) RecorderNodeEditor.finish(intent.getStringExtra(RecorderNodeEditor.SESSION), savedPath)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recording = RecorderNodeEditor.bind(this)
        if (isFinishing) return

        val imagePath = intent.getStringExtra("IMAGE_PATH")
        val presetId = intent.getStringExtra("PRESET_ID")
        val appendPresetId = intent.getStringExtra("EXTRA_APPEND_TO_PRESET_ID")
        val presetName = intent.getStringExtra("EXTRA_PRESET_NAME") ?: "New Automation"
        
        val isFlowMode = intent.getBooleanExtra(FlowOverlayContract.EXTRA_FLOW_MODE, false)
        val flowNodeId = intent.getStringExtra(FlowOverlayContract.EXTRA_FLOW_NODE_ID)

        val flowVisionJson = intent.getStringExtra("EXTRA_FLOW_VISION_JSON")
        val clearOnStart = intent.getBooleanExtra("EXTRA_CLEAR_ON_START", false)

        if (imagePath == null && presetId == null && flowVisionJson == null) {
            Toast.makeText(this, "No image or preset to edit", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setEdgeToEdgeContent {
            AppTheme {
                VisionEditorScreen(
                    imagePath = imagePath ?: "",
                    presetId = presetId,
                    appendPresetId = appendPresetId,
                    presetName = presetName,
                    isFlowMode = isFlowMode,
                    flowNodeId = flowNodeId,
                    proposedRegion = intent.getParcelableExtra(RecorderNodeEditor.PROPOSED_REGION),
                    onSaved = { savedId ->
                        if (intent.hasExtra(RecorderNodeEditor.SESSION)) savedPath = savedId
                        else if (isFlowMode && flowNodeId != null && savedId != null) {
                            val resultIntent = Intent(FlowOverlayContract.ACTION_FLOW_VISION_DONE).apply {
                                putExtra(FlowOverlayContract.EXTRA_RESULT_NODE_ID, flowNodeId)
                                putExtra(FlowOverlayContract.EXTRA_RESULT_FILE_PATH, savedId)
                            }
                            LocalBroadcastManager.getInstance(this@VisionEditorActivity).sendBroadcast(resultIntent)
                        } 
                        // Always re-show the overlay so user can capture more or close manually
                        showOverlayAgain(if (!isFlowMode) savedId else null)
                        finish()
                    },
                    onCancel = {
                        showOverlayAgain(null)
                        finish()
                    },
                    onRecapture = {
                        if (intent.hasExtra(RecorderNodeEditor.SESSION)) savedPath = RecorderNodeEditor.RECAPTURE
                        else showOverlayAgain(null)
                        finish()
                    },
                    flowVisionJson = flowVisionJson
                )
            }
        }
    }

    private fun showOverlayAgain(presetId: String?) {
        // A standalone edit must never start or retarget a capture session.
        val sessionId = intent.getStringExtra(CaptureOverlayService.EXTRA_CAPTURE_SESSION_ID) ?: return
        try {
            val intent = Intent(this, CaptureOverlayService::class.java).apply {
                action = "ACTION_SHOW_OVERLAY"
                putExtra(CaptureOverlayService.EXTRA_CAPTURE_SESSION_ID, sessionId)
                if (presetId != null) {
                    putExtra("EXTRA_PRESET_ID", presetId)
                }
            }
            startService(intent)
        } catch (_: Exception) {
            // Service may not be running
        }
    }
}

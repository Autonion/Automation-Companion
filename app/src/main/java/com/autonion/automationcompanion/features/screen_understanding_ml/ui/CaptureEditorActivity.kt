package com.autonion.automationcompanion.features.screen_understanding_ml.ui

import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderNodeEditor
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent
import androidx.lifecycle.ViewModelProvider
import com.autonion.automationcompanion.features.screen_understanding_ml.core.ScreenUnderstandingService
import com.autonion.automationcompanion.ui.theme.AppTheme

class CaptureEditorActivity : ComponentActivity() {
    private lateinit var model: CaptureEditorViewModel
    private var pickedTarget: String? = null
    private val ownsCaptureSession get() = !intent.hasExtra("PRESET_ID") && !intent.hasExtra(RecorderNodeEditor.SESSION)

    private var recording: kotlinx.coroutines.DisposableHandle? = null

    override fun onDestroy() {
        recording?.dispose()
        if (isFinishing) RecorderNodeEditor.finish(intent.getStringExtra(RecorderNodeEditor.SESSION), pickedTarget)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recording = RecorderNodeEditor.bind(this)
        if (isFinishing) return
        model = ViewModelProvider(this)[CaptureEditorViewModel::class.java]
        model.load(intent)
        setEdgeToEdgeContent {
            AppTheme {
                CaptureEditorScreen(model,
                    onCancel = { finish() },
                    onSaved = {
                        if (model.pickingOcr) pickedTarget = model.selected?.anchor?.text
                        else if (model.pickingTarget) pickedTarget = model.selected?.anchor?.id
                        else Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
                        if (ownsCaptureSession) moveTaskToBack(true)
                        finish()
                    },
                    onRecapture = { draftPath ->
                        if (draftPath != null) {
                            startActivity(Intent(this, SetupFlowActivity::class.java).apply {
                                putExtra("presetName", model.name)
                                putExtra("EXTRA_EDITOR_DRAFT_PATH", draftPath)
                            })
                        } else {
                            Toast.makeText(this, "Navigate to the screen, then tap Capture screen", Toast.LENGTH_SHORT).show()
                            moveTaskToBack(true)
                        }
                        finish()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (ownsCaptureSession) ScreenUnderstandingService.instance?.setOverlayVisibility(false)
    }

    override fun onPause() {
        if (ownsCaptureSession) ScreenUnderstandingService.instance?.setOverlayVisibility(true)
        super.onPause()
    }
}

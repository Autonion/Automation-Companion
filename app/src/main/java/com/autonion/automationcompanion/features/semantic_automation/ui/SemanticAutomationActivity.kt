package com.autonion.automationcompanion.features.semantic_automation.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import com.autonion.automationcompanion.features.flow_automation.recorder.GuidedFlowEditor
import com.autonion.automationcompanion.ui.theme.AppTheme
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent

class SemanticAutomationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setEdgeToEdgeContent {
            AppTheme { GuidedFlowEditor(intent.getStringExtra("command").orEmpty()) { finish() } }
        }
    }
}

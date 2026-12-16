package com.autonion.automationcompanion.features.semantic_automation.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.autonion.automationcompanion.features.semantic_automation.ml.InferencePreferences
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.ModelStorageManager
import com.autonion.automationcompanion.ui.theme.AppTheme
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent

/** A separate host keeps the calling flow editor and its setup dialog on the back stack. */
class ModelManagerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setEdgeToEdgeContent {
            AppTheme { ModelManagerRoute(onBack = ::finish) }
        }
    }
}

@Composable
internal fun rememberModelSetupLauncher(onReturn: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // Preferences are saved as the user edits them, including when leaving via system Back.
        onReturn()
    }
    return { launcher.launch(Intent(context, ModelManagerActivity::class.java)) }
}

@Composable
internal fun ModelManagerRoute(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { InferencePreferences(context) }
    var mode by remember(preferences) { mutableStateOf(preferences.mode) }
    ModelManagerScreen(
        storageManager = remember(context) { ModelStorageManager(context) },
        localServerEngine = remember(context) { LocalServerLLMEngine.getInstance(context) },
        inferenceMode = mode,
        onInferenceModeChanged = { next ->
            preferences.mode = next
            mode = next
        },
        onNavigateBack = onBack
    )
}

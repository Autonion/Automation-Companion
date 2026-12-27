package com.autonion.automationcompanion.features.gesture_recording_playback.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.PresetManager

private const val DIALOG_ANIM_DURATION = 220

@Composable
fun NewPresetDialog(
    existingPresetNames: Set<String> = emptySet(),
    onCreate: suspend (String) -> String?,
    onCancel: () -> Unit
) {
    var text by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val scale = remember { Animatable(0.9f) }
    val alpha = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val trimmedText = text.trim()
    val nameError = if (text.isEmpty()) null else PresetManager.nameError(trimmedText)
        ?: "A preset with this name already exists".takeIf {
            existingPresetNames.any { existing -> existing.equals(trimmedText, ignoreCase = true) }
        }

    LaunchedEffect(Unit) {
        scale.animateTo(1f, tween(DIALOG_ANIM_DURATION, easing = FastOutSlowInEasing))
        alpha.animateTo(1f, tween(DIALOG_ANIM_DURATION))
    }

    fun dismissThen(callback: () -> Unit) {
        scope.launch {
            scale.animateTo(0.95f, tween(120))
            alpha.animateTo(0f, tween(120))
            callback()
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onCancel() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                }
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = "New Automation",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; saveError = null },
                    enabled = !saving,
                    label = { Text("Preset name") },
                    isError = nameError != null || saveError != null,
                    supportingText = {
                        (nameError ?: saveError)?.let { Text(it) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp),
                    singleLine = true
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(enabled = !saving, onClick = { dismissThen(onCancel) }) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            if (!saving) {
                                saving = true
                                scope.launch {
                                    try { saveError = onCreate(trimmedText) }
                                    finally { saving = false }
                                }
                            }
                        },
                        enabled = !saving && trimmedText.isNotEmpty() && nameError == null
                    ) {
                        Text("Create")
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDeleteDialog(presetName: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val scale = remember { Animatable(0.9f) }
    val alpha = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scale.animateTo(1f, tween(DIALOG_ANIM_DURATION, easing = FastOutSlowInEasing))
        alpha.animateTo(1f, tween(DIALOG_ANIM_DURATION))
    }

    fun dismissThen(callback: () -> Unit) {
        scope.launch {
            scale.animateTo(0.95f, tween(120))
            alpha.animateTo(0f, tween(120))
            callback()
        }
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    this.alpha = alpha.value
                }
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = "Delete Preset",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Are you sure you want to delete '$presetName'?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { dismissThen(onCancel) }) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { dismissThen(onConfirm) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("Delete")
                    }
                }
            }
        }
    }
}

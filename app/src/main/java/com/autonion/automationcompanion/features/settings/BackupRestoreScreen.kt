@file:OptIn(ExperimentalMaterial3Api::class)

package com.autonion.automationcompanion.features.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autonion.automationcompanion.ui.components.*
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.*

@Composable
fun BackupRestoreScreen(
    onBack: () -> Unit,
    viewModel: BackupRestoreViewModel = viewModel()
) {
    var page by rememberSaveable { mutableStateOf(BackupPage.Export) }
    AuroraBackground { BackupContent(onBack, page, { page = it }, viewModel) }
}

internal enum class BackupPage { Export, Categories, Restore }

@Composable
internal fun BackupContent(
    onBack: (() -> Unit)?, page: BackupPage, select: (BackupPage) -> Unit,
    viewModel: BackupRestoreViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    // SAF launchers
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        uri?.let { viewModel.export(it) }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.import(it) }
    }

    // Snackbar
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.successMessage, uiState.errorMessage) {
        uiState.successMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Short)
            viewModel.clearMessages()
        }
        uiState.errorMessage?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Long)
            viewModel.clearMessages()
        }
    }

    val choosing = page == BackupPage.Categories
    val busy = uiState.isExporting || uiState.isImporting
    val categories = listOf(
        BackupOption("Gesture presets", HomeGlyph.Gesture, uiState.gesturePresets, viewModel::toggleGesturePresets),
        BackupOption("Visual trigger presets", HomeGlyph.Visual, uiState.visionPresets, viewModel::toggleVisionPresets),
        BackupOption("Visual trigger images", HomeGlyph.Folder, uiState.visionImages, viewModel::toggleVisionImages),
        BackupOption("UI recognition presets", HomeGlyph.Recognition, uiState.mlPresets, viewModel::toggleMlPresets),
        BackupOption("Flow graphs", HomeGlyph.Flow, uiState.flows, viewModel::toggleFlows),
        BackupOption("All flow assets", HomeGlyph.Folder, uiState.flowAssets, viewModel::toggleFlowAssets),
        BackupOption("System presets, chats and logs", HomeGlyph.SignalHub, uiState.systemContextDb, viewModel::toggleSystemContextDb),
        BackupOption("Excluded apps", HomeGlyph.Shield, uiState.excludedApps, viewModel::toggleExcludedApps)
    )
    val count = categories.count { it.selected }
    BackHandler(choosing) { select(BackupPage.Export) }
    Box(Modifier.fillMaxSize()) {
        if (choosing) {
            PanelPage("Choose data", { select(BackupPage.Export) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$count categories selected", Modifier.weight(1f), color = panels.ink)
                    TextButton({ viewModel.selectAllCategories(count == 0) }) {
                        Text(if (count == 0) "Select all" else "Clear all", color = panels.soft)
                    }
                }
                AppPanel {
                    categories.forEachIndexed { i, option ->
                        PanelRow(option.icon, option.name, onClick = { option.change(!option.selected) }, divider = i > 0) {
                            Checkbox(option.selected, null)
                        }
                    }
                }
                Text("Flow graphs always include the images they use. Select All flow assets to include images from every saved flow.",
                    Modifier.padding(vertical = 18.dp), color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
                PanelButton("Done", { select(BackupPage.Export) }, Modifier.fillMaxWidth())
            }
        } else PanelPage("Backup & restore", onBack) {
            val tab = if (page == BackupPage.Restore) 1 else 0
            PanelTabs(listOf("Back up", "Restore"), tab) {
                if (!busy) select(if (it == 0) BackupPage.Export else BackupPage.Restore)
            }
            Spacer(Modifier.height(16.dp))
            if (tab == 0) {
                AppPanel(tinted = true) {
                    Box {
                        ContourWave(Modifier.align(Alignment.TopEnd).fillMaxWidth(.4f).height(54.dp))
                        PanelRow(HomeGlyph.Backup, "Backup file", "Autonion  ·  .atnbak")
                    }
                    PanelRow(null, "Estimated size", divider = true) {
                        Text(Formatter.formatShortFileSize(context, uiState.estimatedSize), color = panels.ink,
                            fontWeight = FontWeight.Bold)
                    }
                }
                PanelTitle("Options")
                AppPanel {
                    PanelRow(HomeGlyph.Folder, "Choose data", "$count of " + categories.size + " categories selected",
                        { select(BackupPage.Categories) }, enabled = !busy)
                    PanelRow(null, "Password protection", if (uiState.usePassword) "On" else "Off",
                        divider = true, leading = { Icon(Icons.Default.Lock, null, Modifier.size(30.dp), tint = panels.soft) }) {
                        Switch(uiState.usePassword, viewModel::toggleUsePassword,
                            Modifier.semantics { contentDescription = "Password protection" }, enabled = !busy)
                    }
                    if (uiState.usePassword) Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        PasswordField(uiState.password, viewModel::setPassword, "Password", "Enter password")
                        val mismatch = uiState.confirmPassword.isNotEmpty() && uiState.password != uiState.confirmPassword
                        PasswordField(uiState.confirmPassword, viewModel::setConfirmPassword,
                            "Confirm password", "Re-enter password", mismatch, if (mismatch) "Passwords don’t match" else null)
                    }
                }
                PanelTitle("Before you save")
                Text("Flows may include typed text and screenshots. Keep the file private. Models, AI keys, device pairings and permissions stay on this device.",
                    color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(22.dp))
                PanelButton("Save backup", {
                    val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                    exportLauncher.launch("autonion_backup_$timestamp.atnbak")
                }, Modifier.fillMaxWidth(), Icons.Default.Save, viewModel.canExport())
            } else {
                AppPanel(tinted = true) {
                    Box {
                        ContourWave(Modifier.fillMaxWidth().height(70.dp))
                        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            HomeIcon(HomeGlyph.Folder, Modifier.size(48.dp))
                            Text("Restore from a file", Modifier.padding(vertical = 10.dp), color = panels.ink,
                                fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            Text("Choose an .atnbak file. Protected files will ask for your password.", color = panels.sub,
                                textAlign = TextAlign.Center, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
                PanelTitle("What happens next")
                val notes = listOf(
                    "Existing items stay" to "Matching items are skipped. Your current presets and chats are kept.",
                    "Rules can resume" to "Imported rules keep their enabled state and can run if permissions allow.",
                    "Images may be missing" to "You can edit older presets that have no saved images."
                )
                notes.forEachIndexed { index, (title, description) ->
                    PanelRow(null, title, description, leading = {
                        Text((index + 1).toString(), color = panels.soft, fontWeight = FontWeight.Bold)
                    })
                }
                Spacer(Modifier.height(16.dp))
                PanelButton("Choose backup file", { importLauncher.launch(arrayOf("*/*")) },
                    Modifier.fillMaxWidth(), Icons.Default.CreateNewFolder, !busy)
            }
            if (busy) {
                LinearProgressIndicator(progress = { uiState.progress / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                Text(if (uiState.isExporting) "Saving backup…" else "Restoring backup…", color = panels.sub)
            }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.BottomCenter) {
            SnackbarHost(snackbarHostState)
        }
    }

    if (uiState.importNeedsPassword) {
        ImportPasswordDialog(
            password = uiState.importPassword,
            onPasswordChange = viewModel::setImportPassword,
            onConfirm = viewModel::submitImportPassword,
            onDismiss = viewModel::cancelImportPassword,
            errorMessage = uiState.errorMessage
        )
    }
}

private data class BackupOption(val name: String, val icon: HomeGlyph, val selected: Boolean, val change: (Boolean) -> Unit)

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    isError: Boolean = false,
    errorText: String? = null
) {
    var visible by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = isError,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (visible) "Hide password" else "Show password"
                )
            }
        },
        supportingText = errorText?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)
    )
}

@Composable
private fun ImportPasswordDialog(
    password: String,
    onPasswordChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    errorMessage: String?
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Lock, contentDescription = null) },
        title = { Text("Password Required") },
        text = {
            Column {
                Text(
                    "This backup is password-protected. Enter the password to continue.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(16.dp))
                PasswordField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = "Password",
                    placeholder = "Enter backup password",
                    isError = errorMessage != null,
                    errorText = errorMessage
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = password.isNotBlank()
            ) {
                Text("Unlock & Restore")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

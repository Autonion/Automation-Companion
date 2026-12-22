package com.autonion.automationcompanion.features.screen_understanding_ml.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import com.autonion.automationcompanion.ui.components.HomeGlyph
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.autonion.automationcompanion.features.screen_understanding_ml.core.ScreenUnderstandingService
import com.autonion.automationcompanion.features.screen_understanding_ml.logic.PresetRepository
import com.autonion.automationcompanion.features.screen_understanding_ml.model.AutomationPreset
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ExecutionMode
import com.autonion.automationcompanion.ui.components.PresetPreviewCard
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.material.icons.outlined.Info
import com.autonion.automationcompanion.ui.components.YouTubeTutorials
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.ui.platform.LocalUriHandler
import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import com.autonion.automationcompanion.ui.isTablet
import com.autonion.automationcompanion.ui.rememberWindowWidthSize
import com.autonion.automationcompanion.ui.WindowWidthSize
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.FeatureTipSheet
import kotlinx.coroutines.launch

/**
 * Compose-based route for UI Recognition AI (Screen ML).
 *
 * Replaces the Activity-based PresetDashboardActivity so the companion
 * overlay (Shimeji) stays visible during walkthroughs — the UI remains
 * inside the single-Activity navigation graph rather than stacking
 * a new Activity on top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenMLRoute(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { PresetRepository(context) }

    val presets = remember { mutableStateListOf<AutomationPreset>() }
    var showDialog by remember { mutableStateOf(false) }
    var confirmDeleteFor by remember { mutableStateOf<AutomationPreset?>(null) }
    var detailPreset by remember { mutableStateOf<AutomationPreset?>(null) }

    // ── First-visit Feature Tip ──
    val onboardingPrefs = remember { OnboardingPreferences.getInstance(context) }
    var showTip by remember { mutableStateOf(!onboardingPrefs.hasTipBeenSeen("screen_ml")) }

    if (showTip) {
        FeatureTipSheet(
            title = "UI Recognition AI",
            tips = listOf(
                "Tap **+ Add** to capture and analyze your current screen",
                "The AI identifies **clickable elements** and their coordinates",
                "Create **multi-step presets** that run automatic UI interactions"
            ),
            icon = com.autonion.automationcompanion.ui.components.HomeGlyph.Recognition,
            youtubeLink = YouTubeTutorials.SCREEN_ML,
            onDismiss = { onboardingPrefs.markTipSeen("screen_ml"); showTip = false }
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                presets.clear()
                presets.addAll(repository.getAllPresets())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showDialog) {
        NewAutomationDialog(
            existingPresetNames = presets.map { it.name }.toSet(),
            onDismiss = { showDialog = false },
            onConfirm = { name ->
                showDialog = false
                val intent = Intent(context, SetupFlowActivity::class.java)
                intent.putExtra("presetName", name)
                context.startActivity(intent)
            }
        )
    }

    // Confirm delete dialog for Screen ML presets
    confirmDeleteFor?.let { preset ->
        ConfirmDeletePresetDialog(
            presetName = preset.name,
            onConfirm = {
                repository.deletePreset(preset.id)
                presets.remove(preset)
                // Stop the overlay service if it's running for this preset
                if (ScreenUnderstandingService.instance?.currentPresetId == preset.id) {
                    context.stopService(Intent(context, ScreenUnderstandingService::class.java))
                }
                confirmDeleteFor = null
            },
            onCancel = { confirmDeleteFor = null }
        )
    }

    ScreenMLDashboardContent(
        presets = presets,
        onBack = onBack,
        onAddClick = { showDialog = true },
        onDelete = { preset -> confirmDeleteFor = preset },
        onView = { preset -> detailPreset = preset },
        onPlay = { preset ->
            val intent = Intent(context, SetupFlowActivity::class.java).apply {
                putExtra("ACTION_REQUEST_PERMISSION_PLAY_PRESET", preset.id)
                putExtra("presetName", preset.name)
            }
            context.startActivity(intent)
        },
        onTest = { modelFile ->
            val intent = Intent(context, SetupFlowActivity::class.java).apply {
                putExtra("presetName", "_debug_test")
                putExtra("debugMode", true)
                putExtra("modelFile", modelFile)
            }
            context.startActivity(intent)
        }
    )
    detailPreset?.let { preset ->
        ScreenMlPresetDetailSheet(preset,
            onDismiss = { detailPreset = null },
            onEdit = {
                detailPreset = null
                context.startActivity(Intent(context, CaptureEditorActivity::class.java).putExtra("PRESET_ID", preset.id))
            },
            onRun = {
                detailPreset = null
                context.startActivity(Intent(context, SetupFlowActivity::class.java).apply {
                    putExtra("ACTION_REQUEST_PERMISSION_PLAY_PRESET", preset.id)
                    putExtra("presetName", preset.name)
                })
            },
            onDelete = { detailPreset = null; confirmDeleteFor = preset }
        )
    }
}

// ─── Dashboard Content ──────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenMLDashboardContent(
    presets: List<AutomationPreset>,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onDelete: (AutomationPreset) -> Unit,
    onPlay: (AutomationPreset) -> Unit,
    onView: (AutomationPreset) -> Unit,
    onTest: (String) -> Unit = {}
) {
    val uriHandler = LocalUriHandler.current
    val fabScale = remember { Animatable(0f) }
    val startWalkthrough = LocalStartWalkthrough.current
    val tablet = isTablet()
    val windowWidthSize = rememberWindowWidthSize()
    LaunchedEffect(Unit) {
        fabScale.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
    }

    val horizontalPad = when (windowWidthSize) {
        WindowWidthSize.Expanded -> 32.dp
        WindowWidthSize.Medium -> 24.dp
        else -> 16.dp
    }

    AuroraBackground {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("UI Recognition AI", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    actions = {
                        IconButton(onClick = { uriHandler.openUri(YouTubeTutorials.SCREEN_ML) }) {
                            Icon(Icons.Default.PlayCircle, contentDescription = "Watch Video Tutorial", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(onClick = { startWalkthrough("screen_ml") }) {
                            Icon(Icons.Outlined.Info, contentDescription = "Take a Walkthrough", tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                )
            },
            floatingActionButton = {
                if (presets.isNotEmpty()) ExtendedFloatingActionButton(
                    onClick = onAddClick,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Add") },
                    modifier = Modifier.scale(fabScale.value),
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            },
            containerColor = Color.Transparent,
            modifier = Modifier.fillMaxSize()
        ) { paddingValues ->
            Box(modifier = Modifier.padding(paddingValues).fillMaxSize()) {
                if (presets.isEmpty()) {
                    FeatureStart(HomeGlyph.Recognition, "Find an element on screen",
                        "Choose text or a control, then decide what to do when it appears.",
                        "Add automation", onAddClick) { uriHandler.openUri(YouTubeTutorials.SCREEN_ML) }
                } else if (tablet) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(start = horizontalPad, top = 12.dp, end = horizontalPad, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        gridItemsIndexed(
                            presets,
                            key = { _, preset -> preset.id }
                        ) { index, preset ->
                            var itemVisible by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                kotlinx.coroutines.delay(index * 50L)
                                itemVisible = true
                            }
                            AnimatedVisibility(
                                visible = itemVisible,
                                enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 4 }
                            ) {
                                AgentPresetItem(
                                    preset = preset,
                                    onView = { onView(preset) },
                                    onDelete = { onDelete(preset) },
                                    onPlay = { onPlay(preset) },
                                    useVerticalLayout = true
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            presets,
                            key = { _, preset -> preset.id }
                        ) { index, preset ->
                            var itemVisible by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                kotlinx.coroutines.delay(index * 50L)
                                itemVisible = true
                            }
                            AnimatedVisibility(
                                visible = itemVisible,
                                enter = fadeIn(tween(300)) + slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 4 }
                            ) {
                                AgentPresetItem(
                                    preset = preset,
                                    onView = { onView(preset) },
                                    onDelete = { onDelete(preset) },
                                    onPlay = { onPlay(preset) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─── Empty State ────────────────────────────────────────



// ─── Preset Card ────────────────────────────────────────

@Composable
private fun AgentPresetItem(
    preset: AutomationPreset,
    onView: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    useVerticalLayout: Boolean = false
) {
    val mode = when (preset.executionMode) {
        ExecutionMode.STRICT -> "Follow a sequence - wait"
        ExecutionMode.FLEXIBLE -> "Follow a sequence - skip"
    }
    PresetPreviewCard(
        name = preset.name,
        summary = "${preset.steps.size} target${if (preset.steps.size != 1) "s" else ""} • $mode",
        captureImagePath = remember(preset.steps) {
            preset.steps.sortedBy { it.orderIndex }.firstNotNullOfOrNull { it.captureImagePath }
        },
        glyph = HomeGlyph.Recognition,
        onClick = onView,
        onRun = onPlay,
        onDelete = onDelete,
        useVerticalLayout = useVerticalLayout
    )
}

// ─── New Automation Dialog ──────────────────────────────

@Composable
private fun NewAutomationDialog(
    existingPresetNames: Set<String> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    val scale = remember { Animatable(0.9f) }
    val alpha = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val trimmedName = name.trim()
    val nameError = when {
        name.isNotEmpty() && trimmedName.isEmpty() -> "Preset name is required"
        trimmedName.isNotEmpty() && existingPresetNames.any { it.equals(trimmedName, ignoreCase = true) } ->
            "A preset with this name already exists"
        else -> null
    }

    LaunchedEffect(Unit) {
        scale.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        alpha.animateTo(1f, tween(220))
    }

    fun dismissThen(callback: () -> Unit) {
        scope.launch {
            scale.animateTo(0.95f, tween(120))
            alpha.animateTo(0f, tween(120))
            callback()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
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
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Preset name") },
                    isError = nameError != null,
                    supportingText = {
                        nameError?.let { Text(it) }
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
                    TextButton(onClick = { dismissThen(onDismiss) }) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            dismissThen {
                                if (trimmedName.isNotEmpty() && nameError == null) onConfirm(trimmedName)
                            }
                        },
                        enabled = trimmedName.isNotEmpty() && nameError == null
                    ) {
                        Text("Create")
                    }
                }
            }
        }
    }
}

// ─── Confirm Delete Dialog ──────────────────────────────

@Composable
private fun ConfirmDeletePresetDialog(
    presetName: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    val scale = remember { Animatable(0.9f) }
    val alpha = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scale.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
        alpha.animateTo(1f, tween(220))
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

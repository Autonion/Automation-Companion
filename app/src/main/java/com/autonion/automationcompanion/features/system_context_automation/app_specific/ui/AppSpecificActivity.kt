package com.autonion.automationcompanion.features.system_context_automation.app_specific.ui

import com.autonion.automationcompanion.features.system_context_automation.shared.SystemSlotController

import android.content.Intent
import android.os.Bundle
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig
import com.autonion.automationcompanion.features.system_context_automation.Trigger
import com.autonion.automationcompanion.features.system_context_automation.SavedRuleCard
import com.autonion.automationcompanion.ui.components.DetailBackground
import com.autonion.automationcompanion.features.system_context_automation.RuleEmpty
import com.autonion.automationcompanion.features.system_context_automation.RuleSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory

class AppSpecificActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setEdgeToEdgeContent {
            com.autonion.automationcompanion.ui.theme.AppTheme {
                AppSpecificSlotsScreen(
                    onBack = { finish() },
                    onAddClicked = { startAppSpecificConfig() },
                    onEditClicked = { slotId -> startAppSpecificConfig(slotId) }
                )
            }
        }
    }

    private fun startAppSpecificConfig(slotId: Long = -1L) {
        val intent = Intent(this, AppSpecificConfigActivity::class.java)
        if (slotId != -1L) {
            intent.putExtra("slotId", slotId)
        }
        startActivity(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSpecificSlotsScreen(
    onBack: () -> Unit,
    onAddClicked: () -> Unit,
    onEditClicked: (Long) -> Unit,
    embedded: Boolean = false
) {
    val context = LocalContext.current
    val dao = remember { AppDatabase.get(context).slotDao() }
    val scope = rememberCoroutineScope()

    val snackbarHostState = remember { SnackbarHostState() }

    val allSlots by dao.getAllFlow().collectAsState(initial = emptyList())
    val slots = allSlots.filter { it.triggerType == "APP" }

    // Accessibility Service State
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isAccessibilityEnabled by remember { mutableStateOf(false) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils.isAccessibilityServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // FAB entrance animation
    val fabScale = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(300)
        fabScale.animateTo(
            1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            )
        )
    }

    val addRule: () -> Unit = {
        if (isAccessibilityEnabled) {
            onAddClicked()
        } else {
            DebugLogger.warning(
                context,
                LogCategory.SYSTEM_CONTEXT,
                "Accessibility Service permission required skipping",
                "App specific automation requires accessibility service",
                "AppSpecificActivity"
            )
            showAccessibilityDisclosure = true
        }
    }
    DetailBackground(embedded) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(Trigger.App.label, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        if (!embedded) IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                if (!embedded) ExtendedFloatingActionButton(
                    onClick = addRule,
                    containerColor = if (isAccessibilityEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (isAccessibilityEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.scale(fabScale.value)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("New Automation", fontWeight = FontWeight.SemiBold)
                }
            },
            containerColor = Color.Transparent
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                if (!isAccessibilityEnabled) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionWarningCard(
                            title = "Accessibility Service Required",
                            description = "App automation requires Accessibility Service to detect app launches.",
                            buttonText = "Enable Service",
                            onClick = { showAccessibilityDisclosure = true }
                        )
                    }
                }

                if (slots.isEmpty()) {
                    RuleEmpty(Trigger.App, embedded, addRule)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 80.dp, top = 8.dp, start = 16.dp, end = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (embedded) item { RuleSummary(Trigger.App, slots.size, addRule) }
                        itemsIndexed(slots, key = { _, slot -> slot.id }) { index, slot ->
                            StaggeredEntry(index = index) {
                                AppSpecificSlotCard(
                                    slot = slot,
                                    onToggleEnabled = { enabled ->
                                        if (enabled && !isAccessibilityEnabled) {
                                            DebugLogger.warning(
                                                context,
                                                LogCategory.SYSTEM_CONTEXT,
                                                "Accessibility Service permission required skipping",
                                                "Cannot enable app automation without accessibility service",
                                                "AppSpecificActivity"
                                            )
                                            showAccessibilityDisclosure = true
                                        } else {
                                            scope.launch { SystemSlotController.setEnabled(context, slot.id, enabled) }
                                        }
                                    },
                                    onEdit = { onEditClicked(slot.id) },
                                    onDelete = {
                                        scope.launch {
                                            val deletedSlot = SystemSlotController.delete(context, slot.id) ?: return@launch

                                            // Log deletion
                                            DebugLogger.info(
                                                context, LogCategory.SYSTEM_CONTEXT,
                                                "App automation deleted",
                                                "Deleted slot ${slot.id}",
                                                "AppSpecificConfig"
                                            )

                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            val result = snackbarHostState.showSnackbar(
                                                message = "Slot deleted",
                                                actionLabel = "Undo",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) {
                                                deletedSlot.let {
                                                    val newId = SystemSlotController.restore(context, it)
                                                    // Log undo
                                                    DebugLogger.success(
                                                        context, LogCategory.SYSTEM_CONTEXT,
                                                        "App automation restored",
                                                        "Restored slot ${slot.id} as $newId",
                                                        "AppSpecificConfig"
                                                    )
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionDisclosureDialog(
            showDialog = showAccessibilityDisclosure,
            onDismiss = { showAccessibilityDisclosure = false },
            onContinue = {
                showAccessibilityDisclosure = false
                com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils.requestAccessibilityPermission(context)
            },
            title = "Accessibility Service Required",
            description = "Autonion uses the Accessibility Service API to detect when specific apps are launched in order to trigger your automations. We do not collect, store, or share any of your personal data.",
            icon = Icons.Rounded.Accessibility
        )
    }
}

// ── Stagger animation wrapper ──

@Composable
private fun StaggeredEntry(index: Int, content: @Composable () -> Unit) {
    val animAlpha = remember { Animatable(0f) }
    val slide = remember { Animatable(40f) }
    val entryDelay = (index * 60L).coerceAtMost(300L)

    LaunchedEffect(Unit) {
        delay(entryDelay)
        launch { animAlpha.animateTo(1f, tween(400, easing = FastOutSlowInEasing)) }
        launch { slide.animateTo(0f, tween(400, easing = FastOutSlowInEasing)) }
    }

    Box(modifier = Modifier.graphicsLayer { alpha = animAlpha.value; translationY = slide.value }) {
        content()
    }
}


@Composable
private fun AppSpecificSlotCard(
    slot: Slot,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val json = remember { kotlinx.serialization.json.Json { ignoreUnknownKeys = true } }
    val config = remember(slot.triggerConfigJson) {
        try {
            slot.triggerConfigJson?.let { json.decodeFromString<TriggerConfig.App>(it) }
        } catch (e: Exception) { null }
    }
    SavedRuleCard(slot, config?.appName ?: config?.packageName ?: "Unknown app",
        if (config?.triggerOn == TriggerConfig.App.TriggerOn.CLOSE) "When the app closes" else "When the app opens",
        onToggleEnabled, onEdit, onDelete)
}

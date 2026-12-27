package com.autonion.automationcompanion.features.system_context_automation.battery.ui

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

class BatterySlotsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setEdgeToEdgeContent {
            com.autonion.automationcompanion.ui.theme.AppTheme {
                BatterySlotsScreen(
                    onBack = { finish() },
                    onAddClicked = { startBatteryConfig() },
                    onEditClicked = { slotId -> startBatteryConfig(slotId) }
                )
            }
        }
    }

    private fun startBatteryConfig(slotId: Long = -1L) {
        val intent = Intent(this, BatteryConfigActivity::class.java)
        if (slotId != -1L) {
            intent.putExtra("slotId", slotId)
        }
        startActivity(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatterySlotsScreen(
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
    val slots = allSlots.filter { it.triggerType == "BATTERY" }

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

    val addRule: () -> Unit = onAddClicked
    DetailBackground(embedded) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(Trigger.Power.label, fontWeight = FontWeight.Bold) },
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
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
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
                if (slots.isEmpty()) {
                    RuleEmpty(Trigger.Power, embedded, addRule)
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 80.dp, top = 8.dp, start = 16.dp, end = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (embedded) item { RuleSummary(Trigger.Power, slots.size, addRule) }
                        itemsIndexed(slots, key = { _, slot -> slot.id }) { index, slot ->
                            StaggeredEntry(index = index) {
                                BatterySlotCard(
                                    slot = slot,
                                    onToggleEnabled = { enabled ->
                                        scope.launch {
                                            SystemSlotController.setEnabled(context, slot.id, enabled)

                                        }
                                    },
                                    onEdit = { onEditClicked(slot.id) },
                                    onDelete = {
                                        scope.launch {
                                            val deletedSlot = SystemSlotController.delete(context, slot.id) ?: return@launch

                                            // Log deletion
                                            com.autonion.automationcompanion.features.automation_debugger.DebugLogger.info(
                                                context, com.autonion.automationcompanion.features.automation_debugger.data.LogCategory.SYSTEM_CONTEXT,
                                                "Battery automation deleted",
                                                "Deleted slot ${slot.id}",
                                                "BatterySlotsScreen"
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
                                                    com.autonion.automationcompanion.features.automation_debugger.DebugLogger.success(
                                                        context, com.autonion.automationcompanion.features.automation_debugger.data.LogCategory.SYSTEM_CONTEXT,
                                                        "Battery automation restored",
                                                        "Restored slot ${slot.id} as $newId",
                                                        "BatterySlotsScreen"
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
    }
}

// ── Stagger animation wrapper ──

@Composable
private fun StaggeredEntry(index: Int, content: @Composable () -> Unit) {
    val animAlpha = remember { Animatable(0f) }
    val slide = remember { Animatable(40f) }
    val delay = (index * 60L).coerceAtMost(300L)

    LaunchedEffect(Unit) {
        delay(delay)
        launch { animAlpha.animateTo(1f, tween(400, easing = FastOutSlowInEasing)) }
        launch { slide.animateTo(0f, tween(400, easing = FastOutSlowInEasing)) }
    }

    Box(modifier = Modifier.graphicsLayer { alpha = animAlpha.value; translationY = slide.value }) {
        content()
    }
}


@Composable
private fun BatterySlotCard(
    slot: Slot,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val json = remember { kotlinx.serialization.json.Json { ignoreUnknownKeys = true } }
    val config = remember(slot.triggerConfigJson) {
        try {
            slot.triggerConfigJson?.let { json.decodeFromString<TriggerConfig.Battery>(it) }
        } catch (e: Exception) { null }
    }
    val threshold = when (config?.thresholdType) {
        TriggerConfig.Battery.ThresholdType.REACHES_OR_BELOW -> "At or below this level"
        TriggerConfig.Battery.ThresholdType.REACHES_OR_ABOVE -> "At or above this level"
        else -> "Unknown threshold"
    }
    SavedRuleCard(slot, config?.let { "Battery " + it.batteryPercentage + "%" } ?: "Battery level",
        threshold, onToggleEnabled, onEdit, onDelete)
}

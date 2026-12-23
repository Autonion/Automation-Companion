package com.autonion.automationcompanion.features.system_context_automation.location

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.ui.components.AccessibilityDisclosureDialog
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.rounded.LocationOn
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
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.LocationAutomationController
import com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionWarningCard
import com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils
import com.autonion.automationcompanion.features.system_context_automation.Trigger
import com.autonion.automationcompanion.features.system_context_automation.SavedRuleCard
import com.autonion.automationcompanion.ui.components.DetailBackground
import com.autonion.automationcompanion.features.system_context_automation.RuleEmpty
import com.autonion.automationcompanion.features.system_context_automation.RuleSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationSlotsScreen(
    onAddClicked: () -> Unit,
    onEditSlot: (Long) -> Unit,
    onRequestLocationPermission: (() -> Unit) -> Unit,
    onBack: () -> Unit = {},
    embedded: Boolean = false
) {
    val context = LocalContext.current
    val dao = remember { AppDatabase.get(context).slotDao() }
    val scope = rememberCoroutineScope()

    val snackbarHostState = remember { SnackbarHostState() }

    val slots by dao.getSlotsByType("LOCATION").collectAsState(initial = emptyList())
    val unmonitored by LocationAutomationController.unmonitoredSlotIds.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val grouped = slots.sortedByDescending { it.enabled }.groupBy { if (it.enabled) "Enabled" else "Paused" }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isLocationPermissionGranted by remember { mutableStateOf(PermissionUtils.isLocationPermissionGranted(context)) }
    var showLocationDisclosure by remember { mutableStateOf(false) }
    var pendingPermissionAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun setSlotEnabled(slotId: Long, enabled: Boolean) {
        scope.launch {
            try {
                LocationAutomationController.setEnabled(context, slotId, enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbarHostState.showSnackbar("Could not update automation: ${e.message ?: "please retry"}")
            }
        }
    }

    fun refreshMonitoring() {
        val granted = PermissionUtils.isLocationPermissionGranted(context)
        val changed = granted != isLocationPermissionGranted
        isLocationPermissionGranted = granted
        if (refreshing && !changed) return
        refreshing = true
        scope.launch {
            try {
                if (changed) LocationAutomationController.reconcile(context, resetPresence = true)
                else LocationAutomationController.ensureMonitoring(context)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                snackbarHostState.showSnackbar("Could not refresh location monitoring. Try again.")
            } finally {
                refreshing = false
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                refreshMonitoring()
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

    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (PermissionUtils.isAccessibilityServiceEnabled(context)) onAddClicked()
        else Toast.makeText(context, "Accessibility still not enabled", Toast.LENGTH_SHORT).show()
    }
    val addRule: () -> Unit = {
        if (PermissionUtils.isAccessibilityServiceEnabled(context)) onAddClicked()
        else showAccessibilityDisclosure = true
    }
    AccessibilityDisclosureDialog(
        showDialog = showAccessibilityDisclosure,
        purpose = R.string.accessibility_for_location,
        onDismiss = { showAccessibilityDisclosure = false },
        onContinue = {
            showAccessibilityDisclosure = false
            settings.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    )
    DetailBackground(embedded) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(Trigger.Place.label, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        if (!embedded) IconButton(onClick = {
                            if (context is android.app.Activity) context.finish()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (slots.any { it.enabled }) {
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        LocationAutomationController.stopAll(context)
                                        snackbarHostState.showSnackbar("All location automations paused")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        snackbarHostState.showSnackbar("Could not pause all location automations. Try again.")
                                    }
                                }
                            }) { Text("Stop all") }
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
                if (!isLocationPermissionGranted && slots.any { it.enabled }) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        PermissionWarningCard(
                            title = "Location Permission Required",
                            description = "Allow precise location all the time so geofence triggers can run while the app is closed.",
                            buttonText = "Allow",
                            onClick = {
                                showLocationDisclosure = true
                            }
                        )
                    }
                } else if (slots.any { it.enabled && it.id in unmonitored }) {
                    PermissionWarningCard(
                        title = "Some location triggers are inactive",
                        description = "Your rules are saved. Check Location, Google Location Accuracy and Google Play services, then retry.",
                        buttonText = if (refreshing) "Checking…" else "Retry",
                        onClick = { refreshMonitoring() }
                    )
                }

                if (slots.isEmpty()) {
                    RuleEmpty(Trigger.Place, embedded, addRule)
                } else {
                    var globalIndex = 0

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(bottom = 80.dp, top = 8.dp, start = 16.dp, end = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (embedded) item { RuleSummary(Trigger.Place, slots.size, addRule) }
                        grouped.forEach { (section, sectionSlots) ->
                            item {
                                // Staggered section header
                                val idx = globalIndex++
                                StaggeredSlotEntry(index = idx) {
                                    Text(
                                        section,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                                    )
                                }
                            }

                            sectionSlots.forEachIndexed { _, slot ->
                                val idx = globalIndex++
                                item(key = slot.id) {
                                    StaggeredSlotEntry(index = idx) {
                                        SlotCard(
                                            slot = slot,
                                            onToggleEnabled = { enabled ->
                                                if (enabled && !PermissionUtils.isLocationPermissionGranted(context)) {
                                                    pendingPermissionAction = { setSlotEnabled(slot.id, true) }
                                                    showLocationDisclosure = true
                                                } else {
                                                    setSlotEnabled(slot.id, enabled)
                                                }
                                            },
                                            onEdit = { onEditSlot(slot.id) },
                                            onDelete = {
                                                scope.launch {
                                                    try {
                                                        val deletedSlot = LocationAutomationController.delete(context, slot.id)
                                                            ?: return@launch
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        val result = snackbarHostState.showSnackbar(
                                                            message = "Slot deleted",
                                                            actionLabel = "Undo",
                                                            duration = SnackbarDuration.Short
                                                        )
                                                        if (result == SnackbarResult.ActionPerformed) {
                                                            LocationAutomationController.restore(context, deletedSlot)
                                                        }
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (e: Exception) {
                                                        snackbarHostState.showSnackbar("Could not complete change: ${e.message ?: "please retry"}")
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
        
        com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionDisclosureDialog(
            showDialog = showLocationDisclosure,
            onDismiss = {
                showLocationDisclosure = false
                pendingPermissionAction = null
            },
            onContinue = {
                showLocationDisclosure = false
                val action = pendingPermissionAction
                pendingPermissionAction = null
                onRequestLocationPermission {
                    refreshMonitoring()
                    if (isLocationPermissionGranted) action?.invoke()
                }
            },
            title = "Location Permission Required",
            description = LOCATION_DISCLOSURE,
            icon = Icons.Rounded.LocationOn
        )
    }
}

/**
 * Staggered entrance animation for list items — fade in + slide up.
 */
@Composable
private fun StaggeredSlotEntry(
    index: Int,
    content: @Composable () -> Unit
) {
    val animAlpha = remember { Animatable(0f) }
    val slide = remember { Animatable(40f) }
    val staggerMs = 60L
    val maxStaggerDelay = 300L
    val delay = (index * staggerMs).coerceAtMost(maxStaggerDelay)

    LaunchedEffect(Unit) {
        delay(delay)
        launch {
            animAlpha.animateTo(1f, tween(400, easing = FastOutSlowInEasing))
        }
        launch {
            slide.animateTo(0f, tween(400, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier = Modifier.graphicsLayer {
            alpha = animAlpha.value
            translationY = slide.value
        }
    ) {
        content()
    }
}

@Composable
private fun SlotCard(
    slot: Slot,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    SavedRuleCard(slot, "Location · " + (slot.radiusMeters?.toInt() ?: 0) + " m",
        formatTime(slot.startMillis) + " – " + formatTime(slot.endMillis), onToggleEnabled, onEdit, onDelete)
}

private fun formatTime(millis: Long?): String {
    if (millis == null) return "--:--"
    val cal = Calendar.getInstance().apply { timeInMillis = millis }
    return "%02d:%02d".format(
        cal.get(Calendar.HOUR_OF_DAY),
        cal.get(Calendar.MINUTE)
    )
}

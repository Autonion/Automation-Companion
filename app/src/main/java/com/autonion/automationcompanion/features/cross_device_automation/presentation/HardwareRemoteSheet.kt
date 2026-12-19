package com.autonion.automationcompanion.features.cross_device_automation.presentation

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autonion.automationcompanion.features.cross_device_automation.engine.DesktopAction
import com.autonion.automationcompanion.features.cross_device_automation.engine.GestureType
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HardwareRemoteSheet(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val isActive by HardwareButtonMapper.isActive.collectAsState()
    val isStarting by HardwareButtonMapper.isStarting.collectAsState()
    val lastStopReason by HardwareButtonMapper.lastStopReason.collectAsState()

    var screenOff by remember { mutableStateOf(HardwareButtonMapper.screenOffEnabled(context)) }
    var showDropdownFor by remember { mutableStateOf<Pair<Int, GestureType>?>(null) }
    
    // Default or existing mappings
    val mappings = remember { mutableStateMapOf<Pair<Int, GestureType>, DesktopAction>() }

    LaunchedEffect(Unit) {
        mappings.putAll(HardwareButtonMapper.currentMappings)
        if (mappings.isEmpty()) {
            mappings.putAll(HardwareButtonMapper.loadMappings(context))
        }
    }

    val availableKeys = listOf("Enter", "Space", "Up Arrow", "Down Arrow", "Left Arrow", "Right Arrow", "Escape", "Backspace")
    val scrollState = rememberScrollState()

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.SettingsRemote,
                        contentDescription = "Hardware Remote",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "Hardware Remote",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(onClick = onDismissRequest) {
                    Icon(Icons.Default.Close, "Close")
                }
            }

            Text(
                text = "Map your volume buttons to keyboard shortcuts on connected desktops.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Volume Up Mappings
            Text("Volume Up", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            MappingRow("Single Tap", KeyEvent.KEYCODE_VOLUME_UP, GestureType.SINGLE_TAP, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }
            MappingRow("Double Tap", KeyEvent.KEYCODE_VOLUME_UP, GestureType.DOUBLE_TAP, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }
            MappingRow("Long Press", KeyEvent.KEYCODE_VOLUME_UP, GestureType.LONG_PRESS, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }

            Spacer(modifier = Modifier.height(8.dp))

            // Volume Down Mappings
            Text("Volume Down", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
            MappingRow("Single Tap", KeyEvent.KEYCODE_VOLUME_DOWN, GestureType.SINGLE_TAP, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }
            MappingRow("Double Tap", KeyEvent.KEYCODE_VOLUME_DOWN, GestureType.DOUBLE_TAP, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }
            MappingRow("Long Press", KeyEvent.KEYCODE_VOLUME_DOWN, GestureType.LONG_PRESS, mappings, enabled = !isActive && !isStarting) { showDropdownFor = it }

            val hasSingleTap = mappings.keys.any { it.second == GestureType.SINGLE_TAP }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Screen-off controls", modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    Switch(
                        checked = hasSingleTap && screenOff,
                        enabled = hasSingleTap && !isStarting && !isActive,
                        onCheckedChange = { screenOff = it }
                    )
                }
                Text(
                    when {
                        !hasSingleTap -> "Map a single tap to use the remote with the screen off."
                        screenOff -> "Start Remote plays silent audio until Stop or disconnect. With the screen off, media volume changes can trigger single taps, including changes from other apps."
                        else -> "Use volume buttons while the screen is on. Silent audio stays off."
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            lastStopReason?.let { reason ->
                Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Button(
                enabled = isActive || isStarting || mappings.isNotEmpty(),
                onClick = {
                    if (isActive || isStarting) {
                        HardwareButtonMapper.deactivate()
                    } else {
                        HardwareButtonMapper.activate(context, mappings.toMap(), screenOff)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            ) {
                Text(
                    text = if (isActive) "Stop Remote" else if (isStarting) "Cancel" else "Start Remote",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (hasSingleTap && screenOff && !isStarting && !isActive) {
                ScreenOffBatteryHelp()
            }
        }

        // Dropdown Menu
        if (showDropdownFor != null) {
            DropdownMenu(
                expanded = true,
                onDismissRequest = { showDropdownFor = null }
            ) {
                DropdownMenuItem(
                    text = { Text("None") },
                    onClick = {
                        mappings.remove(showDropdownFor!!)
                        showDropdownFor = null
                    }
                )
                availableKeys.forEach { key ->
                    DropdownMenuItem(
                        text = { Text("Send $key Key") },
                        onClick = {
                            mappings[showDropdownFor!!] = DesktopAction.SendKey(key)
                            showDropdownFor = null
                        }
                    )
                }
            }
        }
    }
}

internal val isRealme get() = Build.BRAND.equals("realme", ignoreCase = true)
internal const val REALME_BATTERY_HELP =
    "Realme’s Smart mode can pause Autonion while locked. For screen-off use, check Battery usage → Allow background activity in this profile. This may use more battery."

@Composable
private fun ScreenOffBatteryHelp() {
    val context = LocalContext.current
    var showHelp by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val power = context.getSystemService(PowerManager::class.java)
        val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
        showHelp = restricted || !power.isIgnoringBatteryOptimizations(context.packageName)
    }
    // Android's allowlist does not tell us which per-profile mode Realme has selected.
    if (!showHelp && !isRealme) return

    Column {
        Text(
            if (isRealme) REALME_BATTERY_HELP
            else "If the remote disconnects while locked, check Autonion’s battery settings. Allowing background activity can use more battery.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = {
            try {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(context, "Open Settings → Apps → Autonion → Battery.", Toast.LENGTH_LONG).show()
            }
        }) {
            if (isRealme) Text("Check Realme battery settings", color = MaterialTheme.colorScheme.error)
            else Text("Open app settings")
        }
    }
}

@Composable
fun MappingRow(
    label: String,
    keyCode: Int,
    gesture: GestureType,
    mappings: MutableMap<Pair<Int, GestureType>, DesktopAction>,
    enabled: Boolean,
    onSelectClicked: (Pair<Int, GestureType>) -> Unit
) {
    val currentMapping = mappings[Pair(keyCode, gesture)]
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onSelectClicked(Pair(keyCode, gesture)) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (currentMapping is DesktopAction.SendKey) "Send ${currentMapping.keyName}" else "None",
                style = MaterialTheme.typography.bodyMedium,
                color = if (currentMapping != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            if (enabled) Icon(Icons.Default.ArrowDropDown, contentDescription = "Select", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.saveable.rememberSaveable
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.core.tutorials.Tutorial
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

private val mappingSaver = listSaver<androidx.compose.runtime.snapshots.SnapshotStateMap<Pair<Int, GestureType>, DesktopAction>, String>(
    save = { map ->
        map.map { (key, value) -> "${key.first}|${key.second.name}|${(value as DesktopAction.SendKey).keyName}" }
    },
    restore = { rows ->
        mutableStateMapOf<Pair<Int, GestureType>, DesktopAction>().apply {
            rows.forEach { row ->
                val (code, gesture, key) = row.split('|', limit = 3)
                this[code.toInt() to GestureType.valueOf(gesture)] = DesktopAction.SendKey(key)
            }
        }
    }
)

@Composable
fun HardwareRemoteSheet(
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val isActive by HardwareButtonMapper.isActive.collectAsState()
    val isStarting by HardwareButtonMapper.isStarting.collectAsState()
    val lastStopReason by HardwareButtonMapper.lastStopReason.collectAsState()

    var screenOff by rememberSaveable { mutableStateOf(HardwareButtonMapper.screenOffEnabled(context)) }

    
    // Default or existing mappings
    val mappings = rememberSaveable(saver = mappingSaver) {
        mutableStateMapOf<Pair<Int, GestureType>, DesktopAction>().apply {
            putAll(HardwareButtonMapper.currentMappings.ifEmpty { HardwareButtonMapper.loadMappings(context) })
        }
    }

    val availableKeys = listOf("Enter", "Space", "Up Arrow", "Down Arrow", "Left Arrow", "Right Arrow", "Escape", "Backspace")
    val scrollState = rememberScrollState()
    WorkspaceSheet(onDismissRequest) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WorkspaceIcon(WorkspaceGlyph.Remote, Modifier.size(28.dp))
                Text("Hardware Remote", Modifier.weight(1f).padding(start = 10.dp), color = panels.ink,
                    fontSize = 21.sp, fontWeight = FontWeight.Bold)
                TutorialIcon(Tutorial.HARDWARE_REMOTE, panels.ink)
                IconButton(onDismissRequest) { Icon(Icons.Default.Close, "Close", tint = panels.ink) }
            }
            val hasSingleTap = mappings.keys.any { it.second == GestureType.SINGLE_TAP }
            Column(Modifier.weight(1f, fill = false).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Use your phone’s volume buttons as keyboard shortcuts on connected desktops.",
                    color = panels.sub, style = MaterialTheme.typography.bodyMedium)
                AppPanel {
                    for ((code, title) in listOf(KeyEvent.KEYCODE_VOLUME_UP to "Volume up", KeyEvent.KEYCODE_VOLUME_DOWN to "Volume down")) {
                        var expanded by rememberSaveable(code) { mutableStateOf(false) }
                        val single = mappings[code to GestureType.SINGLE_TAP] as? DesktopAction.SendKey
                        PanelRow(null, title, single?.keyName ?: "Choose a shortcut",
                            { expanded = !expanded }, divider = code == KeyEvent.KEYCODE_VOLUME_DOWN,
                            leading = { WorkspaceIcon(WorkspaceGlyph.Tap) },
                            trailing = { Icon(Icons.Default.ArrowDropDown, null, tint = panels.sub) })
                        if (expanded) {
                            for ((gesture, label) in listOf(GestureType.SINGLE_TAP to "Single tap",
                                    GestureType.DOUBLE_TAP to "Double tap", GestureType.LONG_PRESS to "Long press")) {
                                val binding = code to gesture
                                var open by remember { mutableStateOf(false) }
                                Box {
                                    MappingRow(label, code, gesture, mappings, !isActive && !isStarting) { open = true }
                                    DropdownMenu(open, { open = false }) {
                                        DropdownMenuItem({ Text("None") }, { mappings.remove(binding); open = false })
                                        for (key in availableKeys) DropdownMenuItem({ Text(key) }, {
                                            mappings[binding] = DesktopAction.SendKey(key)
                                            open = false
                                        })
                                    }
                                }
                            }
                        }
                    }
                }
                AppPanel {
                    PanelRow(null, "Screen-off controls", "Use buttons while locked",
                        leading = { WorkspaceIcon(WorkspaceGlyph.Moon) }, trailing = {
                            Switch(hasSingleTap && screenOff, { screenOff = it },
                                enabled = hasSingleTap && !isStarting && !isActive)
                        })
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                            Text(
                                when {
                                    !hasSingleTap -> "Map a single tap to use the remote with the screen off."
                                    screenOff -> "Start Remote plays silent audio until Stop or disconnect. With the screen off, media volume changes can trigger single taps, including changes from other apps."
                                    else -> "Use volume buttons while the screen is on. Silent audio stays off."
                                },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        if (hasSingleTap && screenOff && !isStarting && !isActive) ScreenOffBatteryHelp()
                    }
                }
                lastStopReason?.let { reason ->
                    Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
            if (isActive || isStarting) {
                Button(onClick = { HardwareButtonMapper.deactivate() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(if (isActive) "Stop Remote" else "Cancel", fontWeight = FontWeight.Bold)
                }
            } else {
                PanelButton("Start Remote", {
                    HardwareButtonMapper.activate(context, mappings.toMap(), screenOff)
                }, Modifier.fillMaxWidth(), Icons.Default.PlayArrow, enabled = mappings.isNotEmpty())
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
        Text(text = label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (currentMapping is DesktopAction.SendKey) "Send ${currentMapping.keyName}" else "None",
                style = MaterialTheme.typography.bodyMedium,
                color = if (currentMapping != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            )
            if (enabled) Icon(Icons.Default.ArrowDropDown, contentDescription = "Select", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

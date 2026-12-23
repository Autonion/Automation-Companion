package com.autonion.automationcompanion.features.cross_device_automation.presentation

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import com.autonion.automationcompanion.features.cross_device_automation.domain.ConnectionState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.*
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.ui.components.*
import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.AgentVersion
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan

// ─── Colors ───────────────────────────────────────────────────
private const val AGENT_RELEASES = "https://github.com/Autonion/Autonion-Agent/releases"
private const val DISMISSED_AGENT_VERSION = "dismissed_agent_version"
private val OfflineRed = Color(0xFFCA424F)

@Composable
fun DeviceManagementScreen(
    onAccessibilityNeeded: () -> Unit = {},
    onRemote: () -> Unit = {},
    onTab: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val manager = CrossDeviceAutomationManager.getInstance(context)
    val viewModel = viewModel { DeviceManagementViewModel(manager) }
    val devices by viewModel.devices.collectAsState()
    val isEnabled by viewModel.isFeatureEnabled.collectAsState()
    val scoped = DesktopLan.scoped(context)
    val tips = remember(context) { context.getSharedPreferences("cross_device_prefs", Context.MODE_PRIVATE) }
    var showBatteryTip by rememberSaveable { mutableStateOf(false) }
    var batteryHelp by remember(context) { mutableStateOf(needsBackgroundHelp(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryHelp = needsBackgroundHelp(context)
    }
    fun dismissBatteryTip() {
        showBatteryTip = false
        tips.edit().putBoolean(BATTERY_TIP_SEEN, true).apply()
    }
    val discoveryMessage by manager.discoveryMessage.collectAsState()
    var editAddress by rememberSaveable { mutableStateOf<String?>(null) }
    if (isEnabled) devices.firstOrNull { it.id == editAddress && it.isPaired && !it.isConnected }?.let { device ->
        DesktopAddressDialog(device, onDismiss = { editAddress = null }) { ip, port ->
            manager.networkingManager.useAddress(device.id, ip, port)
            editAddress = null
        }
    }
    val connected = devices.any { it.isSelected && it.isConnected }
    val activePairingDevice by viewModel.activePairingDevice.collectAsState()
    val pairingError by viewModel.pairingError.collectAsState()
    val remoteActive by HardwareButtonMapper.isActive.collectAsState()
    val warning by viewModel.compatibilityWarning.collectAsState()
    val versions by manager.agentVersions.collectAsState()
    val latest = currentTutorialCatalog().agentLatest
    val clipboard by viewModel.isClipboardSyncEnabled.collectAsState()
    val accessible by com.autonion.automationcompanion.AccessibilityRouter.isConnected.collectAsState()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = devices.firstOrNull { it.id == selectedId && isEnabled }
    var unpair by rememberSaveable { mutableStateOf<String?>(null) }
    val ok = if (isSystemInDarkTheme()) Color(0xFF8BDFC6) else Color(0xFF1E7664)
    LaunchedEffect(isEnabled) {
        if (!isEnabled) selectedId = null
    }
    devices.find { it.id == unpair }?.let { device ->
        UnpairDeviceWarningDialog(device, { viewModel.unpairDevice(device.id); unpair = null; selectedId = null }, { unpair = null })
    }
    if (activePairingDevice != null) {
        PairingBottomSheet(
            device = activePairingDevice!!,
            errorMessage = pairingError,
            onDismiss = viewModel::dismissPairing,
            onSubmitPin = { pin ->
                viewModel.submitPairingPin(activePairingDevice!!.id, pin)
            }
        )
    }
    val remote: @Composable () -> Unit = {
        RemoteControls(remoteActive, connected, onRemote) { HardwareButtonMapper.deactivate() }
    }
    val settings: @Composable () -> Unit = {
        if (isEnabled) {
            PanelTitle("Connection settings")
            AppPanel {
                PanelRow(null, "Sync clipboard", when {
                    !clipboard -> "Share copied text and images with your desktop"
                    !accessible -> "Tap to enable Accessibility"
                    !devices.any { it.isConnected && !it.isServiceOnly } -> "Waiting for a desktop"
                    else -> "On · Sharing with your desktop"
                },
                    onClick = if (clipboard && !accessible) onAccessibilityNeeded else null,
                    leading = { WorkspaceIcon(WorkspaceGlyph.Clipboard) }, trailing = {
                        Switch(clipboard, {
                            if (it && !accessible) onAccessibilityNeeded()
                            else viewModel.toggleClipboardSync(it)
                        }, Modifier.semantics { contentDescription = "Sync clipboard" })
                    })
                PanelRow(null, "Background activity", when {
                    isRealme -> REALME_BATTERY_HELP
                    batteryHelp -> "Review battery settings if sync pauses while your screen is off."
                    else -> "Battery optimization is off for Autonion."
                }, onClick = { openBackgroundSettings(context) }, divider = true,
                    leading = { WorkspaceIcon(WorkspaceGlyph.Power) })
            }
        }
    }
    val details: @Composable (Device) -> Unit = { device ->
        PanelHeader(device.name, { selectedId = null })
        AppPanel {
            PanelRow(null, device.statusLabel(), device.ipAddress, leading = { WorkspaceIcon(WorkspaceGlyph.Computer) },
                trailing = {
                    Switch(device.isSelected, { viewModel.toggleDeviceSelection(device.id) },
                        Modifier.semantics { contentDescription = "Connect to ${device.name}" })
                })
            if (device.canEditAddress()) PanelRow(null, "Reconnect by IP address", onClick = { editAddress = device.id },
                divider = true, leading = { WorkspaceIcon(WorkspaceGlyph.Link) })
            if (device.isConnected) {
                if (!device.isServiceOnly) PanelRow(null, "Desktop rules", onClick = { onTab(1) },
                    divider = true, leading = { WorkspaceIcon(WorkspaceGlyph.Rules) })
                PanelRow(null, if (device.isServiceOnly) "Unlock flows" else "Desktop flows", onClick = { onTab(2) },
                    divider = true, leading = { WorkspaceIcon(WorkspaceGlyph.Flows) })
            }
            if (device.isPaired) TextButton({ unpair = device.id }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Unpair device", color = MaterialTheme.colorScheme.error)
            }
        }
        remote()
    }
    BackHandler(selected != null) { selectedId = null }
    Workspace(Modifier.fillMaxSize().padding(top = 12.dp, bottom = 6.dp)) { size ->
        val book = size.first != null && !size.tabletop
        val overview: @Composable () -> Unit = {
            AppPanel(if (book) Modifier.heightIn(min = 160.dp) else Modifier, tinted = true) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Cross-Device Sync", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = panels.ink)
                    Switch(isEnabled, { enabled ->
                        viewModel.toggleFeature(enabled)
                        showBatteryTip = enabled && batteryHelp && !tips.getBoolean(BATTERY_TIP_SEEN, false)
                    },
                        Modifier.semantics { contentDescription = "Cross-Device Sync" })
                }
                Box {
                    ContourWave(Modifier.align(Alignment.CenterEnd).fillMaxWidth(.67f).height(84.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(when {
                                !isEnabled -> "Off"
                                connected -> "Connected"
                                scoped && devices.none { it.isSelected && DesktopLan.canConnect(context, it) } -> "Choose a desktop"
                                devices.any { it.isSelected } -> "Reconnecting…"
                                else -> "Looking for devices…"
                            }, color = if (isEnabled && connected) ok else panels.ink,
                                fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            val names = devices.filter { it.isSelected && it.isConnected }.joinToString { it.name }
                            Text(if (isEnabled && names.isNotEmpty()) names else "Link your phone and PC",
                                color = panels.sub, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        DesktopArt(if (size.tabletop || size.height < 360.dp) Modifier.width(112.dp)
                            else Modifier.fillMaxWidth(.40f))
                    }
                }
            }
            if (isEnabled) {
                if (showBatteryTip && batteryHelp) {
                    BackgroundActivityTip(::dismissBatteryTip) {
                        dismissBatteryTip()
                        openBackgroundSettings(context)
                    }
                }
                warning?.let { Text(it, Modifier.padding(10.dp), color = MaterialTheme.colorScheme.error) }
                if (activePairingDevice == null && pairingError != null &&
                    devices.any { it.isSelected && !it.isConnected && it.status == DeviceStatus.ONLINE }) {
                    Text(pairingError.orEmpty(), Modifier.padding(10.dp), color = MaterialTheme.colorScheme.error)
                }
                AgentReleaseNotice(devices, versions, latest)
                if (scoped) discoveryMessage?.let { Text(it, Modifier.padding(10.dp), color = panels.sub) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PanelTitle(if (scoped || devices.any { it.isPaired }) "Your desktops" else "Nearby desktops") }
                    if (scoped) TextButton(manager::chooseDesktop) { Text("Choose desktop", color = panels.soft) }
                }
                if (devices.isEmpty()) Text(if (scoped) "Choose the Agent on your local network."
                    else "Scanning for nearby desktops…", color = panels.sub)
                else AppPanel {
                    devices.forEachIndexed { i, device ->
                        key(device.id) {
                            PanelRow(null, device.name, device.statusLabel(), { selectedId = device.id }, divider = i > 0,
                                selected = selectedId == device.id, leading = { WorkspaceIcon(WorkspaceGlyph.Computer) },
                                trailing = {
                                    IconToggleButton(device.isSelected, { viewModel.toggleDeviceSelection(device.id) }) {
                                        Icon(if (device.isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            if (device.isSelected) "Tap to disconnect" else "Tap to connect",
                                            tint = if (device.isSelected) panels.soft else panels.sub)
                                    }
                                })
                            if (device.canEditAddress()) TextButton({ editAddress = device.id }) { Text("Reconnect by IP address") }
                        }
                    }
                }
            }
            if (book && (!isEnabled || devices.isEmpty())) SetupGuide(scoped, includeExtension = false)
            if (!size.split || selected == null && !size.tabletop && !book) remote()
        }
        if (size.split) size.Panes(main = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { overview() }
        }, detail = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (selected != null) details(selected) else {
                    if (book) {
                        RemoteControls(remoteActive, connected, onRemote, book = true) { HardwareButtonMapper.deactivate() }
                    } else if (size.tabletop) remote()
                    settings()
                    if (!isEnabled || devices.isEmpty()) {
                        if (!book) SetupGuide(scoped)
                        else {
                            PanelTitle("Browser rules")
                            AppPanel { ExtensionLink() }
                        }
                    }
                }
            }
        }) else {
            key(selectedId) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    if (selected != null) details(selected) else {
                        overview()
                        settings()
                        if (!isEnabled || devices.isEmpty()) SetupGuide(scoped)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RemoteControls(
    remoteActive: Boolean, connected: Boolean, onRemote: () -> Unit, book: Boolean = false, stop: () -> Unit
) {
    val description = when {
        remoteActive -> "Remote active"
        connected -> "Use your phone’s volume buttons as keyboard shortcuts."
        else -> "Map volume buttons. Connect an unlocked desktop to start."
    }
    if (book) {
        AppPanel(tinted = true) {
            Column(Modifier.fillMaxWidth().heightIn(min = 160.dp)
                .clickable(role = Role.Button, onClick = onRemote).padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WorkspaceIcon(WorkspaceGlyph.Remote, Modifier.size(28.dp))
                    Text("Hardware Remote", color = panels.ink, fontWeight = FontWeight.Bold)
                }
                Text(description, color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp,
                    modifier = Modifier.padding(vertical = 8.dp))
                if (remoteActive) TextButton(stop) { Text("Stop", color = MaterialTheme.colorScheme.error) }
                else Text("Open remote", color = panels.soft, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
        return
    }
    PanelTitle("Desktop controls")
    AppPanel {
        PanelRow(null, "Hardware Remote", description, onRemote, leading = { WorkspaceIcon(WorkspaceGlyph.Remote, Modifier.size(28.dp)) },
            trailing = if (!remoteActive) null else ({
                TextButton(stop) { Text("Stop", color = MaterialTheme.colorScheme.error) }
            }))
    }
}

@Composable
internal fun AgentReleaseNotice(devices: List<Device>, versions: Map<String, AgentVersion>, latest: String?) {
    if (latest == null) return
    val context = LocalContext.current
    val tips = remember(context) { context.getSharedPreferences("cross_device_prefs", Context.MODE_PRIVATE) }
    var dismissed by remember(tips) { mutableStateOf(tips.getString(DISMISSED_AGENT_VERSION, null)) }
    val desktop = devices.firstOrNull { it.isConnected && !it.isServiceOnly &&
        versions[it.id]?.available(latest, dismissed) == true } ?: return
    AppPanel {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Autonion Agent $latest is available", style = MaterialTheme.typography.titleMedium)
            Text("${desktop.name} is running ${versions[desktop.id]?.installed}. Update on your desktop.",
                color = panels.sub, style = MaterialTheme.typography.bodyMedium)
            FlowRow {
                TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AGENT_RELEASES)))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "Open Autonion Agent releases on GitHub from your desktop.", Toast.LENGTH_LONG).show()
                    }
                }) { Text("View release") }
                TextButton(onClick = {
                    tips.edit().putString(DISMISSED_AGENT_VERSION, latest).apply()
                    dismissed = latest
                }) { Text("Dismiss") }
            }
        }
    }
}

private fun Device.canEditAddress() = isPaired && !isConnected && !isServiceOnly && !isPairingRequired && agentId != null

private fun Device.statusLabel(): String = when (connectionState) {
    ConnectionState.CONNECTED ->
        if (isServiceOnly) "Unlock service · Encrypted" else "Connected · Encrypted"
    ConnectionState.CONNECTING -> "Connecting…"
    ConnectionState.AUTHENTICATING -> "Authenticating…"
    ConnectionState.PAIRING -> "PIN Required"
    ConnectionState.RECONNECTING -> "Reconnecting…"
    else -> when {
        status != DeviceStatus.ONLINE -> "Offline"
        !isServiceOnly && tlsFingerprint == null -> "Update Agent to 2.1+"
        else -> "Available"
    }
}

internal const val BATTERY_TIP_SEEN = "background_activity_tip_seen"

private fun needsBackgroundHelp(context: Context): Boolean =
    isRealme || !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) ||
        (Build.VERSION.SDK_INT >= 28 && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted)

private fun openBackgroundSettings(context: Context) {
    val intent = Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Open Settings → Apps → Autonion → Battery.", Toast.LENGTH_LONG).show()
    }
}

@Composable
internal fun BackgroundActivityTip(onSkip: () -> Unit, onReview: () -> Unit) {
    AppPanel(Modifier.padding(top = 12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("Keep sync connected while idle", color = panels.ink, fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp)
            Text(if (isRealme) REALME_BATTERY_HELP else
                "Android may pause sync when your screen is off. If this happens, open Battery in App info and allow background activity. This is optional and may use more battery.",
                Modifier.padding(top = 6.dp), color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onSkip, Modifier.weight(1f)) { Text("Not now", color = panels.sub) }
                TextButton(onReview, Modifier.weight(1.4f)) { Text("Open app info", color = panels.soft) }
            }
        }
    }
}

@Composable
internal fun SetupGuide(scoped: Boolean, includeExtension: Boolean = true) {
    val context = LocalContext.current
    val agentUrl = AGENT_RELEASES
    PanelTitle("Connect your first desktop")
    AppPanel {
        PanelRow(null, "Install the Desktop Agent", "Open it on your PC using the same Wi-Fi network.",
            { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(agentUrl))) },
            leading = { WorkspaceIcon(WorkspaceGlyph.Computer) })
        PanelRow(null, if (scoped) "Choose desktop" else "Select your desktop",
            if (scoped) "Turn on sync and select your PC in Android’s picker." else "Turn on sync and select a nearby PC.",
            divider = true, leading = { WorkspaceIcon(WorkspaceGlyph.Link) })
        if (includeExtension) ExtensionLink(divider = true)
    }
}

@Composable
private fun ExtensionLink(divider: Boolean = false) {
    val context = LocalContext.current
    val extensionUrl = "https://github.com/Autonion/Autonion-Extension/releases"
    PanelRow(null, "Browser extension", "Install on your PC for browser rules.",
        { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(extensionUrl))) },
        divider = divider, leading = { WorkspaceIcon(WorkspaceGlyph.Network) })
}

@Composable
fun UnpairDeviceWarningDialog(
    device: Device,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val textColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val secondaryTextColor = if (isDark) Color.White.copy(alpha = 0.7f) else Color(0xFF1A1C1E).copy(alpha = 0.7f)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFFA726).copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = Color(0xFFFFA726),
                    modifier = Modifier.size(28.dp)
                )
            }
        },
        title = {
            Text(
                text = "Unpair from \"${device.name}\"?",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
                color = textColor
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "This will disconnect this phone and revoke its trusted pairing credentials with your desktop agent.",
                    fontSize = 13.sp,
                    color = secondaryTextColor,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Text("• ", color = Color(0xFFFFA726), fontWeight = FontWeight.Bold)
                    Text("Remote triggers & desktop actions will stop.", fontSize = 12.sp, color = secondaryTextColor)
                }
                Row(verticalAlignment = Alignment.Top) {
                    Text("• ", color = Color(0xFFFFA726), fontWeight = FontWeight.Bold)
                    Text("Clipboard synchronization will be disabled for this PC.", fontSize = 12.sp, color = secondaryTextColor)
                }
                Row(verticalAlignment = Alignment.Top) {
                    Text("• ", color = Color(0xFFFFA726), fontWeight = FontWeight.Bold)
                    Text("Reconnecting will require entering a new 6-digit PIN on your PC.", fontSize = 12.sp, color = secondaryTextColor)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = OfflineRed,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Unpair Device", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Cancel")
            }
        },
        containerColor = if (isDark) Color(0xFF1E2130) else Color.White,
        shape = RoundedCornerShape(20.dp)
    )
}

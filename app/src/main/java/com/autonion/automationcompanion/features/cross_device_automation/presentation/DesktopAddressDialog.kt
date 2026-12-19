package com.autonion.automationcompanion.features.cross_device_automation.presentation

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan

internal class DirectLanPermission(val granted: Boolean, val denied: Boolean, val request: () -> Unit) {
    val label get() = if (granted) "Connect" else if (denied) "App settings" else "Allow and connect"
}

/** Direct IP and standalone LAN servers only. Discovery and paired Ollama use the picker. */
@Composable
internal fun rememberDirectLanPermission(onGranted: () -> Unit): DirectLanPermission {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(DesktopLan.canUseAddress(context)) }
    var denied by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = DesktopLan.canUseAddress(context) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        granted = allowed && DesktopLan.canUseAddress(context)
        denied = !granted
        if (granted) onGranted()
    }
    return DirectLanPermission(granted, denied) {
        when {
            DesktopLan.canUseAddress(context) -> onGranted()
            denied -> context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)))
            else -> request.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
}

@Composable
internal fun DesktopAddressDialog(device: Device, onDismiss: () -> Unit, connect: (String, Int) -> Unit) {
    var ip by rememberSaveable(device.id) { mutableStateOf(device.ipAddress) }
    var port by rememberSaveable(device.id) { mutableStateOf(device.port.toString()) }
    val validIp = DesktopLan.validAddress(ip)
    val validPort = port.toIntOrNull() in 1..65535
    val permission = rememberDirectLanPermission {
        if (validIp && validPort) connect(ip, port.toInt())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reconnect to ${device.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when {
                    permission.granted -> "Enter the local address and secure port shown by your paired Agent."
                    permission.denied -> "Direct connections need local network access. You can still use Choose desktop without this permission."
                    else -> "Use this if Android’s picker can’t find your paired desktop. A direct IP connection needs broader local network access. Autonion checks the saved Agent certificate before connecting."
                })
                OutlinedTextField(value = ip, onValueChange = { ip = it.trim() },
                    label = { Text("Private IPv4 address") }, singleLine = true, isError = ip.isNotEmpty() && !validIp)
                OutlinedTextField(value = port, onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Secure port") }, singleLine = true, isError = !validPort,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = {
            TextButton(enabled = validIp && validPort, onClick = permission.request) {
                Text(permission.label)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

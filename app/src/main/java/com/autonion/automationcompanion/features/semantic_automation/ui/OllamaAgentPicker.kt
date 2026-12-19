package com.autonion.automationcompanion.features.semantic_automation.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.semantic_automation.ml.OllamaEndpoint
import com.autonion.automationcompanion.features.cross_device_automation.presentation.DirectLanPermission
import com.autonion.automationcompanion.features.cross_device_automation.presentation.rememberDirectLanPermission

@Composable
internal fun rememberOllamaLanRequest(input: String, connect: () -> Unit): DirectLanPermission? {
    if (!OllamaEndpoint.isManualLan(input.trim())) return null
    return rememberDirectLanPermission(connect).takeUnless { it.granted }
}

@Composable
internal fun OllamaLanNotice(permission: DirectLanPermission, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(
        if (permission.denied) "Direct local access is off. You can still use a paired Agent."
        else "Connecting to this HTTPS address needs access to the local network. You can also use a paired Agent.",
        style = MaterialTheme.typography.bodySmall, color = color
    )
}

@Composable
internal fun OllamaAgentPicker(
    selected: String,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    onSelect: (String) -> Unit
) {
    val devices by AgentTransport.sessions.collectAsState()
    Text("Autonion Agent", color = textColor, style = MaterialTheme.typography.titleSmall)
    if (selected.startsWith("http://")) {
        Text("Your saved HTTP address is blocked. Choose a paired PC or enter an HTTPS address.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    if (devices.isEmpty() || (OllamaEndpoint.isAgent(selected) && devices.values.none { it.url == selected })) {
        Text("Pair your PC in Cross-Device, start Ollama and turn on Share local AI models in the Agent’s Connect tab.",
            color = textColor, style = MaterialTheme.typography.bodySmall)
    }
    devices.values.forEach { access ->
        OutlinedButton(onClick = { onSelect(access.url) }, modifier = Modifier.fillMaxWidth()) {
            val action = if (selected == access.url) "Refresh" else "Use"
            Text("$action ${OllamaEndpoint.destination(access.url)}", color = textColor)
        }
    }
    Text("Or connect to your own HTTPS server", color = textColor, style = MaterialTheme.typography.bodySmall)
}

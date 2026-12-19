package com.autonion.automationcompanion.features.semantic_automation.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.autonion.automationcompanion.features.semantic_automation.consent.CloudApiConsentManager
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.security.CloudTransport
import kotlinx.coroutines.launch

/** Never send a partially typed key, or send an old key while the user edits an endpoint. */
@Composable
internal fun CloudModelLookup(url: String, key: String, onLoaded: (List<String>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(url, key) { mutableStateOf(false) }
    var error by remember(url, key) { mutableStateOf("") }
    val valid = CloudTransport.allowed(url)
    val current = androidx.compose.runtime.rememberUpdatedState(url to key)
    if (url.isNotBlank() && !valid) {
        Text(CloudTransport.REQUIRE_HTTPS, color = MaterialTheme.colorScheme.error)
    } else if (valid) {
        val host = android.net.Uri.parse(url).host.orEmpty()
        TextButton(enabled = !busy && key.isNotBlank(), onClick = {
            if (!CloudApiConsentManager.hasConsent(context)) {
                error = "Review the cloud notice in Assistant settings first."
                return@TextButton
            }
            busy = true
            error = ""
            scope.launch {
                val models = CloudApiLLMEngine.getInstance(context).getAvailableModels(key.trim(), url).orEmpty()
                if (current.value == (url to key)) {
                    onLoaded(models)
                    if (models.isEmpty()) error = "No models returned. Check the endpoint and API key."
                    busy = false
                }
            }
        }) { Text(if (busy) "Loading models…" else "Load models from $host") }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

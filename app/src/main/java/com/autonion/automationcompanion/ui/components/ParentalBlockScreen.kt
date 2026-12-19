package com.autonion.automationcompanion.ui.components

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.core.age_signals.AgeCheck
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult
import com.autonion.automationcompanion.core.age_signals.AgeSignalState
import com.autonion.automationcompanion.core.age_signals.AgeSignalsRepository
import com.autonion.automationcompanion.features.settings.openPlayStore

@Composable
internal fun ParentalBlockScreen(state: AgeSignalState, repository: AgeSignalsRepository) {
    val activity = LocalActivity.current as? ComponentActivity
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)
        ) {
            Icon(Icons.Default.Lock, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Parental approval needed", style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center)
            Text(
                "Google Play reported that a parent or guardian declined an app change. Ask them to review the change in Google Play, then check again.",
                textAlign = TextAlign.Center
            )
            if (state.result is AgeSignalResult.Unavailable) {
                Text(
                    "Google Play couldn’t update the decision. The previous restriction still applies.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
            Button(onClick = { openPlayStore(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Open Google Play")
            }
            OutlinedButton(
                onClick = { activity?.let { repository.check(it, AgeCheck.RETRY) } },
                enabled = !state.refreshing && activity != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (state.refreshing) "Checking…" else "Check again")
            }
        }
    }
}

package com.autonion.automationcompanion.features.settings

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.autonion.automationcompanion.core.age_signals.AgeCheck
import com.autonion.automationcompanion.core.age_signals.AgeRangeSource
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult.Reason
import com.autonion.automationcompanion.core.age_signals.AgeSignalState
import com.autonion.automationcompanion.core.age_signals.AgeSignalsRepository
import com.autonion.automationcompanion.core.age_signals.ChangeApproval

internal fun openPlayStore(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=${context.packageName}".toUri())
            .setPackage("com.android.vending"))
    } catch (_: RuntimeException) {
        Toast.makeText(context, "Open Google Play on this device to continue.", Toast.LENGTH_LONG).show()
    }
}

/** A verification request comes from Play. It is separate from a parental restriction. */
@Composable
internal fun VerificationNotice(state: AgeSignalState) {
    val context = LocalContext.current
    var dismissed by rememberSaveable { mutableStateOf(false) }
    if (state.result != AgeSignalResult.VerificationRequired || dismissed) return
    AlertDialog(
        onDismissRequest = { dismissed = true },
        title = { Text("Verify your age in Google Play") },
        text = { Text("Google Play needs you to verify your age or set up supervision. Return here after you finish, or check again later in Age & Compliance.") },
        confirmButton = {
            TextButton(onClick = { dismissed = true; openPlayStore(context) }) { Text("Open Google Play") }
        },
        dismissButton = { TextButton(onClick = { dismissed = true }) { Text("Later") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgeComplianceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    val repo = remember(context) { AgeSignalsRepository.getInstance(context) }
    val state by repo.ageSignalState.collectAsState()
    AgeComplianceContent(state, onBack) { reason -> activity?.let { repo.check(it, reason) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgeComplianceContent(state: AgeSignalState, onBack: () -> Unit, check: (AgeCheck) -> Unit) {
    val context = LocalContext.current
    val result = state.result
    val (title, message) = statusText(result)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Age & Compliance") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(message, style = MaterialTheme.typography.bodyMedium)
                    if (state.refreshing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        if (result == AgeSignalResult.VerificationRequired) {
                            Button(onClick = { openPlayStore(context) }) { Text("Open Google Play") }
                        }
                        if (result == AgeSignalResult.Optional || result == AgeSignalResult.NotShared ||
                            (result is AgeSignalResult.Shared && !result.mandatory)
                        ) {
                            Button(onClick = { check(AgeCheck.REQUEST_SHARING) }) {
                                Text("Check sharing with Google Play")
                            }
                        } else {
                            OutlinedButton(onClick = { check(AgeCheck.RETRY) }) { Text("Check again") }
                        }
                    }
                }
            }
            if (result is AgeSignalResult.Shared) {
                DetailCard("Google Play details") {
                    DetailRow(Icons.Default.Info, "Age range", formatAgeRange(result.lower, result.upper))
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    DetailRow(Icons.Default.Lock, "Age information source", when (result.source) {
                        AgeRangeSource.TIER_A -> "Provided to Google"
                        AgeRangeSource.TIER_B -> "Managed by a parent or guardian"
                        AgeRangeSource.TIER_C -> "Assessed by Google"
                        AgeRangeSource.TIER_D -> "Verified by Google"
                        null -> "Not provided"
                    })
                    result.change?.let {
                        HorizontalDivider(Modifier.padding(vertical = 12.dp))
                        DetailRow(Icons.Default.FamilyRestroom, "Parental approval for app changes", when (it) {
                            ChangeApproval.APPROVED -> "Approved"
                            ChangeApproval.PENDING -> "Waiting for approval"
                            ChangeApproval.DECLINED -> "Declined"
                        })
                    }
                }
            }
            DetailCard("How Autonion uses this information") {
                Text(
                    "Google Play decides which sharing rules apply. Autonion uses the result for age-related protections and parental approvals. It doesn’t save age ranges or installation IDs to disk. If a parent declines an app change, Autonion keeps the time of that decision for up to 24 hours in case Play is unavailable.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

internal fun statusText(result: AgeSignalResult): Pair<String, String> = when (result) {
    AgeSignalResult.NotChecked -> "Checking with Google Play" to "Checking which age sharing rules apply."
    AgeSignalResult.Optional -> "Sharing is optional" to
        "You can use Autonion without sharing your age range. If you check sharing, Google Play may ask for permission."
    AgeSignalResult.NotShared -> "Age range not shared" to
        "Google Play hasn’t shared an age range. You can continue using Autonion. Checking again may open a Google Play prompt."
    AgeSignalResult.VerificationRequired -> "Verification required" to
        "Open Google Play to verify your age or set up supervision. Return here to check again."
    is AgeSignalResult.Shared -> "Age sharing active" to
        if (result.mandatory) "Google Play requires age sharing for this account."
        else "Google Play allows optional sharing for this account. You can manage sharing in Google Play."
    is AgeSignalResult.Unavailable -> "Age check unavailable" to when (result.reason) {
        Reason.DEVICE_UNSUPPORTED -> "Google Play doesn’t support age checks on this device."
        Reason.NOT_PLAY_INSTALL -> "Age checks are available for installations managed by Google Play."
        Reason.PLAY_UNAVAILABLE -> "Check that the Play Store is enabled and up to date."
        Reason.SERVICES_UNAVAILABLE -> "Check that Google Play services is enabled and up to date."
        Reason.UPDATE_APP -> "Check for an Autonion update in Google Play."
        Reason.NETWORK -> "Check your internet connection and try again."
        Reason.TEMPORARY -> "Google Play couldn’t complete the check. Try again later."
    }
}

internal fun formatAgeRange(lower: Int?, upper: Int?): String = when {
    lower == null || lower < 0 -> "Not provided"
    upper == null -> "$lower+"
    upper < lower -> "Not provided"
    upper == lower -> "$lower"
    else -> "$lower–$upper"
}

@Composable
private fun DetailCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun DetailRow(
    icon: ImageVector,
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            )
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium
                )
            )
        }
    }
}

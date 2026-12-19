package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.autonion.automationcompanion.AccessibilityRouter

/** One setup sheet only. Never persist an action, a consent decision or the selected host. */
internal class RecorderConsent {
    data class Request(val accessibility: Boolean, val remote: RecorderModel?, val proceed: () -> Unit)

    var pending by mutableStateOf<Request?>(null)
        private set
    private var remoteApproval: RecorderModel? = null
    private var accessApproved = false

    fun request(accessibility: Boolean, model: RecorderModel?, proceed: () -> Unit) {
        if (pending != null) return
        val remote = model?.takeIf { it.endpoint.isNotBlank() && it != remoteApproval }
        val access = accessibility && (!accessApproved || !AccessibilityRouter.isServiceConnected())
        if (access || remote != null) pending = Request(access, remote, proceed)
        else proceed()
    }

    fun decline() { pending = null }

    fun allow(request: Request, openSettings: () -> Unit) {
        if (pending !== request) return
        pending = null
        if (request.accessibility) {
            accessApproved = true
            if (!AccessibilityRouter.isServiceConnected()) {
                // Returning from settings must never start an action automatically.
                openSettings()
                return
            }
            if (request.remote != null) {
                pending = request.copy(accessibility = false)
                return
            }
        } else {
            remoteApproval = request.remote
        }
        request.proceed()
    }
}

@Composable
internal fun RecorderConsentDialog(consent: RecorderConsent, connected: Boolean) {
    val activity = LocalActivity.current ?: return
    val request = consent.pending ?: return
    val remote = request.remote
    val access = request.accessibility
    val message = if (access) {
        "Autonion uses Android Accessibility to find controls in other apps. It reads visible text, labels, positions, roles and IDs. " +
            "It can tap, swipe and enter text when you approve an action or run a saved flow. Drafts and flows can store selected details. " +
            "If you use a remote assistant, it can receive control details containing personal information. " +
            "You can turn off access in Android Settings."
    } else {
        val destination = requireNotNull(remote)
        val host = destination.destination
        "For this recording, ${destination.name} at $host can receive your instructions, corrections, conditions, " +
            "current step and candidate control labels, roles, positions and IDs to suggest steps and matches. " +
            "These can include personal text. Images stay on the phone. You can cancel and record manually."
    }
    AlertDialog(
        onDismissRequest = consent::decline,
        title = { Text(if (access) "Allow Accessibility for recording?" else "Share with this assistant?") },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = {
                consent.allow(request) { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }) { Text(when {
                !access -> "Allow for this recording"
                !connected -> "Continue to Settings"
                else -> "Allow and continue"
            }) }
        },
        dismissButton = { TextButton(onClick = consent::decline) { Text("Cancel") } }
    )
}

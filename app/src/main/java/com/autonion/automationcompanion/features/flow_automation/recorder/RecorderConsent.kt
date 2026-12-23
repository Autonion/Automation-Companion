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
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.ui.components.AccessibilityDisclosureDialog
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode

internal fun RecorderModel.sharingNotice(): String = when (mode) {
    InferenceMode.LOCAL_SLM -> "Your requests and screen matching stay on this device."
    InferenceMode.SERVER_LLM -> if (AssistedRecording.displayCapture)
        "For this recording, $name at $destination can receive your instructions, replies, conditions and step progress. " +
            "Your phone matches controls. Screen labels and images stay on your phone."
    else "For this recording, $name at $destination can receive your instructions, corrections, conditions, " +
        "current step and candidate control labels, roles, positions and IDs to suggest steps and matches. " +
        "These can include personal text. Images stay on the phone."
    InferenceMode.CLOUD_API -> "For this recording, $name at $destination can receive what you type, the step type and recording progress " +
        "to suggest steps and interpret replies. Your phone matches controls. Screen labels, control IDs and images stay on your phone. " +
        "Leave personal details and private messages out of requests."
}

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
    val approve = {
        consent.allow(request) { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }
    if (request.accessibility) {
        AccessibilityDisclosureDialog(
            purpose = if (AssistedRecording.displayCapture) R.string.accessibility_for_recording_display
                else R.string.accessibility_for_recording,
            alreadyConnected = connected,
            onDismiss = consent::decline,
            onContinue = approve
        )
        return
    }
    val message = requireNotNull(request.remote).sharingNotice() + " You can cancel and record manually."
    AlertDialog(
        onDismissRequest = consent::decline,
        title = { Text("Share with this assistant?") },
        text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = approve) { Text("Allow for this recording") }
        },
        dismissButton = { TextButton(onClick = consent::decline) { Text("Cancel") } }
    )
}

// file: EnableLocationActivity.kt
package com.autonion.automationcompanion.features.system_context_automation.location.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.LocationAutomationController
import java.util.concurrent.Executor
import com.autonion.automationcompanion.ui.theme.AppTheme
import com.autonion.automationcompanion.features.system_context_automation.location.engine.accessibility.TileToggleFeature
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils
import com.autonion.automationcompanion.ui.components.AccessibilityDisclosureDialog


class EnableLocationActivity : AppCompatActivity() {

    private lateinit var executor: Executor
    private var showAccessibilityDisclosure by mutableStateOf(false)
    private var loading by mutableStateOf(false)

    // ActivityResult launcher for opening app settings (application details)
    private val openPanelLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            // When user returns, try toggling via accessibility (same logic as before)
            tryAccessibilityToggleOrFinish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = ContextCompat.getMainExecutor(this)

        showAccessibilityDisclosure = savedInstanceState?.getBoolean("reviewAccessibility") == true
        setEdgeToEdgeContent {
            AppTheme {
                EnableLocationScreen(
                    openLocationPanel = { openLocationPanel() },
                    loading = loading
                )
                AccessibilityDisclosureDialog(
                    showDialog = showAccessibilityDisclosure,
                    purpose = R.string.accessibility_for_location_tile,
                    onDismiss = { finish() },
                    onContinue = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        finish()
                    }
                )
            }
        }
        if (savedInstanceState == null) {
            attemptBiometric { success ->
                if (success) tryAccessibilityToggleOrFinish() else openLocationPanel()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("reviewAccessibility", showAccessibilityDisclosure)
        super.onSaveInstanceState(outState)
    }

    private fun attemptBiometric(onResult: (Boolean) -> Unit) {
        val bm = BiometricManager.from(this)
        val canAuth = bm.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
        )

        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onResult(false)
            return
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Authenticate to enable Location")
            .setSubtitle("Authorize this app to enable Location for scheduled automation")
            .setNegativeButtonText("Cancel")
            .build()

        // Because we extend AppCompatActivity (a FragmentActivity), this constructor is available
        val biometricPrompt = BiometricPrompt(
            this,                 // <-- this must be a FragmentActivity (AppCompatActivity is fine)
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onResult(false)
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onResult(true)
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    onResult(false)
                }
            }
        )

        // call authenticate on the instance
        biometricPrompt.authenticate(promptInfo)
    }

    private fun openLocationPanel() {
        val panel = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        openPanelLauncher.launch(panel)
    }

    private fun tryAccessibilityToggleOrFinish() {
        if (!PermissionUtils.isAccessibilityServiceEnabled(this)) {
            showAccessibilityDisclosure = true
            return
        }

        loading = true
        TileToggleFeature.toggleLocation { success ->
            runOnUiThread {
                if (success) {
                    LocationAutomationController.requestReconcile(this)
                    setResult(RESULT_OK)
                } else {
                    setResult(RESULT_CANCELED)
                }
                finish()
            }
        }
    }

}

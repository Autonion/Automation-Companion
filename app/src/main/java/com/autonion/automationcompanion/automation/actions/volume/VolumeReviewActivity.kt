package com.autonion.automationcompanion.automation.actions.volume

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.autonion.automationcompanion.ui.theme.AppTheme
import kotlinx.coroutines.launch

/** A notification tap only opens a review. Applying the listed levels requires another explicit tap. */
class VolumeReviewActivity : ComponentActivity() {
    internal companion object {
        const val LIFETIME_MS = 5 * 60_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val requested = VolumeControl.entries.filter { intent.hasExtra(it.parameter) }
            .associateWith { intent.getIntExtra(it.parameter, -1) }
        val category = intent.getStringExtra("category")
        val created = intent.getLongExtra("created", -1L)
        if (category == null || requested.isEmpty() || created < 0) {
            finish()
            return
        }
        VolumeAutomation.dismissReview(this, created)
        val levels = requested.entries.joinToString("\n") { (control, index) ->
            "${control.label} → ${control.display(index)}"
        }
        fun expired() = SystemClock.elapsedRealtime() - created !in 0L..LIFETIME_MS
        val outdated = "This request expired. Check your current levels in Sound settings."
        setContent {
            AppTheme {
                val scope = rememberCoroutineScope()
                var busy by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf(if (expired()) outdated else null) }
                AlertDialog(
                    onDismissRequest = { if (!busy) finish() },
                    title = { Text("Review volume changes") },
                    text = {
                        Text(result ?: "Android didn’t apply these levels. Apply them now?\n\n$levels\n\n" +
                            "Last check\n${intent.getStringExtra("detail").orEmpty()}")
                    },
                    confirmButton = {
                        if (result == null) {
                            TextButton(enabled = !busy, onClick = {
                                if (expired()) {
                                    result = outdated
                                } else {
                                    busy = true
                                    scope.launch {
                                        val verified = VolumeAutomation.apply(
                                            applicationContext, requested, category, "Volume review", fromReview = true
                                        )
                                        result = if (verified.matches) "Volume updated.\n${verified.detail}"
                                            else "Couldn’t apply every level.\n${verified.detail}"
                                        busy = false
                                    }
                                }
                            }) { Text(if (busy) "Checking…" else "Apply now") }
                        }
                    },
                    dismissButton = {
                        TextButton(enabled = !busy, onClick = { finish() }) {
                            Text(if (result != null) "Close" else "Cancel")
                        }
                    }
                )
            }
        }
    }
}

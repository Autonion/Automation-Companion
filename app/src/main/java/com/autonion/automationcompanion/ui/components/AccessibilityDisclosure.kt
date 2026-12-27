package com.autonion.automationcompanion.ui.components

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.ui.separatingFold
import com.autonion.automationcompanion.ui.theme.AppTheme
import com.autonion.automationcompanion.ui.theme.setEdgeToEdgeContent

/** One service is enabled for the whole app, regardless of which feature requested it. */
@Composable
internal fun AccessibilityDisclosureDialog(
    @StringRes purpose: Int,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
    showDialog: Boolean = true,
    alreadyConnected: Boolean = false
) {
    if (!showDialog) return
    val fold = separatingFold()
    val content: @Composable () -> Unit = {
        val scroll = rememberScrollState()
        val surface = MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp)
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Column(
                    Modifier.weight(1f, fill = false).drawWithContent {
                        drawContent()
                        if (scroll.canScrollForward) {
                            drawRect(Brush.verticalGradient(
                                listOf(Color.Transparent, surface),
                                startY = size.height - 18.dp.toPx(), endY = size.height
                            ))
                        }
                    }.verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(if (purpose == R.string.accessibility_for_recording ||
                            purpose == R.string.accessibility_for_recording_display)
                            R.string.accessibility_recording_title else R.string.accessibility_title),
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge
                    )
                    Text(stringResource(purpose), style = MaterialTheme.typography.bodyMedium)
                    DisclosureHeading(R.string.accessibility_access_heading)
                    Text(stringResource(R.string.accessibility_access_body), style = MaterialTheme.typography.bodyMedium)
                    DisclosureHeading(R.string.accessibility_sharing_heading)
                    Text(stringResource(R.string.accessibility_assistant_body), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.accessibility_desktop_body), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.accessibility_settings_hint), style = MaterialTheme.typography.bodyMedium)
                }
                if (scroll.canScrollForward) {
                    Text(stringResource(R.string.accessibility_more), Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onDismiss, Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                    Button(onContinue, Modifier.weight(1f)) {
                        Text(stringResource(if (alreadyConnected) R.string.accessibility_continue else R.string.accessibility_agree))
                    }
                }
            }
        }
    }
    if (fold == null) {
        Dialog(onDismiss, DialogProperties(dismissOnClickOutside = false), content = content)
    } else {
        FoldDialog(fold, onDismiss, dismissOutside = false, content = content)
    }
}

@Composable
private fun DisclosureHeading(@StringRes label: Int) {
    Text(stringResource(label), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** Notifications have no Compose host. Show the same disclosure before opening Settings. */
internal class AccessibilityDisclosureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setEdgeToEdgeContent {
            AppTheme {
                AccessibilityDisclosureDialog(
                    purpose = R.string.accessibility_for_recovery,
                    onDismiss = { finish() },
                    onContinue = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        finish()
                    }
                )
            }
        }
    }
}

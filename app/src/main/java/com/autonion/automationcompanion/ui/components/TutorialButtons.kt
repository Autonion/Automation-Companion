package com.autonion.automationcompanion.ui.components

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.autonion.automationcompanion.AutomationCompanionApplication
import com.autonion.automationcompanion.core.tutorials.Tutorial
import com.autonion.automationcompanion.core.tutorials.TutorialCatalog
import com.autonion.automationcompanion.core.tutorials.TutorialStatus
import com.autonion.automationcompanion.core.tutorials.TutorialVideo
import com.autonion.automationcompanion.ui.separatingFold

@Composable
internal fun currentTutorialCatalog(): TutorialCatalog {
    val app = LocalContext.current.applicationContext as AutomationCompanionApplication
    return app.tutorials.catalog.collectAsState().value
}

@Composable
private fun videoFor(topic: Tutorial, release: String? = null): TutorialVideo? {
    val catalog = currentTutorialCatalog()
    return if (release == null) catalog[topic] else catalog.overview(release)
}

@Composable
internal fun openTutorialVideo(video: TutorialVideo): () -> Unit {
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    return {
        try {
            uri.openUri(video.url)
        } catch (error: RuntimeException) {
            if (error !is ActivityNotFoundException && error !is IllegalArgumentException && error !is SecurityException) throw error
            Toast.makeText(context, "Couldn’t open YouTube. Check that a browser is available.", Toast.LENGTH_SHORT).show()
        }
    }
}

// Icon-only buttons have no room for a visible version label. Explain older
// interfaces before leaving the app. Current videos still open with one tap.
@Composable
internal fun TutorialIcon(topic: Tutorial, tint: Color, release: String? = null) {
    val video = videoFor(topic, release) ?: return
    val watch = openTutorialVideo(video)
    val earlier = video.status == TutorialStatus.EARLIER
    var showNotice by remember(video) { mutableStateOf(false) }
    val onClick: () -> Unit = { if (earlier) showNotice = true else watch() }
    if (release != null) {
        TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = tint)) {
            Icon(Icons.Default.PlayCircle, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (earlier) "Watch overview · Earlier version" else "Watch overview")
        }
    } else {
        IconButton(onClick = onClick) {
            Icon(Icons.Default.PlayCircle, if (earlier) "Watch tutorial · Earlier version" else "Watch tutorial", tint = tint)
        }
    }
    if (showNotice) EarlierVideoNotice(release, { showNotice = false }, watch)
}

@Composable
private fun EarlierVideoNotice(release: String?, dismiss: () -> Unit, watch: () -> Unit) {
    val fold = separatingFold()
    val content: @Composable () -> Unit = {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                Modifier.widthIn(max = 400.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Earlier version", style = MaterialTheme.typography.headlineSmall)
                Text(
                    if (release != null) "This video covers an earlier release. You can read what changed in $release on this screen."
                    else "This tutorial shows an earlier version of Autonion. Some controls may look different."
                )
                Button(onClick = { dismiss(); watch() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Watch on YouTube")
                }
                TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
    if (fold == null) Dialog(onDismissRequest = dismiss, content = content)
    else FoldDialog(fold, dismiss, dismissOutside = true, content = content)
}

@Composable
internal fun TutorialTextButton(topic: Tutorial, tint: Color) {
    val video = videoFor(topic) ?: return
    TextButton(onClick = openTutorialVideo(video), colors = ButtonDefaults.textButtonColors(contentColor = tint)) {
        Icon(Icons.Default.PlayCircle, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Watch tutorial")
            if (video.status == TutorialStatus.EARLIER) {
                Text("Earlier version · Layout may differ", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun TutorialMenuItem(topic: Tutorial, dismiss: () -> Unit) {
    val video = videoFor(topic) ?: return
    val watch = openTutorialVideo(video)
    val assisted = topic == Tutorial.RECORD_WITH_ASSISTANCE
    DropdownMenuItem(
        text = {
            Column {
                Text(if (assisted) "Assisted recording tutorial" else "Watch video tutorial")
                if (video.status == TutorialStatus.EARLIER) {
                    Text(
                        if (assisted) "Earlier version · Semantic Automation" else "Earlier version · Layout may differ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        onClick = { dismiss(); watch() }
    )
}

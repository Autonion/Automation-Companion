package com.autonion.automationcompanion.features.flow_automation.ui.list

import android.content.pm.PackageManager
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.StartNode
import com.autonion.automationcompanion.features.flow_automation.ui.editor.flowAppLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Existing checkpoints can have a placeholder name. Keep the preview out of the stored graph.
internal fun FlowGraph.draftTitle(appLabel: (String) -> String): String {
    if (name.isNotBlank() && name != "Untitled Flow") return name
    val app = findStartNode()?.appPackageName?.takeIf { it.isNotBlank() }?.let(appLabel)
    val action = when (val node = nodes.firstOrNull { it !is StartNode }) {
        is InputNode -> "Enter text"
        is ScreenMLNode -> when {
            node.recordedMessage != null -> "Message"
            node.recordedSearchQuery != null -> "Search"
            else -> node.label
        }
        else -> node?.label
    }
    return listOfNotNull(app, action).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "New recording" }
}

@Composable
private fun draftTitle(graph: FlowGraph): String {
    val context = LocalContext.current
    return remember(graph, context) { graph.draftTitle(context.packageManager::flowAppLabel) }
}

@Composable
private fun draftDetails(graph: FlowGraph): String {
    val context = LocalContext.current
    val date = remember(graph.updatedAt, context) {
        DateUtils.formatDateTime(context, graph.updatedAt,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
    }
    val count = graph.nodes.size
    return "$count ${if (count == 1) "node" else "nodes"} · $date"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlowDrafts(
    drafts: List<FlowGraph>,
    onResume: (String) -> Unit,
    onDiscard: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val latest = drafts.firstOrNull() ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    var discardId by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = { open = true },
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.22f))
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(shape = RoundedCornerShape(10.dp), color = colors.primary.copy(alpha = 0.13f)) {
                Icon(Icons.Outlined.FolderOpen, null, Modifier.size(40.dp).padding(9.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Drafts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Surface(shape = RoundedCornerShape(8.dp), color = colors.primaryContainer) {
                        Text(drafts.size.toString(), Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                    }
                }
                Text(draftTitle(latest), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.onSurfaceVariant)
        }
    }
    if (!open) return
    ModalBottomSheet(
        onDismissRequest = { open = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Resume a draft", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { open = false }) { Icon(Icons.Default.Close, "Close drafts") }
        }
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp)) {
            items(drafts, key = { it.id }) { graph ->
                DraftRow(graph, onResume = {
                    open = false
                    onResume(graph.id)
                }, onDiscard = { discardId = graph.id })
            }
        }
    }
    drafts.firstOrNull { it.id == discardId }?.let { draft ->
        AlertDialog(
            onDismissRequest = { discardId = null },
            title = { Text("Discard draft?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(draftTitle(draft), fontWeight = FontWeight.SemiBold)
                    Text(draftDetails(draft), style = MaterialTheme.typography.bodySmall)
                    Text("Unsaved changes will be lost. Any saved version will be kept.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    discardId = null
                    onDiscard(draft.id)
                }) { Text("Discard", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { discardId = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun DraftRow(graph: FlowGraph, onResume: () -> Unit, onDiscard: () -> Unit) {
    val title = draftTitle(graph)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Resume draft", onClick = onResume)
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DraftAppIcon(graph.findStartNode()?.appPackageName)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(draftDetails(graph), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDiscard) {
            Icon(Icons.Outlined.Delete, "Discard draft $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DraftAppIcon(pkg: String?) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { 36.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, pkg, pixels, context) {
        value = if (pkg.isNullOrBlank()) null else withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(pkg).toBitmap(pixels, pixels).asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    val bitmap = icon
    if (bitmap != null) Image(bitmap, null, Modifier.size(36.dp))
    else Icon(Icons.Outlined.EditNote, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
}

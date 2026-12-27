package com.autonion.automationcompanion.features.flow_automation.ui.editor.panels

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.autonion.automationcompanion.features.flow_automation.model.FlowNodeType
import com.autonion.automationcompanion.ui.components.*

internal enum class NodeTool(val type: FlowNodeType, val title: String, val hint: String, val glyph: WorkspaceGlyph, val category: String) {
    Start(FlowNodeType.START, "Start", "Entry point", WorkspaceGlyph.Play, ""),
    Gesture(FlowNodeType.GESTURE, "Gesture", "Tap, hold or swipe", WorkspaceGlyph.Tap, "Actions"),
    Launch(FlowNodeType.LAUNCH_APP, "Launch app", "Open an installed app", WorkspaceGlyph.Launch, "Actions"),
    Input(FlowNodeType.INPUT, "Input", "Type text or submit", WorkspaceGlyph.Type, "Actions"),
    Image(FlowNodeType.VISUAL_TRIGGER, "Image Match", "Find a saved image", WorkspaceGlyph.Image, "Detection"),
    Screen(FlowNodeType.SCREEN_ML, "Screen Understanding", "Find an element or text", WorkspaceGlyph.Scan, "Detection"),
    Clipboard(FlowNodeType.CLIPBOARD, "Clipboard", "Read, write or clear", WorkspaceGlyph.Clipboard, "Data"),
    Delay(FlowNodeType.DELAY, "Delay", "Wait before continuing", WorkspaceGlyph.Time, "Logic"),
    Repeat(FlowNodeType.REPEAT, "Repeat", "Loop a set of steps", WorkspaceGlyph.Repeat, "Logic")
}

internal val FlowNodeType.tool get() = NodeTool.entries.first { it.type == this }

@Composable
fun NodePalette(
    onAddNode: (FlowNodeType) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    persistent: Boolean = false
) {
    var query by rememberSaveable { mutableStateOf("") }
    val groups = NodeTool.entries.filter {
        it != NodeTool.Start && "${it.title} ${it.hint} ${it.category}".contains(query.trim(), true)
    }.groupBy { it.category }
    Column(modifier.fillMaxWidth().workspaceSurface(opaque = !persistent).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (persistent) "Nodes" else "Add a node", Modifier.weight(1f).padding(vertical = 8.dp),
                fontSize = 19.sp, fontWeight = FontWeight.Bold, color = panels.ink)
            if (!persistent) IconButton(onDismiss) { Icon(Icons.Default.Close, "Close nodes", tint = panels.ink) }
        }
        WorkspaceSearch(query, "Search nodes") { query = it }
        LazyColumn(Modifier.weight(1f, fill = persistent)) {
            if (groups.isEmpty()) item { Text("No matching nodes", Modifier.padding(14.dp), color = panels.sub) }
            groups.forEach { (name, tools) ->
                item { Text(name, Modifier.padding(top = 14.dp, bottom = 4.dp), fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, color = panels.sub) }
                tools.forEach { tool ->
                    item(key = tool.name) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onAddNode(tool.type) }
                            .padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            WorkspaceIcon(tool.glyph, Modifier.size(26.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(tool.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                    lineHeight = 18.sp, color = panels.ink)
                                if (!persistent) Text(tool.hint, fontSize = 12.sp, lineHeight = 16.sp, color = panels.sub)
                            }
                            Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = panels.sub)
                        }
                    }
                }
            }
        }
    }
}

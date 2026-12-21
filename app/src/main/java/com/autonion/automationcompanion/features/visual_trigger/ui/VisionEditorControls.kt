package com.autonion.automationcompanion.features.visual_trigger.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.autonion.automationcompanion.core.ui.*
import com.autonion.automationcompanion.features.visual_trigger.models.*
import kotlin.math.roundToInt

internal enum class VisionPanel { CROP, ROTATE, SEARCH, SETTINGS, RUN }

@Composable
internal fun VisionRunSettings(
    mode: ExecutionMode, dispatch: TapDispatchMode, hasTap: Boolean, hasRotating: Boolean,
    onMode: (ExecutionMode) -> Unit, onDispatch: (TapDispatchMode) -> Unit,
    keepScreenshot: Boolean?, onKeepScreenshot: (Boolean) -> Unit
) {
    CaptureTitle("Run behavior")
    val detect = mode == ExecutionMode.DETECT_ONLY
    Segments(listOf("React to matches", "Sequence"), if (detect) 0 else 1, listOf("React to matches", "Follow a sequence"),
        disabled = if (hasRotating) 1 else null) {
        if (it == 0) onMode(ExecutionMode.DETECT_ONLY) else if (detect) onMode(ExecutionMode.MANDATORY_SEQUENTIAL)
    }
    if (hasRotating) Text("Rotating targets require React to matches.", style = MaterialTheme.typography.bodySmall)
    if (!detect) {
        Text("Missing target", style = MaterialTheme.typography.titleSmall)
        Segments(listOf("Wait", "Skip"), if (mode == ExecutionMode.MANDATORY_SEQUENTIAL) 0 else 1) {
            onMode(if (it == 0) ExecutionMode.MANDATORY_SEQUENTIAL else ExecutionMode.OPTIONAL_SEQUENTIAL)
        }
    } else if (hasTap) {
        Text("Tap delivery", style = MaterialTheme.typography.titleSmall)
        Segments(listOf("One at a time", "Concurrent"), if (dispatch == TapDispatchMode.SEQUENTIAL) 0 else 1) {
            onDispatch(if (it == 0) TapDispatchMode.SEQUENTIAL else TapDispatchMode.CONCURRENT)
        }
    }
    if (keepScreenshot != null) {
        Text("Images saved with this flow", style = MaterialTheme.typography.titleSmall)
        Segments(listOf("Target crops only", "Crops and screenshot"), if (keepScreenshot) 1 else 0) { onKeepScreenshot(it == 1) }
        Text(if (keepScreenshot) "The screenshot lets you edit the crop later. It will also be included in exports and backups."
            else "Replay uses the crops. To edit them later, capture the screen again.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun VisionTargetControls(
    region: VisionEditorViewModel.TempRegion?, number: Int, mode: ExecutionMode, panel: VisionPanel,
    image: Bitmap?, width: Int, height: Int, model: VisionEditorViewModel, roomy: Boolean, custom: Boolean,
    chooseArea: (Boolean) -> Unit, open: (VisionPanel) -> Unit, delete: () -> Unit
) {
    val c = overlayColors
    if (region == null) {
        CaptureTitle("Select a target", "Drag around the image. Pinch to zoom.")
        Text("Include a distinctive detail and leave out text that changes.", style = MaterialTheme.typography.bodySmall, color = Color(c.sub))
        return
    }
    val entire = isEntireScreenSearch(region.searchRect, width, height, mode)
    val moving = region.matchMode == VisionMatchMode.MOVING
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (image != null && width > 0 && height > 0) {
            val bitmap = remember(image) { image.asImageBitmap() }
            Canvas(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Color(c.field))) {
                val scale = minOf(size.width / region.rect.width(), size.height / region.rect.height())
                val drawSize = IntSize((width * scale).roundToInt(), (height * scale).roundToInt())
                clipRect(center.x - region.rect.width() * scale / 2, center.y - region.rect.height() * scale / 2,
                    center.x + region.rect.width() * scale / 2, center.y + region.rect.height() * scale / 2) {
                    rotate(-region.rotationDegrees) {
                        translate(center.x - region.rect.exactCenterX() * scale, center.y - region.rect.exactCenterY() * scale) {
                            drawImage(bitmap, dstSize = drawSize)
                        }
                    }
                }
            }
        }
        val title = when (panel) {
            VisionPanel.SETTINGS -> "Match settings"
            VisionPanel.ROTATE -> "Rotate the crop"
            VisionPanel.SEARCH -> "Search area"
            else -> "Image target $number"
        }
        CaptureTitle(title, if (panel == VisionPanel.SEARCH && custom) "Drag to draw or resize the boundary." else
            "${region.rect.width()} × ${region.rect.height()} px · ${region.action.editorLabel}",
            Modifier.weight(1f).padding(horizontal = 10.dp).semantics { contentDescription = "Target #$number" })
        if (panel == VisionPanel.CROP || panel == VisionPanel.SETTINGS) {
            CaptureIcon("Delete target", Icons.Default.DeleteOutline, color = Color(c.bad), click = delete)
        }
    }
    when (panel) {
        VisionPanel.CROP -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                @Composable fun Tool(title: String, description: String, icon: ImageVector, dest: VisionPanel) {
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color(c.field))
                        .semantics { contentDescription = description }.clickable { open(dest) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, null, tint = Color(c.accent), modifier = Modifier.size(21.dp))
                        Text(title, color = Color(c.ink), fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                Tool("Rotate", "Rotate target", Icons.AutoMirrored.Filled.RotateRight, VisionPanel.ROTATE)
                Tool("Search area", "Edit search area", Icons.Default.CropFree, VisionPanel.SEARCH)
                Tool("Settings", "Target settings", Icons.Default.Tune, VisionPanel.SETTINGS)
            }
            if (roomy) Text((if (moving) "Rotating" else "Fast match") + " · " +
                when { entire -> "Entire screen"; region.searchRect == null -> "Near target (saved)"; else -> "Custom area" },
                color = Color(c.sub), style = MaterialTheme.typography.bodyMedium)
        }
        VisionPanel.ROTATE -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CaptureButton("−15°", Modifier.weight(1f), false) { model.updateRegionRotation(region.id, region.rotationDegrees - 15f) }
            Text("${region.rotationDegrees.roundToInt()}°", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            CaptureButton("+15°", Modifier.weight(1f), false) { model.updateRegionRotation(region.id, region.rotationDegrees + 15f) }
        }
        VisionPanel.SEARCH -> {
            Segments(listOf("Entire screen", "Custom area"), if (custom) 1 else if (entire) 0 else -1) { chooseArea(it == 1) }
            if (!custom && !entire) Text("Near target (saved)", style = MaterialTheme.typography.bodySmall)
        }
        VisionPanel.SETTINGS -> {
            val allowMoving = mode == ExecutionMode.DETECT_ONLY && region.action is VisionAction.Click
            Segments(listOf("Fast match", "Rotating"), if (moving) 1 else 0, disabled = if (allowMoving) null else 1) {
                model.updateRegionMatchMode(region.id, if (it == 1) VisionMatchMode.MOVING else VisionMatchMode.STATIC)
            }
            val threshold = if (moving) region.movingMatchThreshold else region.matchThreshold
            if (moving) {
                Text("Prediction lead · ${region.tapLeadMs} ms")
                Slider(value = region.tapLeadMs.toFloat(), onValueChange = { model.updateRegionTapLead(region.id, (it / 5).roundToInt() * 5) },
                    valueRange = 0f..150f, steps = 29)
            }
            Text("Match threshold · ${(threshold * 100).roundToInt()}%", fontWeight = FontWeight.Medium)
            Slider(value = threshold, onValueChange = { model.updateRegionThreshold(region.id, (it * 20).roundToInt() / 20f) },
                valueRange = .5f..1f, steps = 9)
            if (!allowMoving) Text("Rotating requires Tap and React to matches.", style = MaterialTheme.typography.bodySmall)
            var expanded by remember { mutableStateOf(false) }
            Box {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(c.field))
                    .semantics { contentDescription = if (moving) "Action fixed for rotating target" else "Choose action" }
                    .clickable(enabled = !moving) { expanded = true }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(region.action.editorIcon, null, tint = Color(c.accent))
                    CaptureTitle(region.action.editorLabel, region.action.editorDescription, Modifier.weight(1f).padding(horizontal = 8.dp))
                    Text(if (moving) "Fixed" else "Change", color = Color(c.accent), style = MaterialTheme.typography.labelMedium)
                }
                DropdownMenu(expanded, { expanded = false }) {
                    listOf(VisionAction.Click, VisionAction.LongClick, VisionAction.Scroll(ScrollDirection.UP),
                        VisionAction.Scroll(ScrollDirection.DOWN)).forEach { action ->
                        DropdownMenuItem(text = { Text(action.editorLabel) }, leadingIcon = { Icon(action.editorIcon, null) },
                            onClick = { model.updateRegionAction(region.id, action); expanded = false })
                    }
                }
            }
        }
        VisionPanel.RUN -> Unit
    }
}

internal val VisionAction.editorLabel: String
    get() = when (this) {
        is VisionAction.Click -> "Tap"
        is VisionAction.LongClick -> "Long press"
        is VisionAction.Scroll -> "Scroll ${direction.name.lowercase()}"
    }

internal val VisionAction.editorDescription: String
    get() = when (this) {
        is VisionAction.Click -> "Tap the center of each match"
        is VisionAction.LongClick -> "Press and hold each match"
        is VisionAction.Scroll -> when (direction) {
            ScrollDirection.UP -> "Swipe upward from each match"
            ScrollDirection.DOWN -> "Swipe downward from each match"
            ScrollDirection.LEFT -> "Swipe left from each match"
            ScrollDirection.RIGHT -> "Swipe right from each match"
        }
    }

internal val VisionAction.editorIcon: ImageVector
    get() = when (this) {
        is VisionAction.Click -> Icons.Default.TouchApp
        is VisionAction.LongClick -> Icons.Default.PanTool
        is VisionAction.Scroll -> when (direction) {
            ScrollDirection.UP -> Icons.Default.ArrowUpward
            ScrollDirection.DOWN -> Icons.Default.ArrowDownward
            ScrollDirection.LEFT -> Icons.AutoMirrored.Filled.ArrowBack
            ScrollDirection.RIGHT -> Icons.AutoMirrored.Filled.ArrowForward
        }
    }

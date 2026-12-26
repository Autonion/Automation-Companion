package com.autonion.automationcompanion.features.screen_understanding_ml.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.features.screen_understanding_ml.model.*
import com.autonion.automationcompanion.core.ui.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.style.TextOverflow

private val AutomationStep.targetName get() = anchor.text?.takeIf { it.isNotBlank() } ?: label

internal val MlEditorAccent = Color(0xFFBDAAFF)
internal val ActionType.editorLabel: String get() = when (this) {
    ActionType.CLICK -> "Tap"
    ActionType.SCROLL_UP -> "Scroll up"
    ActionType.SCROLL_DOWN -> "Scroll down"
    ActionType.INPUT_TEXT -> "Input text"
    ActionType.WAIT -> "Wait"
    ActionType.FINISH -> "Finish"
    ActionType.FAIL -> "Fail"
}
internal val ActionType.editorDescription: String get() = when (this) {
    ActionType.CLICK -> "Tap this target when it appears."
    ActionType.SCROLL_UP -> "Scroll the page up when this target appears."
    ActionType.SCROLL_DOWN -> "Scroll the page down when this target appears."
    ActionType.INPUT_TEXT -> "Tap this field and enter your text."
    ActionType.WAIT -> "Pause for two seconds when this target appears."
    else -> editorLabel
}
internal val ActionType.editorIcon get() = when (this) {
    ActionType.CLICK -> Icons.Default.TouchApp
    ActionType.SCROLL_UP -> Icons.Default.ArrowUpward
    ActionType.SCROLL_DOWN -> Icons.Default.ArrowDownward
    ActionType.INPUT_TEXT -> Icons.Default.Keyboard
    ActionType.WAIT -> Icons.Default.Timer
    else -> Icons.Default.Check
}

@Composable
internal fun CaptureEditorScreen(
    model: CaptureEditorViewModel, onCancel: () -> Unit, onSaved: () -> Unit, onRecapture: (String?) -> Unit
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showRunSettings by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var fitRevision by remember { mutableIntStateOf(0) }
    val c = overlayColors
    val selected = model.selected
    val editing = showSettings && selected != null
    fun edit() {
        if (model.pickingTarget || model.selected == null || model.saving) return
        model.beginEdit()
        showSettings = true
    }
    fun finishEdit(apply: Boolean) { model.finishEdit(apply); showSettings = false }
    fun cancel() {
        when {
            model.saving -> return
            editing -> finishEdit(false)
            showRunSettings -> showRunSettings = false
            model.dirty -> confirmDiscard = true
            else -> onCancel()
        }
    }
    BackHandler { cancel() }
    CaptureWorkspace(if (model.pickingOcr) "Text (OCR)" else "Screen Understanding", Icons.Default.ScreenshotMonitor, model.name,
        model.canUndo && !model.saving, model::undo, ::cancel, { fitRevision++ },
        model.pageIndex, model.pages.size, { model.select(null); model.navigate(it) },
        editing || showRunSettings,
        panelHeight = if (model.missingAccessibilityData || model.steps.size > 1) 276.dp else 235.dp, canvas = {
            val bitmap = model.bitmap
            if (bitmap != null) {
                Box(Modifier.fillMaxSize()) {
                    CaptureCanvas(bitmap, model, fitRevision, onSettings = ::edit, enabled = !editing && !showRunSettings)
                }
            } else if (!model.loading) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.ImageNotSupported, null, tint = Color(c.dim), modifier = Modifier.size(36.dp))
                    CaptureTitle("No saved snapshot", "Your selected targets and actions can still be edited.")
                    if (!editing && !showRunSettings) TextButton(onClick = { model.chooseMode(EditorDisplayMode.SELECTED) }) {
                        Text("View selected elements")
                    }
                }
            }
            // Once the capture is visible keep every pixel selectable and avoid
            // continuously redrawing the screenshot while recognition runs.
            if (model.loading) {
                CircularProgressIndicator(Modifier.size(32.dp), color = Color(c.accent))
            }
        }, footer = {
            when {
                editing -> ApplyRow({ finishEdit(false) }, enabled = selected?.anchor?.let { !it.requiresText || !it.text.isNullOrBlank() } == true) { finishEdit(true) }
                showRunSettings -> CaptureButton("Done", Modifier.fillMaxWidth(), enabled = model.flowMode || model.name.isNotBlank()) { showRunSettings = false }
                else -> CaptureSave(model.steps.size, model.canSave,
                    if (model.pickingTarget) null else ({ if (!model.saving && !model.loading) model.recapture(onRecapture) }),
                    if (model.pickingTarget) null else ({ showRunSettings = true })) { model.save(onSaved) }
            }
        }) { roomy ->
        when {
            editing -> MlTargetSettings(model) { finishEdit(false) }
            showRunSettings -> {
                CaptureTitle("Run behavior")
                if (model.flowMode) Text("Targets follow the flow’s sequence. Set missing-target behavior in each target’s settings.")
                else {
                    OutlinedTextField(value = model.name, onValueChange = model::rename, label = { Text("Preset name") },
                        isError = model.name.isBlank(), singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    Text("Missing target", style = MaterialTheme.typography.titleSmall)
                    Segments(listOf("Wait", "Skip"), if (model.executionMode == ExecutionMode.STRICT) 0 else 1) {
                        model.updateExecutionMode(if (it == 0) ExecutionMode.STRICT else ExecutionMode.FLEXIBLE)
                    }
                }
            }
            else -> {
                val modes = EditorDisplayMode.entries.filterNot { model.pageAccessibilityOnly && it == EditorDisplayMode.TEXT }
                val labels = modes.map { when (it) {
                    EditorDisplayMode.ELEMENTS -> "Elements"
                    EditorDisplayMode.TEXT -> if (model.flowMode) "Text (OCR)" else "Text"
                    EditorDisplayMode.SELECTED -> "Selected · ${model.steps.size}"
                } }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val compact = maxWidth < 308.dp
                    Column(verticalArrangement = Arrangement.spacedBy(if (roomy) 14.dp else 7.dp)) {
                        if (model.pickingOcr) {
                            CaptureTitle("Choose a line of text", "Trace will look for the same words on this device during replay.")
                        } else Segments(labels, modes.indexOf(model.mode), labels.dropLast(1) + "Selected elements", compact = compact) { model.chooseMode(modes[it]) }
                        if (model.mode == EditorDisplayMode.SELECTED && !model.pickingTarget) {
                            if (model.steps.isEmpty()) CaptureTitle("No targets yet", "Choose Elements or Text and tap a target.")
                            model.steps.forEachIndexed { index, step ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "Edit target #${index + 1}" }
                                        .clickable { model.select(step.id); edit() }, verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(28.dp).background(Brush.linearGradient(c.primaryColors.map { Color(it) }), CircleShape),
                                            contentAlignment = Alignment.Center) { Text("${index + 1}", fontSize = 12.sp, color = Color(c.onPrimary)) }
                                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                            Text(step.targetName, maxLines = 2, fontSize = 14.sp, lineHeight = 17.sp,
                                                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                            if (compact) Text(step.actionType.editorLabel, color = Color(c.sub), fontSize = 12.sp)
                                        }
                                        if (!compact) Text(step.actionType.editorLabel, color = Color(c.sub), fontSize = 12.sp)
                                    }
                                    if (!compact && index > 0) CaptureIcon("Move earlier", Icons.Default.ArrowUpward) { model.move(step.id, -1) }
                                    if (!compact && index < model.steps.lastIndex) CaptureIcon("Move later", Icons.Default.ArrowDownward) { model.move(step.id, 1) }
                                    CaptureIcon(if (selected?.id == step.id) "Target settings" else "Open target ${index + 1}",
                                        Icons.Default.ChevronRight, color = Color(c.accent)) { model.select(step.id); edit() }
                                }
                            }
                        }
                    }
                }
                if (model.mode != EditorDisplayMode.SELECTED || model.pickingTarget) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        val scanStatus = when {
                            !model.scanning -> null
                            model.mode == EditorDisplayMode.TEXT -> "Reading text…"
                            model.elements.isNotEmpty() -> "Finding more targets…"
                            else -> "Finding targets…"
                        }
                        val icon = selected?.actionType?.editorIcon
                            ?: if (scanStatus != null) Icons.Default.DocumentScanner else Icons.Default.TouchApp
                        Icon(icon, null,
                            Modifier.size(44.dp).background(Color(c.tint), RoundedCornerShape(15.dp)).padding(10.dp), tint = Color(c.accent))
                        CaptureTitle(if (model.pickingOcr) selected?.anchor?.text ?: scanStatus ?: "Select text"
                            else selected?.targetName ?: scanStatus ?: "Select a target",
                            when {
                                model.pickingOcr && !model.scanning && model.textElements.isEmpty() ->
                                    "No readable text here. Go back and try Image Match."
                                selected != null -> scanStatus ?: "${selected.anchor.label} · ${selected.actionType.editorLabel}"
                                model.mode == EditorDisplayMode.TEXT -> "Tap a line of text or pinch to zoom."
                                else -> "Tap a control or pinch to zoom."
                            },
                            Modifier.weight(1f).padding(horizontal = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
                        if (!model.pickingTarget) CaptureIcon("Target settings", Icons.Default.Tune, selected != null, Color(c.accent), ::edit)
                    }
                    if (roomy && selected != null && !model.pickingTarget) {
                        HorizontalDivider(color = Color(c.line))
                        Text(if (selected.isOptional || model.executionMode == ExecutionMode.FLEXIBLE) "If missing · Skip target" else "If missing · Wait for target",
                            color = Color(c.sub), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (model.mode == EditorDisplayMode.ELEMENTS && model.missingAccessibilityData)
                        Text("Additional accessibility elements weren't saved with this capture. Recapture to include them.",
                            color = Color(c.sub), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard changes?") }, text = { Text("Your unsaved target changes will be lost.") },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onCancel() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } })
    model.error?.let { message ->
        AlertDialog(onDismissRequest = { model.error = null }, title = { Text("Unable to complete") }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { model.error = null }) { Text("OK") } })
    }
    if (model.saving) androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(8.dp)) {
            Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp))
                Text("Saving preset…", modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

private val UIElement.requiresText get() = source == "ocr" || label.equals("Text", true)

@Composable
private fun MlTargetSettings(model: CaptureEditorViewModel, onDismiss: () -> Unit) {
    val step = model.selected ?: return
    val number = model.steps.indexOf(step) + 1
    var choosingAction by rememberSaveable(step.id) { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(step.id) { mutableStateOf(false) }
    val hasText = remember(step.id) { !step.anchor.text.isNullOrBlank() || step.anchor.requiresText }
    val allowsInput = step.actionType == ActionType.INPUT_TEXT || step.anchor.label.contains("Input", true) || step.anchor.label.contains("Edit", true)
    val c = overlayColors
    if (choosingAction) {
        CaptureTitle("Action for ${step.targetName}")
        listOf(ActionType.CLICK, ActionType.WAIT, ActionType.SCROLL_UP, ActionType.SCROLL_DOWN, ActionType.INPUT_TEXT)
            .filter { it != ActionType.INPUT_TEXT || allowsInput }.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { action ->
                        val chosen = action == step.actionType
                        Surface(onClick = {
                            model.update(step.copy(actionType = action, inputText = if (action == ActionType.INPUT_TEXT) step.inputText ?: "" else null))
                            choosingAction = false
                        }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(15.dp),
                            color = Color(if (chosen) c.tint else c.field)) {
                            Row(Modifier.heightIn(min = 50.dp).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(action.editorIcon, null, Modifier.size(20.dp), tint = Color(c.accent))
                                Text(action.editorLabel, Modifier.padding(start = 6.dp), fontSize = 14.sp, color = Color(c.ink))
                            }
                        }
                    }
                }
            }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        CaptureTitle(step.targetName, modifier = Modifier.weight(1f))
        CaptureIcon("Delete target", Icons.Default.DeleteOutline, color = Color(c.bad)) { confirmDelete = true }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Action", Modifier.padding(end = 14.dp), color = Color(c.sub))
        Row(Modifier.weight(1f).background(Color(c.field), RoundedCornerShape(14.dp))
            .semantics { contentDescription = "Choose action" }.clickable { choosingAction = true }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(step.actionType.editorIcon, null, tint = Color(c.accent))
            Text(step.actionType.editorLabel, Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
            Icon(Icons.Default.ExpandMore, null)
        }
    }
    if (step.actionType == ActionType.INPUT_TEXT) OutlinedTextField(
        value = step.inputText.orEmpty(), onValueChange = { model.update(step.copy(inputText = it)) },
        label = { Text("Text to enter") }, modifier = Modifier.fillMaxWidth())
    if (hasText) OutlinedTextField(value = step.anchor.text.orEmpty(),
        onValueChange = { model.update(step.copy(anchor = step.anchor.copy(text = it))) },
        label = { Text("Text to find") }, modifier = Modifier.fillMaxWidth(), isError = step.anchor.requiresText && step.anchor.text.isNullOrBlank())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CaptureTitle("Skip if missing", if (step.isOptional || model.executionMode == ExecutionMode.FLEXIBLE)
            "Continue to the next step." else "Wait for the target.", Modifier.weight(1f))
        Switch(checked = step.isOptional, onCheckedChange = { model.update(step.copy(isOptional = it)) })
    }
    if (model.steps.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Order · $number of ${model.steps.size}", modifier = Modifier.weight(1f))
        CaptureIcon("Move earlier", Icons.Default.ArrowUpward, number > 1) { model.move(step.id, -1) }
        CaptureIcon("Move later", Icons.Default.ArrowDownward, number < model.steps.size) { model.move(step.id, 1) }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete target?") },
        text = { Text("This target will be removed. You can undo this in the editor.") },
        confirmButton = { TextButton(onClick = { onDismiss(); model.remove(step.id) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

@Composable
private fun CaptureCanvas(bitmap: Bitmap, model: CaptureEditorViewModel, fitRevision: Int, onSettings: () -> Unit, enabled: Boolean) {
    val c = overlayColors
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(bitmap, fitRevision) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap, fitRevision) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(canvasSize) { pan = Offset.Zero; zoom = 1f }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val fit = minOf(canvasSize.width.toFloat() / bitmap.width, canvasSize.height.toFloat() / bitmap.height).coerceAtLeast(0.0001f)
    val scale = fit * zoom
    val origin = Offset((canvasSize.width - bitmap.width * scale) / 2f, (canvasSize.height - bitmap.height * scale) / 2f) + pan
    val transform by rememberUpdatedState(origin to scale)
    val candidates = when (model.mode) {
        EditorDisplayMode.ELEMENTS -> model.elements
        EditorDisplayMode.TEXT -> model.textElements
        EditorDisplayMode.SELECTED -> emptyList()
    }
    val currentCandidates by rememberUpdatedState(candidates)
    fun hit(offset: Offset): UIElement? {
        val (start, factor) = transform
        val point = (offset - start) / factor
        return (model.pageSteps.map { it.anchor } + currentCandidates).distinctBy { it.id }
            .filter { it.bounds.contains(point.x, point.y) }.minByOrNull { it.bounds.width() * it.bounds.height() }
    }
    Box(Modifier.fillMaxSize().onSizeChanged { canvasSize = it }) {
        Canvas(Modifier.fillMaxSize()
            .semantics {
                contentDescription = "Captured screen"
                stateDescription = "${model.pageSteps.size} selected targets; zoom $zoom"
                customActions = if (!enabled) emptyList() else model.pageSteps.map { step ->
                    CustomAccessibilityAction("Select target #${model.steps.indexOf(step) + 1}") { model.select(step.id); true }
                }
            }
            .pointerInput(bitmap, fitRevision, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = { offset -> hit(offset)?.let { model.add(it) } ?: model.select(null) },
                    onLongPress = { offset -> hit(offset)?.let { model.add(it); if (!model.pickingTarget) onSettings() } })
            }
            .pointerInput(bitmap, fitRevision, canvasSize) {
                detectTransformGestures { centroid, delta, zoomChange, _ ->
                    val oldScale = fit * zoom
                    val oldOrigin = Offset((canvasSize.width - bitmap.width * oldScale) / 2f, (canvasSize.height - bitmap.height * oldScale) / 2f) + pan
                    val point = (centroid - oldOrigin) / oldScale
                    zoom = (zoom * zoomChange).coerceIn(1f, 6f)
                    val newScale = fit * zoom
                    val centered = Offset((canvasSize.width - bitmap.width * newScale) / 2f, (canvasSize.height - bitmap.height * newScale) / 2f)
                    val next = centroid + delta - point * newScale - centered
                    val maxX = ((bitmap.width * newScale - canvasSize.width) / 2f).coerceAtLeast(0f) + canvasSize.width * 0.1f
                    val maxY = ((bitmap.height * newScale - canvasSize.height) / 2f).coerceAtLeast(0f) + canvasSize.height * 0.1f
                    pan = Offset(next.x.coerceIn(-maxX, maxX), next.y.coerceIn(-maxY, maxY))
                }
            }) {
            if (canvasSize.width == 0 || canvasSize.height == 0) return@Canvas
            clipRect {
                withTransform({ translate(origin.x, origin.y); scale(scale, scale, Offset.Zero) }) {
                    drawImage(image)
                    candidates.forEach { element ->
                        if (model.pageSteps.none { it.anchor.id == element.id }) {
                            val b = element.bounds
                            val position = Offset(b.left, b.top)
                            val size = Size(b.width(), b.height())
                            val radius = CornerRadius(7.dp.toPx() / scale)
                            drawRoundRect(Color(0xA015171C), position, size, radius, style = Stroke(2.dp.toPx() / scale))
                            drawRoundRect(Color(c.blue), position, size, radius, style = Stroke(1.dp.toPx() / scale))
                        }
                    }
                    model.pageSteps.forEach { step ->
                        val b = step.anchor.bounds
                        val focused = model.selectedId == step.id
                        val position = Offset(b.left, b.top)
                        val size = Size(b.width().coerceAtLeast(1f), b.height().coerceAtLeast(1f))
                        val accent = Color(if (step.isOptional) c.mint else c.accent)
                        val curve = CornerRadius(9.dp.toPx() / scale)
                        drawRoundRect(accent.copy(alpha = if (focused) .17f else .07f), position, size, curve)
                        drawRoundRect(if (c.dark) Color(0xCC101628) else Color.White, position, size, curve, style = Stroke(4.dp.toPx() / scale))
                        drawRoundRect(accent, position, size, curve, style = Stroke((if (focused) 2.5.dp else 1.5.dp).toPx() / scale,
                            pathEffect = if (step.isOptional) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx() / scale, 5.dp.toPx() / scale)) else null))
                        val radius = minOf(12.dp.toPx() / scale, minOf(bitmap.width, bitmap.height) / 2f)
                        val center = Offset(b.right.coerceIn(radius, bitmap.width - radius), b.top.coerceIn(radius, bitmap.height - radius))
                        drawCircle(Color(c.base), radius + 1.dp.toPx() / scale, center)
                        drawCircle(accent, radius, center)
                        drawContext.canvas.nativeCanvas.drawText("${model.steps.indexOf(step) + 1}", center.x, center.y + 4.sp.toPx() / scale,
                            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.onPrimary; textSize = 12.sp.toPx() / scale; textAlign = Paint.Align.CENTER; isFakeBoldText = true })
                    }
                }
            }
        }
        if (model.pickingTarget) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            for (element in candidates) {
                val bounds = element.bounds
                val left = (origin.x + bounds.left * scale).coerceIn(0f, canvasSize.width.toFloat())
                val top = (origin.y + bounds.top * scale).coerceIn(0f, canvasSize.height.toFloat())
                val right = (origin.x + bounds.right * scale).coerceIn(left, canvasSize.width.toFloat())
                val bottom = (origin.y + bounds.bottom * scale).coerceIn(top, canvasSize.height.toFloat())
                if (right <= left || bottom <= top) continue
                // Give screen readers the same spatial targets as the screenshot's touch hit test.
                Box(Modifier.absoluteOffset { androidx.compose.ui.unit.IntOffset(left.toInt(), top.toInt()) }
                    .size(with(density) { (right - left).toDp() }, with(density) { (bottom - top).toDp() })
                    .semantics {
                        contentDescription = element.text ?: element.label
                        onClick(label = "Select element") { model.add(element); true }
                    })
            }
        }
    }
}

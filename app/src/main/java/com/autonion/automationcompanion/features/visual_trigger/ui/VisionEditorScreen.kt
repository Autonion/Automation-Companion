package com.autonion.automationcompanion.features.visual_trigger.ui

import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import com.autonion.automationcompanion.core.ui.*
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autonion.automationcompanion.features.visual_trigger.models.VisionAction
import com.autonion.automationcompanion.features.visual_trigger.models.ExecutionMode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionMatchMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class DragMode { NONE, DRAW, MOVE, RESIZE_TL, RESIZE_TR, RESIZE_BL, RESIZE_BR, ROTATE, SEARCH_AREA }

private const val RotationHandleOffsetPx = 56f

// Screenshot brightness is independent of the editor theme. Pair the mint ink with a dark edge.
private fun DrawScope.drawSearchArea(topLeft: Offset, area: Size, handles: Boolean) {
    val mint = Color(0xFF83E8CC)
    val edge = Color(0xFF101527)
    val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 4.dp.toPx()))
    drawRect(mint.copy(alpha = 0.14f), topLeft, area)
    drawRect(edge, topLeft, area, style = Stroke(4.5.dp.toPx(), pathEffect = dash))
    drawRect(mint, topLeft, area, style = Stroke(2.5.dp.toPx(), pathEffect = dash))
    if (handles) {
        fun corner(at: Offset) {
            drawCircle(edge, 6.5.dp.toPx(), at)
            drawCircle(mint, 5.dp.toPx(), at)
        }
        corner(topLeft)
        corner(topLeft + Offset(area.width, 0f))
        corner(topLeft + Offset(0f, area.height))
        corner(topLeft + Offset(area.width, area.height))
    }
}

private fun normalizeRotationDegrees(degrees: Float): Float {
    var normalized = degrees % 360f
    if (normalized > 180f) normalized -= 360f
    if (normalized <= -180f) normalized += 360f
    return normalized
}

private fun DragMode.isResizeMode(): Boolean = this == DragMode.RESIZE_TL ||
    this == DragMode.RESIZE_TR ||
    this == DragMode.RESIZE_BL ||
    this == DragMode.RESIZE_BR

private fun rotatePoint(point: Offset, pivot: Offset, degrees: Float): Offset {
    if (abs(degrees) < 0.01f) return point
    val radians = Math.toRadians(degrees.toDouble())
    val cos = cos(radians).toFloat()
    val sin = sin(radians).toFloat()
    val dx = point.x - pivot.x
    val dy = point.y - pivot.y
    return Offset(
        x = pivot.x + dx * cos - dy * sin,
        y = pivot.y + dx * sin + dy * cos
    )
}

private fun rotateVector(vector: Offset, degrees: Float): Offset =
    rotatePoint(vector, Offset.Zero, degrees)

private fun regionCenter(rect: Rect, scale: Float): Offset = Offset(
    x = (rect.left + rect.width() / 2f) * scale,
    y = (rect.top + rect.height() / 2f) * scale
)

private fun rotatedRectCorners(rect: Rect, scale: Float, rotationDegrees: Float): List<Pair<DragMode, Offset>> {
    val center = regionCenter(rect, scale)
    return listOf(
        DragMode.RESIZE_TL to Offset(rect.left * scale, rect.top * scale),
        DragMode.RESIZE_TR to Offset(rect.right * scale, rect.top * scale),
        DragMode.RESIZE_BR to Offset(rect.right * scale, rect.bottom * scale),
        DragMode.RESIZE_BL to Offset(rect.left * scale, rect.bottom * scale)
    ).map { (mode, point) -> mode to rotatePoint(point, center, rotationDegrees) }
}

private fun rotatedTopCenter(rect: Rect, scale: Float, rotationDegrees: Float): Offset {
    val center = regionCenter(rect, scale)
    return rotatePoint(Offset(center.x, rect.top * scale), center, rotationDegrees)
}

private fun rotationHandlePosition(rect: Rect, scale: Float, rotationDegrees: Float, imageSize: Size): Offset {
    val center = regionCenter(rect, scale)
    val topCenter = rotatedTopCenter(rect, scale, rotationDegrees)
    val dx = topCenter.x - center.x
    val dy = topCenter.y - center.y
    val distance = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
    return Offset(
        x = (topCenter.x + dx / distance * RotationHandleOffsetPx).coerceIn(20f, (imageSize.width - 20f).coerceAtLeast(20f)),
        y = (topCenter.y + dy / distance * RotationHandleOffsetPx).coerceIn(20f, (imageSize.height - 20f).coerceAtLeast(20f))
    )
}

private fun pointInRotatedRect(point: Offset, rect: Rect, scale: Float, rotationDegrees: Float): Boolean {
    val center = regionCenter(rect, scale)
    val unrotated = rotatePoint(point, center, -rotationDegrees)
    return unrotated.x >= rect.left * scale &&
        unrotated.x <= rect.right * scale &&
        unrotated.y >= rect.top * scale &&
        unrotated.y <= rect.bottom * scale
}

private fun rotationFromCenter(point: Offset, center: Offset): Float {
    val degrees = Math.toDegrees(atan2(point.y - center.y, point.x - center.x).toDouble()).toFloat()
    return normalizeRotationDegrees(degrees + 90f)
}

private fun capturedRect(start: Offset, end: Offset, scale: Float, width: Int, height: Int): Rect? {
    val rect = Rect(
        (minOf(start.x, end.x) / scale).roundToInt(),
        (minOf(start.y, end.y) / scale).roundToInt(),
        (maxOf(start.x, end.x) / scale).roundToInt(),
        (maxOf(start.y, end.y) / scale).roundToInt()
    )
    return rect.takeIf { it.intersect(0, 0, width, height) && it.width() > 3 && it.height() > 3 }
}

private fun resizeRotatedRect(rect: Rect, rotationDegrees: Float, dragPoint: Offset, scale: Float, mode: DragMode): Rect {
    val halfWidth = rect.width() / 2f
    val halfHeight = rect.height() / 2f
    val center = Offset(rect.left + halfWidth, rect.top + halfHeight)
    val minSize = 6f

    val fixedLocal = when (mode) {
        DragMode.RESIZE_TL -> Offset(halfWidth, halfHeight)
        DragMode.RESIZE_TR -> Offset(-halfWidth, halfHeight)
        DragMode.RESIZE_BL -> Offset(halfWidth, -halfHeight)
        DragMode.RESIZE_BR -> Offset(-halfWidth, -halfHeight)
        else -> Offset.Zero
    }
    val fixedGlobal = center + rotateVector(fixedLocal, rotationDegrees)
    val draggedGlobal = Offset(dragPoint.x / scale, dragPoint.y / scale)
    val deltaLocal = rotateVector(draggedGlobal - fixedGlobal, -rotationDegrees)

    val newWidth: Float
    val newHeight: Float
    val centerOffsetLocal: Offset
    when (mode) {
        DragMode.RESIZE_TL -> {
            newWidth = (-deltaLocal.x).coerceAtLeast(minSize)
            newHeight = (-deltaLocal.y).coerceAtLeast(minSize)
            centerOffsetLocal = Offset(-newWidth / 2f, -newHeight / 2f)
        }
        DragMode.RESIZE_TR -> {
            newWidth = deltaLocal.x.coerceAtLeast(minSize)
            newHeight = (-deltaLocal.y).coerceAtLeast(minSize)
            centerOffsetLocal = Offset(newWidth / 2f, -newHeight / 2f)
        }
        DragMode.RESIZE_BL -> {
            newWidth = (-deltaLocal.x).coerceAtLeast(minSize)
            newHeight = deltaLocal.y.coerceAtLeast(minSize)
            centerOffsetLocal = Offset(-newWidth / 2f, newHeight / 2f)
        }
        DragMode.RESIZE_BR -> {
            newWidth = deltaLocal.x.coerceAtLeast(minSize)
            newHeight = deltaLocal.y.coerceAtLeast(minSize)
            centerOffsetLocal = Offset(newWidth / 2f, newHeight / 2f)
        }
        else -> return Rect(rect)
    }

    val newCenter = fixedGlobal + rotateVector(centerOffsetLocal, rotationDegrees)
    return Rect(
        (newCenter.x - newWidth / 2f).roundToInt(),
        (newCenter.y - newHeight / 2f).roundToInt(),
        (newCenter.x + newWidth / 2f).roundToInt(),
        (newCenter.y + newHeight / 2f).roundToInt()
    )
}

@Composable
fun VisionEditorScreen(
    imagePath: String,
    presetId: String? = null,
    appendPresetId: String? = null,
    presetName: String = "New Automation",
    isFlowMode: Boolean = false,
    flowNodeId: String? = null,
    onSaved: (String?) -> Unit,
    onCancel: () -> Unit,
    onRecapture: () -> Unit,
    flowVisionJson: String? = null,
    proposedRegion: Rect? = null,
    viewModel: VisionEditorViewModel = viewModel()
) {
    val initialized = rememberSaveable { mutableStateOf(false) }
    var keepScreenshot by rememberSaveable { mutableStateOf(false) }
    if (!initialized.value) {
        if (flowVisionJson != null) {
            viewModel.loadFlowPreset(flowVisionJson, imagePath) { stored -> keepScreenshot = stored }
        } else if (presetId != null) {
            viewModel.loadExistingPreset(presetId) { success ->
                if (!success) viewModel.loadImage(imagePath)
            }
        } else {
            if (appendPresetId != null) {
                viewModel.prepareForAppend(appendPresetId)
            }
            viewModel.loadImage(imagePath, proposedRegion)
        }
        initialized.value = true
    }

    val bitmap by viewModel.imageBitmap.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()
    val saveError by viewModel.saveError.collectAsState()
    BackHandler(enabled = isSaving) { }
    val fullResWidth by viewModel.fullResWidth.collectAsState()
    val fullResHeight by viewModel.fullResHeight.collectAsState()
    val regions by viewModel.regions.collectAsState()
    val executionMode by viewModel.executionMode.collectAsState()
    val tapDispatchMode by viewModel.tapDispatchMode.collectAsState()
    val capturePages by viewModel.capturePages.collectAsState()
    val currentPageIndex by viewModel.currentPageIndex.collectAsState()
    val hasTapRegion = regions.any { it.action is VisionAction.Click }

    // Drawing / editing state
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }
    var dragMode by remember { mutableStateOf(DragMode.NONE) }
    var selectedRegionId by rememberSaveable { mutableStateOf<Int?>(null) }
    var selectProposal by rememberSaveable { mutableStateOf(proposedRegion != null) }
    LaunchedEffect(regions, selectProposal) {
        if (selectProposal && regions.isNotEmpty()) {
            selectedRegionId = regions.singleOrNull { it.rect == proposedRegion }?.id
            selectProposal = false
        }
    }
    var panel by rememberSaveable { mutableStateOf(VisionPanel.CROP) }
    val dialogRegion = regions.find { it.id == selectedRegionId }
    val c = overlayColors
    var custom by rememberSaveable { mutableStateOf(false) }
    val searchAreaRegionId = selectedRegionId.takeIf { panel == VisionPanel.SEARCH && custom }
    var editingRect by remember { mutableStateOf<Rect?>(null) }
    var editingRotation by remember { mutableStateOf<Float?>(null) }
    var rotationDragOffset by remember { mutableFloatStateOf(0f) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val handleRadius = with(LocalDensity.current) { 5.dp.toPx() }
    val handleHitRadius = with(LocalDensity.current) { 19.dp.toPx() }
    var userScale by remember { mutableFloatStateOf(1f) }
    var userOffset by remember { mutableStateOf(Offset.Zero) }
    fun open(kind: VisionPanel, region: VisionEditorViewModel.TempRegion? = dialogRegion) {
        viewModel.beginEdit(region)
        custom = kind == VisionPanel.SEARCH
        panel = kind
    }
    fun close(apply: Boolean) {
        viewModel.finishEdit(apply)
        panel = VisionPanel.CROP
        custom = false
    }
    BackHandler(enabled = panel != VisionPanel.CROP) { close(false) }
    LaunchedEffect(canvasSize, currentPageIndex) {
        userScale = 1f
        userOffset = Offset.Zero
        dragStart = null
        dragCurrent = null
        editingRect = null
        editingRotation = null
        dragMode = DragMode.NONE
    }

    CaptureWorkspace("Visual Trigger", Icons.Default.Image, presetName, regions.isNotEmpty() && !isSaving, {
        viewModel.undoLastRegion()
        if (viewModel.regions.value.none { it.id == selectedRegionId }) selectedRegionId = null
    }, { if (panel != VisionPanel.CROP) close(false) else if (!isSaving) onCancel() },
        { userScale = 1f; userOffset = Offset.Zero }, currentPageIndex, capturePages.size,
        { viewModel.navigateToPage(it); selectedRegionId = null }, panel != VisionPanel.CROP,
        canvas = {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (bitmap != null && fullResWidth > 0 && fullResHeight > 0) {
            val imageBitmap = bitmap!!.asImageBitmap()
            val imageWidth = fullResWidth    // coordinate space = full-res
            val imageHeight = fullResHeight  // coordinate space = full-res
            val fitScale = minOf(canvasSize.width.toFloat() / imageWidth, canvasSize.height.toFloat() / imageHeight)
            fun imageScale() = fitScale * userScale
            fun scaledImageSize(scale: Float) = Size(imageWidth * scale, imageHeight * scale)

            Canvas(
                modifier = Modifier
                    .aspectRatio(imageWidth.toFloat() / imageHeight,
                        matchHeightConstraintsFirst = maxWidth / maxHeight > imageWidth.toFloat() / imageHeight)
                    .onSizeChanged { canvasSize = it }
                    .clipToBounds()
                    .semantics {
                        contentDescription = "Captured screen"
                        stateDescription = if (selectedRegionId == null) "No target selected"
                            else "Target #${regions.indexOfFirst { it.id == selectedRegionId } + 1} selected"
                        customActions = regions.mapIndexed { index, region ->
                            CustomAccessibilityAction("Select target #${index + 1}") {
                                selectedRegionId = region.id
                                true
                            }
                        }
                    }
                    .pointerInput(canvasSize, currentPageIndex) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            var transforming = false
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) transforming = true
                                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val newScale = (userScale * event.calculateZoom()).coerceIn(1f, 10f)
                                    val offset = centroid + event.calculatePan() -
                                        (centroid - userOffset) * (newScale / userScale)
                                    userScale = newScale
                                    userOffset = Offset(
                                        offset.x.coerceIn(size.width * (1f - newScale), 0f),
                                        offset.y.coerceIn(size.height * (1f - newScale), 0f)
                                    )
                                }
                                // Once a second finger lands, the whole gesture belongs to the viewport.
                                if (transforming) event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(fitScale, imageWidth, imageHeight, regions, searchAreaRegionId, currentPageIndex, panel) {
                        if (canvasSize == IntSize.Zero || (panel != VisionPanel.CROP && searchAreaRegionId == null)) return@pointerInput
                        var resizeGrabOffset = Offset.Zero
                        var originalSelection: Int? = null

                        fun updateDrag(position: Offset) {
                            val pos = position - userOffset
                            dragCurrent = pos
                            val selected = regions.find { it.id == selectedRegionId } ?: return
                            val scale = imageScale()
                            when {
                                dragMode == DragMode.MOVE -> {
                                    val delta = (pos - (dragStart ?: return)) / scale
                                    editingRect = Rect(selected.rect).apply { offset(delta.x.roundToInt(), delta.y.roundToInt()) }
                                }
                                dragMode.isResizeMode() -> {
                                    editingRect = resizeRotatedRect(selected.rect, selected.rotationDegrees,
                                        pos + resizeGrabOffset, scale, dragMode)
                                }
                                dragMode == DragMode.ROTATE -> {
                                    editingRotation = normalizeRotationDegrees(
                                        rotationFromCenter(pos, regionCenter(selected.rect, scale)) + rotationDragOffset)
                                }
                            }
                        }

                        detectDragGestures(
                            orientationLock = null,
                            onDragStart = { down, _, _ ->
                                val pos = down.position - userOffset
                                val scale = imageScale()
                                originalSelection = selectedRegionId
                                dragStart = pos
                                dragCurrent = pos
                                editingRect = null
                                editingRotation = null
                                if (searchAreaRegionId != null) {
                                    selectedRegionId = searchAreaRegionId
                                    val existing = regions.find { it.id == searchAreaRegionId }?.searchRect
                                    if (existing != null && !isEntireScreenSearch(existing, imageWidth, imageHeight, executionMode)) {
                                        val corners = rotatedRectCorners(existing, scale, 0f)
                                        val nearest = corners.indices.minBy { (corners[it].second - pos).getDistanceSquared() }
                                        if ((corners[nearest].second - pos).getDistance() <= handleHitRadius) {
                                            dragStart = corners[(nearest + 2) % 4].second
                                        }
                                    }
                                    dragMode = DragMode.SEARCH_AREA
                                    return@detectDragGestures
                                }

                                // Check selected region handles first.
                                val sel = regions.find { it.id == selectedRegionId }
                                if (sel != null) {
                                    val r = sel.rect
                                    val rotation = sel.rotationDegrees
                                    val handles = rotatedRectCorners(r, scale, rotation) +
                                        (DragMode.ROTATE to rotationHandlePosition(r, scale, rotation, scaledImageSize(scale)))
                                    val (mode, handle) = handles.minBy { (pos - it.second).getDistanceSquared() }
                                    if ((pos - handle).getDistance() <= handleHitRadius) {
                                        dragMode = mode
                                        editingRect = Rect(r)
                                        if (mode == DragMode.ROTATE) {
                                            editingRotation = rotation
                                            rotationDragOffset = rotation - rotationFromCenter(pos, regionCenter(r, scale))
                                        } else {
                                            resizeGrabOffset = handle - pos
                                        }
                                        return@detectDragGestures
                                    }
                                    // Check if inside the selected region → move
                                    if (pointInRotatedRect(pos, r, scale, rotation)) {
                                        dragMode = DragMode.MOVE
                                        editingRect = Rect(r)
                                        return@detectDragGestures
                                    }
                                }

                                // Check if touching any other region → select it
                                val hit = regions.asReversed().find { region ->
                                    pointInRotatedRect(pos, region.rect, scale, region.rotationDegrees)
                                }
                                selectedRegionId = hit?.id
                                editingRect = hit?.let { Rect(it.rect) }
                                dragMode = if (hit == null) DragMode.DRAW else DragMode.MOVE
                            },
                            onDrag = { change, _ -> updateDrag(change.position) },
                            onDragEnd = { up ->
                                updateDrag(up.position)
                                when (dragMode) {
                                    DragMode.DRAW, DragMode.SEARCH_AREA -> {
                                        val rect = capturedRect(dragStart!!, dragCurrent!!, imageScale(), imageWidth, imageHeight)
                                        if (dragMode == DragMode.SEARCH_AREA) {
                                            searchAreaRegionId?.let { id ->
                                                if (rect != null) viewModel.updateRegionSearchRect(id, rect)
                                            }

                                        } else if (rect != null) {
                                            viewModel.addRegion(rect)
                                            selectedRegionId = viewModel.regions.value.lastOrNull()?.id
                                        }
                                    }
                                    DragMode.MOVE, DragMode.RESIZE_TL, DragMode.RESIZE_TR, DragMode.RESIZE_BL, DragMode.RESIZE_BR -> {
                                        if (selectedRegionId != null && editingRect != null) {
                                            val clamped = Rect(editingRect!!)
                                            if (clamped.intersect(0, 0, imageWidth, imageHeight) &&
                                                clamped.width() > 3 && clamped.height() > 3) {
                                                viewModel.updateRegionRect(selectedRegionId!!, clamped)
                                            }
                                        }
                                    }
                                    DragMode.ROTATE -> {
                                        if (selectedRegionId != null && editingRotation != null) {
                                            viewModel.updateRegionRotation(selectedRegionId!!, editingRotation!!)
                                        }
                                    }
                                    DragMode.NONE -> {}
                                }
                                dragStart = null
                                dragCurrent = null
                                editingRect = null
                                editingRotation = null
                                dragMode = DragMode.NONE
                            },
                            onDragCancel = {
                                dragStart = null
                                dragCurrent = null
                                editingRect = null
                                editingRotation = null
                                selectedRegionId = originalSelection
                                dragMode = DragMode.NONE
                            }
                        )
                    }
                    .pointerInput(fitScale, imageWidth, imageHeight, regions, searchAreaRegionId, currentPageIndex, panel) {
                        if (fitScale <= 0f || panel != VisionPanel.CROP) return@pointerInput
                        fun targetAt(position: Offset) = regions.asReversed().find {
                            pointInRotatedRect(position - userOffset, it.rect, imageScale(), it.rotationDegrees)
                        }
                        detectTapGestures(
                            onTap = { selectedRegionId = targetAt(it)?.id },
                            onLongPress = { offset ->
                                val region = targetAt(offset)
                                if (region != null) {
                                    selectedRegionId = region.id
                                    open(VisionPanel.SETTINGS, region)
                                }
                            }
                        )
                    }
            ) {
                val scale = imageScale()
                if (scale <= 0f) return@Canvas
                val imageSize = scaledImageSize(scale)
                translate(userOffset.x, userOffset.y) {
                    drawImage(
                        image = imageBitmap,
                        dstSize = IntSize(imageSize.width.roundToInt(), imageSize.height.roundToInt())
                    )

                    // Draw regions
                    regions.forEach { region ->
                        // Use live editing rect during drag
                        val r = if (region.id == selectedRegionId && editingRect != null) editingRect!! else region.rect
                        val isSelected = region.id == selectedRegionId
                        val rotation = if (isSelected) editingRotation ?: region.rotationDegrees else region.rotationDegrees

                        val corners = rotatedRectCorners(r, scale, rotation)
                        val cornerPoints = corners.map { it.second }
                        val regionPath = Path().apply {
                            moveTo(cornerPoints[0].x, cornerPoints[0].y)
                            cornerPoints.drop(1).forEach { lineTo(it.x, it.y) }
                            close()
                        }

                        if (isSelected && panel != VisionPanel.SEARCH) {
                            clipPath(regionPath, ClipOp.Difference) {
                                drawRect(Color(0x58070B22), Offset.Zero, imageSize)
                            }
                        }
                        drawPath(regionPath, Color(0xAC181633), style = Stroke(width = 3.dp.toPx()))
                        drawPath(regionPath, if (isSelected) Color.White else Color(c.accent), style = Stroke(width = 1.6.dp.toPx()))
                        if (isSelected && panel != VisionPanel.SEARCH) {
                            cornerPoints.forEach { corner ->
                                drawCircle(Color(0xFF564390), handleRadius + 1.dp.toPx(), corner)
                                drawCircle(Color.White, handleRadius, corner)
                            }
                            val topCenter = rotatedTopCenter(r, scale, rotation)
                            val rotateHandle = rotationHandlePosition(r, scale, rotation, imageSize)
                            drawLine(Color.White, topCenter, rotateHandle, 1.6.dp.toPx())
                            drawCircle(Color.White, 11.dp.toPx(), rotateHandle)
                            drawCircle(Color(0xFF17172F), 10.dp.toPx(), rotateHandle)
                            val radius = 5.dp.toPx()
                            drawArc(Color.White, 185f, 280f, false, rotateHandle - Offset(radius, radius),
                                Size(radius * 2, radius * 2), style = Stroke(1.5.dp.toPx()))
                        }
                    }

                    // Keep the boundary above the dimming layer and show only one outline during resize.
                    if (dragMode != DragMode.SEARCH_AREA) {
                        dialogRegion?.searchRect?.takeUnless {
                            isEntireScreenSearch(it, imageWidth, imageHeight, executionMode)
                        }?.let {
                            drawSearchArea(Offset(it.left * scale, it.top * scale),
                                Size(it.width() * scale, it.height() * scale), handles = panel == VisionPanel.SEARCH)
                        }
                    }

                    // Current drag rectangle
                    if ((dragMode == DragMode.DRAW || dragMode == DragMode.SEARCH_AREA) && dragStart != null && dragCurrent != null) {
                        val start = dragStart!!
                        val end = dragCurrent!!
                        val tl = Offset(minOf(start.x, end.x), minOf(start.y, end.y))
                        val sz = Size(abs(end.x - start.x), abs(end.y - start.y))
                        if (dragMode == DragMode.SEARCH_AREA) {
                            drawSearchArea(tl, sz, handles = true)
                        } else {
                            drawRect(Color.White, tl, sz, style = Stroke(width = 2.dp.toPx()))
                            drawRect(Color.White.copy(alpha = 0.15f), tl, sz)
                        }
                    }

                    // A search boundary may cross another target. Keep its number legible.
                    regions.forEachIndexed { index, region ->
                        if (region.id != selectedRegionId) {
                            val center = regionCenter(region.rect, scale)
                            drawCircle(Color(c.tint), radius = 12.dp.toPx(), center = center)
                            drawContext.canvas.nativeCanvas.drawText("${index + 1}", center.x, center.y + 4.sp.toPx(),
                                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                    color = c.ink; textSize = 12.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER
                                })
                        }
                    }
                }
            }

        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color(c.accent))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Loading capture...", color = Color(c.sub))
                }
            }
        }

        }
    }, footer = {
        when (panel) {
            VisionPanel.RUN -> CaptureButton("Done", Modifier.fillMaxWidth()) { close(true) }
            VisionPanel.CROP -> CaptureSave(regions.size, regions.isNotEmpty() && !isSaving, onRecapture, { open(VisionPanel.RUN) }) {
                if (isFlowMode && flowNodeId != null) viewModel.saveForFlowMode(flowNodeId, keepScreenshot, onSaved)
                else viewModel.savePreset(presetName, onSaved)
            }
            else -> ApplyRow({ close(false) }, if (panel == VisionPanel.SEARCH) "Cancel search area" else "Cancel",
                enabled = !custom || (dialogRegion?.searchRect != null &&
                    !isEntireScreenSearch(dialogRegion.searchRect, fullResWidth, fullResHeight, executionMode))) { close(true) }
        }
    }) { roomy ->
        if (panel == VisionPanel.RUN) {
            VisionRunSettings(executionMode, tapDispatchMode, hasTapRegion,
                regions.any { it.matchMode == VisionMatchMode.MOVING },
                viewModel::updateExecutionMode, viewModel::updateTapDispatchMode,
                keepScreenshot = keepScreenshot.takeIf { isFlowMode }, onKeepScreenshot = { keepScreenshot = it })
        } else VisionTargetControls(dialogRegion, regions.indexOfFirst { it.id == dialogRegion?.id } + 1, executionMode, panel,
            bitmap, fullResWidth, fullResHeight, viewModel, roomy, custom, { draw ->
                custom = draw
                if (!draw && dialogRegion != null) viewModel.updateRegionSearchRect(dialogRegion.id, Rect(0, 0, fullResWidth, fullResHeight))
            }, { open(it) }, { showDeleteConfirm = true })
    }

    if (isSaving) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {},
            properties = androidx.compose.ui.window.DialogProperties(
                dismissOnBackPress = false, dismissOnClickOutside = false
            )
        ) {
            Surface(shape = RoundedCornerShape(8.dp)) {
                Row(
                    modifier = Modifier.padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    Text("Saving preset...")
                }
            }
        }
    }
    saveError?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissSaveError,
            title = { Text("Preset not saved") },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissSaveError) { Text("OK") }
            }
        )
    }

    // --- Delete confirmation ---
    if (showDeleteConfirm && dialogRegion != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(c.base),
            title = { Text("Delete target?", color = Color(c.ink)) },
            text = { Text("This target will be removed.", color = Color(c.sub)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeRegion(dialogRegion.id)
                    showDeleteConfirm = false; close(true)
                    selectedRegionId = null
                }) { Text("Delete", color = Color(c.bad)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = Color(c.sub))
                }
            }
        )
    }
}

package com.autonion.automationcompanion.features.flow_automation.ui.editor.canvas

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.autonion.automationcompanion.ui.components.workspaceVector
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.tool
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorState
import com.autonion.automationcompanion.features.flow_automation.ui.editor.flowAppLabel
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Infinite canvas for the flow editor.
 *
 * All touch gestures are handled in a single unified pointer input:
 *  • Tap on output port → start / complete connection
 *  • Tap on node → select (or complete connection)
 *  • Tap on edge → select
 *  • Tap on empty → deselect
 *  • Drag on node → move node
 *  • Drag on empty → pan canvas
 *  • Pinch (2+ fingers) → zoom canvas
 */
@OptIn(ExperimentalTextApi::class)
@Composable
fun FlowCanvas(
    state: FlowEditorState,
    executionState: FlowExecutionState = FlowExecutionState.Idle,
    editorColors: FlowEditorColors = FlowEditorColors.Dark,
    onCanvasTransform: (Offset, Float) -> Unit,
    onNodeTap: (String) -> Unit,
    onNodeDragStart: (String) -> Unit = {},
    onNodeDrag: (String, NodePosition) -> Unit,
    onEdgeTap: (String) -> Unit,
    onCanvasTap: () -> Unit,
    onOutputPortTap: (String) -> Unit,
    onFailurePortTap: (String) -> Unit,
    onNodeDropForConnection: (String) -> Unit,
    onDragEndpoint: (Offset?) -> Unit = {},
    onEdgeCut: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    preview: Boolean = false
) {
    // Canvas transform state — kept as mutable state so gestures read latest values
    var zoom by remember { mutableFloatStateOf(state.canvasZoom) }
    var offset by remember { mutableStateOf(state.canvasOffset) }
    LaunchedEffect(state.canvasOffset, state.canvasZoom) {
        offset = state.canvasOffset
        zoom = state.canvasZoom
    }

    // Keep a ref to the LATEST graph & connection state so the gesture handler
    // (keyed on graph ID to avoid mid-drag restarts) always reads fresh data.
    val latestGraph by rememberUpdatedState(state.graph)
    val latestIsConnecting by rememberUpdatedState(state.isConnecting)

    val textMeasurer = rememberTextMeasurer()
    val context = LocalContext.current
    val packages = state.graph.nodes.mapNotNull { it.launchPackage() }.toSet()
    val icons = FlowNodeType.entries.associateWith { rememberVectorPainter(workspaceVector(it.tool.glyph)) }
    val crops = remember(state.graph.nodes) {
        state.graph.nodes.filterIsInstance<VisualTriggerNode>().map { it.templateImagePath }.filter { it.isNotBlank() }.distinct()
    }
    val thumbnails by produceState(emptyMap<String, ImageBitmap>(), crops) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            crops.mapNotNull { path ->
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(path, options)
                options.inSampleSize = (maxOf(options.outWidth, options.outHeight) / 128).coerceAtLeast(1)
                options.inJustDecodeBounds = false
                android.graphics.BitmapFactory.decodeFile(path, options)?.let { path to it.asImageBitmap() }
            }.toMap()
        }
    }
    val appLabels = remember(context, packages) {
        packages.associateWith(context.packageManager::flowAppLabel)
    }

    val recoveryLabels = remember(state.graph) {
        buildMap {
            for (edge in state.graph.edges) {
                if (!edge.isFailurePath) continue
                val next = state.graph.nodeById(edge.toNodeId) ?: continue
                if (state.graph.recoveryReturn(next, edge.fromNodeId) == null) continue
                val limit = (next as? RepeatNode)?.repeatCount
                put(edge.id, if (limit == null || limit == 0) "Retry ∞" else "Retry ×$limit")
            }
        }
    }

    // Marching-ants animation
    val isRunning = executionState is FlowExecutionState.Running
    val activeNodeId = (executionState as? FlowExecutionState.Running)?.currentNodeId

    // Static graphs must settle, including when returning from an overlay or saving a draft.
    val inf = if (isRunning || state.isConnecting) rememberInfiniteTransition(label = "marchingAnts") else null
    val dashPhase = inf?.animateFloat(
        0f, 20f,
        infiniteRepeatable(tween(600, easing = LinearEasing), RepeatMode.Restart),
        label = "dashPhase"
    )
    val glowAlpha = inf?.animateFloat(
        0.4f, 1f,
        infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glowAlpha"
    )

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(editorColors.canvasBg)
            // Key on the flow ID — the handler reads latestGraph via rememberUpdatedState
            // so it never restarts mid-drag when the graph changes.
        .then(if (preview) Modifier else Modifier
            .pointerInput(state.graph.id) {
                awaitEachGesture {
                    // 1. First finger down
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downScreen = down.position
                    val downCanvas = screenToCanvas(downScreen, offset, zoom)

                    // Hit-test using latest graph
                    val graph = latestGraph
                    val hitOutputPortId = findNodeOutputPort(graph.nodes, downCanvas)
                    val hitFailurePortId = findNodeFailurePort(graph.nodes, downCanvas)
                    val hitPortId = hitOutputPortId ?: hitFailurePortId

                    val hitNodeId = hitPortId ?: findNodeAt(graph.nodes, downCanvas)

                    // Capture initial node position for drag
                    val initPos: NodePosition? =
                        if (hitNodeId != null && hitPortId == null)
                            graph.nodeById(hitNodeId)?.position
                        else null

                    var isDrag = false
                    val threshold = viewConfiguration.touchSlop
                    var screenAccum = Offset.Zero
                    var canvasAccum = Offset.Zero
                    var pinched = false

                    // Track if this is a port-drag (for drag-to-connect)
                    var isPortDrag = false
                    // Track actual last screen position for accurate drop detection
                    var lastScreenPos = downScreen

                    // 2. Move/up loop
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        val allUp = ev.changes.all { it.changedToUp() }

                        if (allUp && ev.changes.size > 1) break
                        if (ev.changes.size >= 2) {
                            // ── Pinch zoom ──
                            pinched = true
                            val dz = ev.calculateZoom()
                            val dp = ev.calculatePan()
                            val nz = (zoom * dz).coerceIn(.01f, 3f)
                            val center = ev.calculateCentroid(useCurrent = false)
                            if (!center.isSpecified) continue
                            val no = center + dp - (center - offset) * (nz / zoom)
                            zoom = nz; offset = no
                            onCanvasTransform(no, nz)
                            ev.changes.forEach { it.consume() }
                        } else if (ev.changes.size == 1) {
                            val c = ev.changes.first()
                            val delta = c.positionChange()
                            lastScreenPos = c.position

                            if (!pinched && !isDrag && delta != Offset.Zero) {
                                screenAccum += delta
                                if (screenAccum.getDistance() > threshold) {
                                    isDrag = true
                                    canvasAccum = (screenAccum - delta) / zoom
                                    if (!pinched && initPos != null && hitNodeId != null) onNodeDragStart(hitNodeId)

                                    // If drag started on a port, enter port-drag mode
                                    if (hitPortId != null) {
                                        isPortDrag = true
                                        if (hitOutputPortId != null) onOutputPortTap(hitOutputPortId)
                                        else if (hitFailurePortId != null) onFailurePortTap(hitFailurePortId)
                                    }
                                }
                            }

                            if (isDrag && !pinched) {
                                if (isPortDrag) {
                                    // ── Port drag → update rubber-band endpoint ──
                                    val currentCanvas = screenToCanvas(c.position, offset, zoom)
                                    onDragEndpoint(currentCanvas)
                                    c.consume()
                                } else if (initPos != null && hitNodeId != null) {
                                    // ── Node drag ──

                                    canvasAccum += delta / zoom
                                    onNodeDrag(
                                        hitNodeId,
                                        snapToGrid(
                                            initPos.x + canvasAccum.x,
                                            initPos.y + canvasAccum.y
                                        )
                                    )
                                    c.consume()
                                } else {
                                    // ── Canvas pan ──
                                    offset += delta
                                    onCanvasTransform(offset, zoom)
                                    c.consume()
                                }
                            }
                        }

                        if (allUp) break
                    }

                    // 3. Handle release
                    if (isPortDrag) {
                        // Port drag released — use actual last finger position
                        val releaseCanvas = screenToCanvas(lastScreenPos, offset, zoom)
                        // Drop anywhere on a node to connect (full body + generous padding)
                        val dropNodeId = findNodeAt(latestGraph.nodes, releaseCanvas)
                            ?: findNodeNear(latestGraph.nodes, releaseCanvas)
                        if (dropNodeId != null) {
                            onNodeDropForConnection(dropNodeId)
                        } else {
                            // Dropped on empty space → cancel connection
                            onCanvasTap()
                        }
                        onDragEndpoint(null)
                    } else if (!isDrag && !pinched) {
                        // Tap detection (no drag, no pinch)
                        val connecting = latestIsConnecting
                        if (hitOutputPortId != null) {
                            if (connecting) onNodeDropForConnection(hitOutputPortId)
                            else onOutputPortTap(hitOutputPortId)
                        } else if (hitFailurePortId != null) {
                            if (connecting) onNodeDropForConnection(hitFailurePortId)
                            else onFailurePortTap(hitFailurePortId)
                        } else if (hitNodeId != null) {
                            if (connecting) onNodeDropForConnection(hitNodeId)
                            else onNodeTap(hitNodeId)
                        } else {
                            val edgeId = findEdgeAt(latestGraph, downCanvas)
                            if (edgeId != null) onEdgeTap(edgeId) else onCanvasTap()
                        }
                    }
                }
            }
        )
    ) {
        // Paint only the visible dots, keeping their phase stable while panning.
        val pitch = (NodeDimensions.GRID_SIZE * zoom).coerceAtLeast(12.dp.toPx())
        var x = offset.x % pitch
        while (x <= size.width) {
            var y = offset.y % pitch
            while (y <= size.height) {
                drawCircle(editorColors.gridLine, .85.dp.toPx(), Offset(x, y))
                y += pitch
            }
            x += pitch
        }
        withTransform({
            translate(offset.x, offset.y)
            scale(zoom, zoom, Offset.Zero)
        }) {


            // Edges
            state.graph.edges.forEach { edge ->
                val fn = state.graph.nodeById(edge.fromNodeId) ?: return@forEach
                val tn = state.graph.nodeById(edge.toNodeId) ?: return@forEach
                drawEdge(
                    edge, fn, tn,
                    isSelected = edge.id == state.selectedEdgeId,
                    isActive = isRunning && (edge.fromNodeId == activeNodeId || edge.toNodeId == activeNodeId),
                    dashPhase?.value ?: 0f, textMeasurer, recoveryLabels[edge.id], editorColors
                )
            }

            // Nodes
            state.graph.nodes.forEach { node ->
                drawNode(
                    node,
                    appLabel = node.launchPackage()?.let(appLabels::get),
                    isSelected = node.id == state.selectedNodeId,
                    isActive = node.id == activeNodeId,
                    glowAlpha?.value ?: 0f, textMeasurer, editorColors, icons.getValue(node.nodeType),
                    (node as? VisualTriggerNode)?.let { thumbnails[it.templateImagePath] }
                )
            }

            // Rubber-band line during drag connection
            val dragEnd = state.dragConnectionEndpoint
            val fromNodeId = state.connectFromNodeId
            if (state.isConnecting && dragEnd != null && fromNodeId != null) {
                val fromNode = state.graph.nodeById(fromNodeId)
                if (fromNode != null) {
                    val startPos = fromNode.output(state.connectFromFailurePort)
                    val lineColor = if (state.connectFromFailurePort)
                        NodeColors.EdgeFailure.copy(0.9f)
                    else
                        NodeColors.EdgeActive.copy(0.9f)

                    // Dashed rubber-band line
                    drawLine(
                        lineColor, startPos, dragEnd, 3f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), dashPhase?.value ?: 0f)
                    )
                    // Small dot at endpoint
                    drawCircle(lineColor, 8f, dragEnd)
                    drawCircle(Color.White, 4f, dragEnd)
                }
            }
        }
    }
}


internal data class GraphFrame(val offset: Offset, val zoom: Float)

/** Graph units are persisted independently of window size and display density. */
internal fun FlowGraph.frame(size: Size, density: Float, preview: Boolean = false): GraphFrame {
    if (nodes.isEmpty() || size.isEmpty()) return GraphFrame(Offset.Zero, 1f)
    val left = nodes.minOf { it.position.x }
    val top = nodes.minOf { it.position.y }
    val width = nodes.maxOf { it.position.x } + NodeDimensions.WIDTH - left
    val height = nodes.maxOf { it.position.y } + NodeDimensions.HEIGHT - top
    val scale = minOf(246f * density / NodeDimensions.WIDTH, size.width / (width + 180f),
        size.height / (height + 130f)).coerceIn(.01f, 3f)
    val start = ((size.height - height * scale) / 2).coerceAtLeast(0f)
    return GraphFrame(Offset((size.width - width * scale) / 2 - left * scale,
        (if (preview) start else minOf(32f * density, start)) - top * scale), scale)
}

/** A long graph can fit mathematically yet be too small to operate. Fit remains available explicitly. */
internal fun FlowGraph.openingFrame(size: Size, density: Float, fit: GraphFrame, selectedId: String?): GraphFrame {
    if (size.isEmpty() || fit.zoom * NodeDimensions.WIDTH >= 136f * density) return fit
    val focus = selectedId?.let(::nodeById) ?: findStartNode() ?: nodes.firstOrNull() ?: return fit
    val zoom = minOf(200f * density / NodeDimensions.WIDTH, size.width / (NodeDimensions.WIDTH + 140f),
        size.height / (NodeDimensions.HEIGHT + 100f)).coerceIn(.01f, 3f)
    val margin = (size.height - NodeDimensions.HEIGHT * zoom) / 2
    val top = if (focus.id == selectedId) margin else minOf(24f * density, margin)
    return GraphFrame(Offset(size.width / 2 - (focus.position.x + NodeDimensions.WIDTH / 2) * zoom,
        top - focus.position.y * zoom), zoom)
}

@Composable
internal fun FlowPreview(graph: FlowGraph) {
    BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))) {
        val frame = graph.frame(Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
            androidx.compose.ui.platform.LocalDensity.current.density, preview = true)
        FlowCanvas(FlowEditorState(graph, canvasOffset = frame.offset, canvasZoom = frame.zoom),
            editorColors = flowEditorColors(), preview = true, onCanvasTransform = { _, _ -> },
            onNodeTap = {}, onNodeDrag = { _, _ -> }, onEdgeTap = {}, onCanvasTap = {},
            onOutputPortTap = {}, onFailurePortTap = {}, onNodeDropForConnection = {})
    }
}

private fun FlowNode.launchPackage(): String? = when (this) {
    is StartNode -> appPackageName
    is LaunchAppNode -> appPackageName
    else -> null
}?.takeIf { it.isNotBlank() }

private fun DrawScope.drawNode(
    node: FlowNode, appLabel: String?, isSelected: Boolean, isActive: Boolean,
    glowAlpha: Float, textMeasurer: TextMeasurer, colors: FlowEditorColors,
    icon: Painter, thumbnail: ImageBitmap?
) {
    val x = node.position.x; val y = node.position.y
    val w = NodeDimensions.WIDTH; val h = NodeDimensions.HEIGHT
    val r = NodeDimensions.CORNER_RADIUS
    val cr = androidx.compose.ui.geometry.CornerRadius(r)
    val dark = colors == FlowEditorColors.Dark
    val accent = when (node) {
        is StartNode, is LaunchAppNode -> if (dark) Color(0xFF81E5C1) else Color(0xFF16715F)
        is GestureNode, is RepeatNode -> if (dark) Color(0xFFFFBC8D) else Color(0xFFA3542A)
        is InputNode, is VisualTriggerNode -> if (dark) Color(0xFFC4AFFF) else Color(0xFF6147AA)
        else -> if (dark) Color(0xFF94C6FF) else Color(0xFF285FAC)
    }
    if (isActive) {
        val glowRadius = r + 16f
        drawRoundRect(
            accent.copy(alpha = glowAlpha * 0.4f),
            Offset(x - 16f, y - 16f), Size(w + 32f, h + 32f),
            androidx.compose.ui.geometry.CornerRadius(glowRadius),
        )
        drawRoundRect(
            accent.copy(alpha = glowAlpha * 0.6f),
            Offset(x - 8f, y - 8f), Size(w + 16f, h + 16f),
            androidx.compose.ui.geometry.CornerRadius(r + 4f),
        )
    }
    val body = if (!isSelected) colors.nodeBodyBg else if (dark) Color(0xFF312F50) else Color(0xFFE8E7FF)
    drawRoundRect(colors.nodeShadow.copy(alpha = .12f), Offset(x, y + 6f), Size(w, h), cr)
    drawRoundRect(body, Offset(x, y), Size(w, h), cr)
    drawRoundRect(if (isSelected) colors.accentTeal else colors.nodeBorderBg, Offset(x, y), Size(w, h), cr,
        style = Stroke(if (isSelected) 4f else 2f))
    val mid = y + h / 2
    drawRoundRect(accent.copy(.11f), Offset(x + 28, mid - 44), Size(88f, 88f), androidx.compose.ui.geometry.CornerRadius(20f))
    if (thumbnail != null) {
        val ratio = 88f / maxOf(thumbnail.width, thumbnail.height)
        val img = IntSize((thumbnail.width * ratio).toInt().coerceAtLeast(1), (thumbnail.height * ratio).toInt().coerceAtLeast(1))
        drawImage(thumbnail, dstOffset = IntOffset((x + 72).toInt() - img.width / 2, mid.toInt() - img.height / 2), dstSize = img)
    } else translate(x + 44, mid - 28) { with(icon) { draw(Size(56f, 56f)) } }
    fun label(text: String, px: Float, center: Float, color: Color, bold: FontWeight) {
        val layout = textMeasurer.measure(AnnotatedString(text), TextStyle(color, fontSize = px.toSp(), fontWeight = bold),
            maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = 350))
        drawText(layout, topLeft = Offset(x + 136, center - layout.size.height / 2))
    }
    val warn = node.configurationWarning() != null
    label(node.nodeType.tool.title, 26f, mid - 28, accent, FontWeight.Medium)
    val title = if (node is StartNode && !appLabel.isNullOrBlank() && node.label == "Start") "Open $appLabel" else node.label
    label(title, 34f, mid + 20, colors.titleText, FontWeight.SemiBold)
    if (warn) drawCircle(colors.warningText, 10f, Offset(x + w - 40, mid))
    else repeat(3) { drawCircle(colors.panelDimText, 3.5f, Offset(x + w - 59 + 13 * it, mid)) }
    fun port(pos: Offset, color: Color) {
        drawCircle(colors.canvasBg, 15f, pos)
        drawCircle(color, 11f, pos, style = Stroke(4f))
    }
    if (node !is StartNode) port(node.input(), colors.panelDimText)
    port(node.output(false), colors.connectionIndicatorBg)
    if (node.hasFailurePort()) port(node.output(true), colors.warningText)
}

private fun FlowNode.input() = Offset(position.x + NodeDimensions.WIDTH / 2, position.y)
private fun FlowNode.output(failure: Boolean) = if (failure)
    Offset(position.x + NodeDimensions.WIDTH / 2 + 128f, position.y + NodeDimensions.HEIGHT)
else Offset(position.x + NodeDimensions.WIDTH / 2, position.y + NodeDimensions.HEIGHT)

private fun FlowNode.hasFailurePort() = this !is DelayNode && this !is LaunchAppNode && this !is RepeatNode

/** Rendering and touch detection deliberately use the same curve, including return loops. */
private fun FlowEdge.route(from: FlowNode, to: FlowNode): Path {
    val a = from.output(isFailurePath)
    val b = to.input()
    val bend = ((b.y - a.y) / 2).coerceAtLeast(52f)
    return Path().apply {
        moveTo(a.x, a.y)
        if (b.y <= a.y) {
            val outer = maxOf(from.position.x, to.position.x) + NodeDimensions.WIDTH + 56
            cubicTo(a.x, a.y + 82, outer, a.y + 82, outer, a.y)
            lineTo(outer, b.y)
            cubicTo(outer, b.y - 82, b.x, b.y - 82, b.x, b.y)
        } else {
            cubicTo(a.x, a.y + bend,
                b.x, b.y - bend, b.x, b.y)
        }
    }
}

private fun DrawScope.drawEdge(
    edge: FlowEdge, fromNode: FlowNode, toNode: FlowNode,
    isSelected: Boolean, isActive: Boolean,
    dashPhase: Float, textMeasurer: TextMeasurer, retryLabel: String?, colors: FlowEditorColors
) {
    val col = when {
        isSelected -> colors.accentTeal
        isActive -> NodeColors.EdgeActive
        edge.isFailurePath -> colors.warningText
        else -> if (colors == FlowEditorColors.Dark) Color(0xFF94A8C7) else Color(0xFF657595)
    }
    val caption = when {
        edge.isFailurePath && retryLabel != null -> "If missing · $retryLabel"
        edge.isFailurePath && (edge.condition is EdgeCondition.IfNotImageFound ||
            fromNode.isRecordedInteraction() && fromNode.conditionTarget != null) ->
            listOfNotNull(if (fromNode is ClipboardNode) "Empty" else "If missing", retryLabel).joinToString(" · ")
        !isSelected && edge.condition is EdgeCondition.WaitSeconds -> null
        else -> edgeConditionLabel(edge)
    }
    val path = edge.route(fromNode, toNode)
    drawStyledEdgePath(path, col, isSelected, isActive, edge.isFailurePath, dashPhase)
    val measure = PathMeasure().apply { setPath(path, false) }
    val tip = measure.getPosition((measure.length - 17).coerceAtLeast(0f))
    drawArrowhead(tip, measure.getPosition((measure.length - 34).coerceAtLeast(0f)), col)
    caption?.let { drawEdgeLabel(it, measure.getPosition(measure.length / 2), col, textMeasurer, colors) }
}

/** Styled edge path: solid for success, dashed for failure. */
private fun DrawScope.drawStyledEdgePath(
    p: Path, col: Color, isSelected: Boolean, isActive: Boolean,
    isFailure: Boolean, dashPhase: Float
) {
    if (isActive) {
        drawPath(p, col.copy(.25f), style = Stroke(8f, cap = StrokeCap.Round))
        drawPath(p, col, style = Stroke(4f, cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), dashPhase)))
    } else if (isFailure) {
        // Dashed line for failure paths
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
        if (isSelected) {
            drawPath(p, col.copy(.2f), style = Stroke(8f, cap = StrokeCap.Round, pathEffect = dashEffect))
        }
        drawPath(p, col, style = Stroke(if (isSelected) 4f else 3f, cap = StrokeCap.Round, pathEffect = dashEffect))
    } else {
        // Solid line for success paths
        if (isSelected) {
            drawPath(p, col.copy(.2f), style = Stroke(8f, cap = StrokeCap.Round))
        }
        drawPath(p, col, style = Stroke(if (isSelected) 4f else 3f, cap = StrokeCap.Round))
    }
}

/** Draw a label badge near an edge. */
@OptIn(ExperimentalTextApi::class)
private fun DrawScope.drawEdgeLabel(
    label: String, position: Offset, col: Color, textMeasurer: TextMeasurer, colors: FlowEditorColors
) {
    val lr = textMeasurer.measure(
        AnnotatedString(label),
        TextStyle(colors.panelText, fontSize = 26f.toSp(), fontWeight = FontWeight.Medium),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = NodeDimensions.WIDTH.toInt())
    )
    val lo = Offset(position.x - lr.size.width / 2f, position.y - lr.size.height / 2f)
    drawRoundRect(
        colors.panelBg,
        Offset(lo.x - 8f, lo.y - 4f),
        Size(lr.size.width + 16f, lr.size.height + 8f),
        androidx.compose.ui.geometry.CornerRadius(10f)
    )
    drawRoundRect(
        col.copy(alpha = 0.3f),
        Offset(lo.x - 8f, lo.y - 4f),
        Size(lr.size.width + 16f, lr.size.height + 8f),
        androidx.compose.ui.geometry.CornerRadius(10f),
        style = Stroke(1.5f)
    )
    drawText(lr, topLeft = lo)
}

private fun DrawScope.drawArrowhead(tip: Offset, from: Offset, color: Color) {
    val a = atan2(tip.y - from.y, tip.x - from.x); val l = 14f; val ha = Math.toRadians(30.0).toFloat()
    drawPath(Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x - l * cos(a - ha), tip.y - l * sin(a - ha))
        lineTo(tip.x - l * cos(a + ha), tip.y - l * sin(a + ha)); close()
    }, color)
}

// ─── Hit Testing ─────────────────────────────────────────────────────────────

private fun findNodeAt(nodes: List<FlowNode>, pos: Offset) =
    nodes.lastOrNull { Rect(it.position.x, it.position.y, it.position.x + NodeDimensions.WIDTH, it.position.y + NodeDimensions.HEIGHT).contains(pos) }?.id

/** Expanded hit area for drop targets — 20px padding around the node body. */
private fun findNodeNear(nodes: List<FlowNode>, pos: Offset): String? {
    val pad = 20f
    return nodes.lastOrNull {
        Rect(
            it.position.x - pad, it.position.y - pad,
            it.position.x + NodeDimensions.WIDTH + pad, it.position.y + NodeDimensions.HEIGHT + pad
        ).contains(pos)
    }?.id
}


private fun findNodeOutputPort(nodes: List<FlowNode>, pos: Offset) =
    nodes.lastOrNull { (pos - it.output(false)).getDistance() < NodeDimensions.PORT_HIT_RADIUS }?.id

private fun findNodeFailurePort(nodes: List<FlowNode>, pos: Offset) =
    nodes.lastOrNull { it.hasFailurePort() && (pos - it.output(true)).getDistance() < NodeDimensions.PORT_HIT_RADIUS }?.id

private fun findEdgeAt(graph: FlowGraph, pos: Offset): String? =
    graph.edges.lastOrNull { edge ->
        val from = graph.nodeById(edge.fromNodeId) ?: return@lastOrNull false
        val to = graph.nodeById(edge.toNodeId) ?: return@lastOrNull false
        val path = PathMeasure().apply { setPath(edge.route(from, to), false) }
        val steps = (path.length / 24).toInt().coerceIn(12, 300)
        (0..steps).any { (pos - path.getPosition(path.length * it / steps)).getDistance() < 34f }
    }?.id

private fun screenToCanvas(screen: Offset, canvasOffset: Offset, zoom: Float) = (screen - canvasOffset) / zoom

private fun snapToGrid(x: Float, y: Float): NodePosition {
    val g = NodeDimensions.GRID_SIZE
    return NodePosition((x / g).toInt() * g, (y / g).toInt() * g)
}

private fun edgeConditionLabel(edge: FlowEdge): String? {
    if (edge.isFailurePath) return "On failure"
    return when (val c = edge.condition) {
        null -> null; is EdgeCondition.Always -> null
        is EdgeCondition.WaitSeconds -> "Wait ${c.seconds}s"
        is EdgeCondition.IfTextContains -> "Contains text"
        is EdgeCondition.IfNotTextContains -> "Excludes text"
        is EdgeCondition.IfContextEquals -> "= ${c.key}"
        is EdgeCondition.IfNotContextEquals -> "≠ ${c.key}"
        is EdgeCondition.IfImageFound -> "Found"
        is EdgeCondition.IfNotImageFound -> "Missing"
        is EdgeCondition.Retry -> "↻ ×${c.maxAttempts}"
        is EdgeCondition.Else -> "otherwise"
        is EdgeCondition.StopExecution -> "Stop"
    }
}

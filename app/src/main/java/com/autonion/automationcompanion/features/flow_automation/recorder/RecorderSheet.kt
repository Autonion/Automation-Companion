package com.autonion.automationcompanion.features.flow_automation.recorder

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import com.autonion.automationcompanion.ui.components.Workspace
import com.autonion.automationcompanion.ui.components.panels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import kotlinx.coroutines.delay
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode

private val darkPalette = darkColorScheme(
    primary = Color(0xFFC4B6FF), onPrimary = Color(0xFF141420), primaryContainer = Color(0xFF332F50),
    onPrimaryContainer = Color(0xFFF7F7FF), surface = Color(0xFF141420), onSurface = Color(0xFFF7F7FF),
    onSurfaceVariant = Color(0xFFB4B6CA), surfaceContainerHigh = Color(0xFF27283D),
    surfaceContainerLow = Color(0xFF10111C), outlineVariant = Color(0xFF393A52), outline = Color(0xFF74718F),
    tertiary = Color(0xFF79EAD5), tertiaryContainer = Color(0xFF1F4343)
)
private val lightPalette = lightColorScheme(
    primary = Color(0xFF6246A3), onPrimary = Color.White, primaryContainer = Color(0xFFEAE4FF),
    onPrimaryContainer = Color(0xFF34285A), surface = Color(0xFFF8FAFF), onSurface = Color(0xFF1D2139),
    onSurfaceVariant = Color(0xFF525B76), surfaceContainerHigh = Color(0xFFEBEDFA),
    surfaceContainerLow = Color.White, outlineVariant = Color(0xFFCED3E7), outline = Color(0xFF777D99),
    tertiary = Color(0xFF006B60), tertiaryContainer = Color(0xFFCDEFEA)
)

private val paper @Composable get() = MaterialTheme.colorScheme.surface
private val ink @Composable get() = MaterialTheme.colorScheme.onSurface
private val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
private val accent @Composable get() = MaterialTheme.colorScheme.primary
private val mint @Composable get() = MaterialTheme.colorScheme.tertiary
private val tile @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
private val line @Composable get() = MaterialTheme.colorScheme.outlineVariant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordWithAssistanceButton(onClick: () -> Unit) {
    val label = stringResource(R.string.flow_recorder_record_with_assistance)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Start),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        FloatingActionButton(
            onClick = onClick,
            modifier = Modifier.semantics { contentDescription = label },
            shape = CircleShape,
            containerColor = paper
        ) {
            TraceOrb(Modifier.size(56.dp), circular = true)
        }
    }
}

@Composable
private fun Eyebrow(text: String) {
    Text(text, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, lineHeight = 16.sp,
        letterSpacing = 1.3.sp)
}

// The model picker, progress and review can all replace one another during the entrance
// animation. Keep one bottom-aligned window so height changes never select a hidden anchor.
@Composable
private fun RecorderDialog(dismiss: () -> Unit, body: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    Dialog(onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().clickable(
                interactionSource = null, indication = null, onClick = dismiss
            ).clearAndSetSemantics {})
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                Workspace(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) { space ->
                    // Keep one dialog composition when the hinge appears or the keyboard
                    // resizes it. Prefer the larger usable pane, with a gap at the crease.
                    val end = space.second ?: 0.dp
                    val before = space.first ?: 0.dp
                    val margin = 8.dp
                    val pane = when {
                        space.first == null -> Modifier
                        space.tabletop && before > space.height - end ->
                            Modifier.padding(bottom = space.height - before + margin)
                        space.tabletop -> Modifier.padding(top = end + margin)
                        before > space.width - end -> Modifier.absolutePadding(right = space.width - before + margin)
                        else -> Modifier.absolutePadding(left = end + margin)
                    }
                    Box(Modifier.fillMaxSize().then(pane), contentAlignment = Alignment.BottomCenter) {
                        Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth(), color = paper,
                            contentColor = ink, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
                            Box(Modifier.navigationBarsPadding()) { body() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecorderSheet(
    dismiss: () -> Unit,
    reviewing: Boolean,
    manual: Boolean,
    busy: Boolean,
    pickingModel: Boolean,
    content: @Composable ColumnScope.() -> Unit,
    confirm: @Composable () -> Unit,
    alternatives: @Composable ColumnScope.() -> Unit
) {
    val scroll = rememberScrollState()
    LaunchedEffect(reviewing, manual, pickingModel, busy) { scroll.scrollTo(0) }
    val onDismiss by rememberUpdatedState(dismiss)
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkPalette else lightPalette) {
        RecorderDialog(dismiss) {
            Column(
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(
                    if (isSystemInDarkTheme()) Color(0xFF222237) else Color(0xFFECEBFF), paper, paper)))
                    .verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(Modifier.fillMaxWidth().height(24.dp).pointerInput(Unit) {
                    var distance = 0f
                    detectVerticalDragGestures(onDragStart = { distance = 0f },
                        onDragEnd = { if (distance > 64.dp.toPx()) onDismiss() }) { change, dy ->
                        change.consume()
                        distance += dy
                    }
                }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(42.dp, 4.dp).background(Color(0xFF63617E), CircleShape))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TraceOrb(Modifier.size(46.dp), when {
                        busy -> TraceExpression.SEARCHING
                        reviewing -> TraceExpression.FOUND
                        else -> TraceExpression.READY
                    })
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).semantics { heading() }) {
                        Eyebrow(when {
                            pickingModel -> "THIS RECORDING"
                            manual -> "MANUAL RECORDING"
                            else -> "FLOW BUILDER"
                        })
                        Text(when {
                            pickingModel -> "Choose an assistant"
                            reviewing -> "Review your flow"
                            busy -> "Reviewing your request"
                            manual -> "Choose an app"
                            else -> stringResource(R.string.flow_recorder_record_with_assistance)
                        }, style = MaterialTheme.typography.titleMedium, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = dismiss) {
                        Icon(painterResource(R.drawable.flow_close), stringResource(R.string.flow_recorder_return_to_flow_builder),
                            Modifier.size(21.dp), tint = muted)
                    }
                }
                content()
                confirm()
                alternatives()
            }
        }
    }
}

private val RecorderModel.location get() = when (mode) {
    InferenceMode.LOCAL_SLM -> "On device"
    InferenceMode.SERVER_LLM -> "Ollama"
    InferenceMode.CLOUD_API -> "Cloud"
}
private val RecorderModel.displayName get() = if (mode == InferenceMode.LOCAL_SLM)
    java.io.File(model).nameWithoutExtension else model

/** Saved configuration is not evidence that the server or the selected model is available. */
@Composable
private fun RecorderModel.availability(): String {
    if (mode != InferenceMode.SERVER_LLM) return location
    val engine = LocalServerLLMEngine.getInstance(LocalContext.current)
    val owner = LocalLifecycleOwner.current
    val status by engine.connectionStatus.collectAsState()
    val models by engine.availableModels.collectAsState()
    var checked by remember(this, owner) { mutableStateOf(false) }
    LaunchedEffect(this, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            checked = false
            while (true) {
                engine.checkModel(endpoint, model)
                checked = true
                delay(15000)
            }
        }
    }
    return when {
        !checked || status == ServerConnectionStatus.CONNECTING -> "Ollama · Checking…"
        status != ServerConnectionStatus.CONNECTED || engine.serverUrl.value != endpoint -> "Ollama · Offline"
        model !in models -> "Ollama · Model unavailable"
        else -> "Ollama · Connected"
    }
}

@Composable
internal fun RecorderPrompt(value: String, enabled: Boolean, model: RecorderModel?, choose: (() -> Unit)?, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val title = stringResource(R.string.flow_recorder_describe_your_flow)
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, shape)
        .border(1.dp, if (focused) accent else MaterialTheme.colorScheme.outline, shape).padding(12.dp)) {
        Box(Modifier.padding(horizontal = 4.dp)) { Eyebrow(title.uppercase()) }
        BasicTextField(
            value = value, onValueChange = onChange, enabled = enabled,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .padding(horizontal = 4.dp, vertical = 10.dp).semantics { contentDescription = title },
            minLines = 2, maxLines = 6, cursorBrush = SolidColor(accent),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text("Open YouTube and search for One Piece", color = muted)
                    inner()
                }
            }
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (choose != null) {
                val location = model?.availability()
                val name = model?.displayName ?: "Connect assistant"
                Box(Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                    if (model != null) contentDescription = "$name · $location"
                }.clickable(enabled = enabled,
                    onClickLabel = "Choose an assistant", onClick = choose), contentAlignment = Alignment.CenterStart) {
                    Row(Modifier.background(tile, RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                            if (location != null) Text(location, style = MaterialTheme.typography.labelSmall,
                                color = when (location) {
                                    "Ollama · Offline", "Ollama · Model unavailable" ->
                                        if (isSystemInDarkTheme()) Color(0xFFFFC483) else Color(0xFF834A05)
                                    "Ollama · Connected" -> mint
                                    else -> muted
                                })
                        }
                        Icon(painterResource(R.drawable.flow_down), null, Modifier.padding(start = 6.dp).size(16.dp), tint = muted)
                    }
                }
            } else Spacer(Modifier.weight(1f))
            IconButton(onClick = { focus.requestFocus() }, enabled = enabled) {
                Icon(painterResource(R.drawable.flow_pen), "Edit request", Modifier.size(19.dp), tint = muted)
            }
        }
    }
}

@Composable
internal fun RecorderModels(current: RecorderModel?, options: List<RecorderModel>, settings: () -> Unit,
                            select: (RecorderModel) -> Unit, cancel: () -> Unit) {
    var selected by remember { mutableStateOf<RecorderModel?>(null) }
    val next = selected
    if (next == null) {
        RecorderNote("Choose a model for this recording. Your default assistant won’t change.")
        options.forEach { model ->
            Surface(onClick = { if (model == current) cancel() else selected = model },
                color = tile, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, line)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(model.displayName, fontWeight = FontWeight.Medium)
                        RecorderNote(model.availability() + (if (model.endpoint.isBlank()) "" else " · ${model.destination}"))
                    }
                    if (model == current) Icon(painterResource(R.drawable.flow_check), "Current assistant", tint = mint)
                }
            }
        }
        TextButton(onClick = settings) { Text(stringResource(R.string.flow_recorder_assistant_settings)) }
        TextButton(onClick = cancel) { Text("Cancel") }
    } else {
        Text("Switch to ${next.displayName}?", style = MaterialTheme.typography.titleLarge)
        RecorderPrivacy(if (next.endpoint.isBlank()) "Future requests will run on this device."
            else "Future requests may send your words, current step, visible labels, roles, positions and IDs to " +
                "${next.destination}. These may contain personal data. Images and chat history stay on this device.")
        RecorderAction("Use for this recording", true) { select(next) }
        TextButton(onClick = { selected = null }) { Text("Keep current assistant") }
    }
}

@Composable
internal fun RecorderAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(15.dp)
    val brush = if (isSystemInDarkTheme()) Brush.horizontalGradient(listOf(accent, Color(0xFFAAA3FF))) else panels.action
    Button(onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .then(if (enabled) Modifier.background(brush, shape) else Modifier),
        shape = shape, colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onPrimary),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Spacer(Modifier.size(20.dp))
        Text(label, Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
        Icon(painterResource(R.drawable.flow_arrow), null, Modifier.size(20.dp))
    }
}

@Composable
internal fun RecorderPrivacy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(R.drawable.flow_shield), null, Modifier.size(17.dp), tint = mint)
        RecorderNote(text)
    }
}

@Composable
internal fun RecorderDivider() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        HorizontalDivider(Modifier.weight(1f))
        RecorderNote("or")
        HorizontalDivider(Modifier.weight(1f))
    }
}

@Composable
internal fun ShowOnScreenOption(connected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        color = tile, border = BorderStroke(1.dp, line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.flow_scan), null, Modifier.size(20.dp), tint = mint)
            }
            Column(Modifier.weight(1f)) {
                Text("Show me on screen", style = MaterialTheme.typography.titleSmall)
                RecorderNote(if (connected) "Point to a control in a supported app, then review the step."
                    else stringResource(R.string.flow_recorder_accessibility_notice))
            }
        }
    }
}

@Composable
internal fun RecorderNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = muted)
}

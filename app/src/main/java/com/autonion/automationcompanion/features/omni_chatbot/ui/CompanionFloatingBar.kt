package com.autonion.automationcompanion.features.omni_chatbot.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.autonion.automationcompanion.features.omni_chatbot.companion.GuideDevice
import com.autonion.automationcompanion.ui.components.*
import kotlin.math.roundToInt

@Composable
internal fun CompanionFloatingBar(state: GuideReaderState, close: () -> Unit) {
    val script = checkNotNull(state.guide)
    val step = state.step
    val mini = state.view == GuideView.Minimized
    val count = "${state.index + 1} / ${state.topic.steps.size}"
    // Store placement as fractions so resizing, rotating or minimizing keeps the handle reachable.
    var horizontal by rememberSaveable { mutableFloatStateOf(1f) }
    var vertical by rememberSaveable { mutableFloatStateOf(-1f) }
    Workspace(Modifier.fillMaxSize().safeDrawingPadding(), includeFlatFold = true) { size ->
        size.GuidePane {
            BoxWithConstraints(Modifier.fillMaxSize().padding(10.dp)) {
                var measured by remember { mutableStateOf(IntSize.Zero) }
                val right = (constraints.maxWidth - measured.width).coerceAtLeast(0).toFloat()
                val bottom = (constraints.maxHeight - measured.height).coerceAtLeast(0).toFloat()
                val clearance = with(LocalDensity.current) { if (maxHeight >= 480.dp) 78.dp.toPx() else 0f }
                fun origin() = Offset(horizontal * right,
                    if (vertical < 0) (bottom - clearance).coerceAtLeast(0f) else bottom * vertical)
                val drag = Modifier.pointerInput(right, bottom, clearance) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        val next = origin() + delta
                        if (right > 0f) horizontal = (next.x / right).coerceIn(0f, 1f)
                        if (bottom > 0f) vertical = (next.y / bottom).coerceIn(0f, 1f)
                    }
                }
                val position = Modifier.absoluteOffset {
                    val p = origin()
                    IntOffset(p.x.roundToInt(), p.y.roundToInt())
                }.onSizeChanged { measured = it }
                if (mini) {
                    Surface(onClick = { state.view = GuideView.Floating },
                        modifier = position.widthIn(max = 245.dp).then(drag),
                        color = guidePanel, contentColor = panels.ink, shadowElevation = 8.dp,
                        shape = RoundedCornerShape(30.dp), border = BorderStroke(1.dp, panels.edge)) {
                        Row(Modifier.heightIn(min = 54.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GuideIcon(script, Modifier.size(22.dp))
                            Text(script.featureName, Modifier.weight(1f, fill = false), fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(count, color = panels.sub, fontSize = 13.sp)
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Resume walkthrough", Modifier.size(18.dp))
                        }
                    }
                } else {
                    val short = maxHeight < 400.dp
                    Surface(modifier = position.widthIn(max = 370.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp), color = guidePanel, contentColor = panels.ink,
                        border = BorderStroke(1.dp, panels.edge), shadowElevation = 9.dp) {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).heightIn(min = 48.dp).then(drag),
                                    verticalArrangement = Arrangement.Center) {
                                    Spacer(Modifier.align(Alignment.CenterHorizontally).size(42.dp, 4.dp)
                                        .background(panels.edge, RoundedCornerShape(2.dp)))
                                    Text(script.featureName, Modifier.padding(top = 5.dp),
                                        fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton({ state.view = GuideView.Minimized }) {
                                    Icon(Icons.Rounded.Remove, "Minimize walkthrough")
                                }
                                IconButton(close) { Icon(Icons.Rounded.Close, "Close walkthrough") }
                            }
                            key(step) {
                                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                                    .clickable(onClickLabel = "Expand walkthrough") { state.view = GuideView.Step },
                                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (step.device != GuideDevice.Phone) GuideDeviceLabel(step)
                                    GuideScreenshot(step, Modifier.fillMaxWidth().height(if (short) 92.dp else 116.dp)
                                        .clickable(onClickLabel = "See full screenshot") { state.preview = true })
                                    Text(step.title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
                                    Text(step.instruction, fontSize = 14.sp, lineHeight = 20.sp, color = panels.sub)
                                }
                            }
                            Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (state.index > 0) {
                                    IconButton({ state.select(state.index - 1) }) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous step")
                                    }
                                }
                                FilledTonalButton({ state.view = GuideView.Index }, Modifier.weight(1.15f).heightIn(min = 50.dp),
                                    contentPadding = PaddingValues(4.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(guideAccent.copy(.12f), guideAccent)) {
                                    Icon(Icons.AutoMirrored.Rounded.List, "All steps", Modifier.size(18.dp))
                                    Text("  $count", fontSize = 14.sp)
                                }
                                GuideNext(state, close, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.autonion.automationcompanion.features.omni_chatbot.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.features.omni_chatbot.companion.*
import com.autonion.automationcompanion.ui.components.panels

@Composable
private fun GuideHeader(script: WalkthroughScript, state: GuideReaderState, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GuideSymbol(script)
        Text(script.featureName, Modifier.weight(1f).padding(start = 10.dp),
            fontWeight = FontWeight.SemiBold, lineHeight = 21.sp, fontSize = 16.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (state.inFeature) {
            IconButton({ state.view = GuideView.Floating }) {
                Icon(Icons.Rounded.PictureInPictureAlt, "Return to floating guide")
            }
        }
        IconButton(close) {
            Icon(Icons.Rounded.Close, if (state.inFeature) "Close walkthrough" else "All walkthroughs")
        }
    }
}

@Composable
internal fun GuideIndex(state: GuideReaderState, split: Boolean, close: () -> Unit) {
    val script = checkNotNull(state.guide)
    val topic = state.topic
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 510.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            GuideHeader(script, state, close)
            key(topic) {
                val list = rememberLazyListState()
                LaunchedEffect(state.index, split) {
                    val target = state.index + 1
                    val viewport = list.layoutInfo
                    if (split && viewport.visibleItemsInfo.none {
                            it.index == target && it.offset >= viewport.viewportStartOffset &&
                                it.offset + it.size <= viewport.viewportEndOffset
                        }) {
                        list.scrollToItem(target)
                    }
                }
                LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(5.dp),
                    contentPadding = PaddingValues(bottom = 18.dp)) {
                    item {
                        Column(Modifier.padding(vertical = 12.dp)) {
                            GuideLabel("ALL STEPS")
                            Text(topic.title, Modifier.padding(top = 5.dp).semantics { heading() },
                                fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    itemsIndexed(topic.steps) { index, step ->
                        GuideListRow(step.title, index == state.index && split, { state.select(index) }) {
                            Text((index + 1).toString().padStart(2, '0'), fontSize = 14.sp,
                                color = guideAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (state.related) {
                        item {
                            GuideListRow("Back to ${script.featureName}", false, state::mainSteps) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = guideAccent)
                            }
                        }
                    } else if (script.related.isNotEmpty()) {
                        item { GuideLabel("MORE TO TRY", Modifier.padding(top = 17.dp, bottom = 6.dp)) }
                        itemsIndexed(script.related) { index, extra ->
                            GuideListRow(extra.title, false, { state.openTopic(index) }) {
                                GuideIcon(script, Modifier.size(21.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideListRow(
    title: String, active: Boolean, click: () -> Unit, leading: @Composable () -> Unit
) {
    Surface(onClick = click, modifier = Modifier.fillMaxWidth().semantics { selected = active },
        color = if (active) guideAccent.copy(.18f) else guidePanel,
        contentColor = panels.ink, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(34.dp)) { leading() }
            Text(title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = if (active) guideAccent else panels.muted)
        }
    }
}

@Composable
internal fun GuidePage(state: GuideReaderState, split: Boolean, close: () -> Unit) {
    val script = checkNotNull(state.guide)
    val steps = state.topic.steps
    val step = state.step
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val short = maxHeight < 560.dp
        val tight = maxWidth < 360.dp
        val sideBySide = short && maxWidth >= 540.dp
        val compact = short && !split && !sideBySide
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val stageHeight = when {
            sideBySide -> (maxHeight - if (split) 105.dp else 165.dp).coerceIn(142.dp, 295.dp)
            short -> (maxHeight * .34f / fontScale).coerceIn(110.dp, 190.dp)
            else -> (maxHeight * .41f / fontScale).coerceIn(165.dp, 410.dp)
        }
        Column(Modifier.widthIn(max = if (sideBySide) 920.dp else 520.dp).fillMaxSize()
            .padding(horizontal = if (tight) 14.dp else 22.dp, vertical = 4.dp)) {
            if (!split) GuideHeader(script, state, close)
            Row(Modifier.fillMaxWidth().padding(top = if (split) 12.dp else 4.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                steps.indices.forEach { i ->
                    Spacer(Modifier.weight(1f).height(4.dp).background(
                        if (i <= state.index) guideAccent else panels.edge, RoundedCornerShape(4.dp)))
                }
            }
            key(step) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    val image = Modifier.height(stageHeight)
                        .clickable(onClickLabel = "See full screenshot") { state.preview = true }
                    if (sideBySide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            GuideScreenshot(step, Modifier.weight(1f).then(image))
                            Column(Modifier.weight(1.15f)) {
                                GuideProgress(state, true)
                                GuideCaption(step, true)
                                if (!split) TopicActions(script, state)
                            }
                        }
                    } else {
                        GuideProgress(state, short)
                        GuideScreenshot(step, Modifier.fillMaxWidth().then(image))
                        GuideCaption(step, short)
                    }
                }
            }
            if (!short && !split) TopicActions(script, state)
            Row(Modifier.padding(top = 6.dp, bottom = if (short) 2.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton({
                    if (state.index > 0) state.select(state.index - 1)
                    else if (!split) state.view = GuideView.Index
                    else if (state.related) state.mainSteps()
                    else if (state.inFeature) state.view = GuideView.Floating
                    else close()
                }, Modifier.width(if (tight) 66.dp else 90.dp).heightIn(min = 52.dp),
                    contentPadding = PaddingValues(8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(guidePanel, panels.ink)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, if (state.index > 0) "Previous step" else "Back")
                }
                if (compact) {
                    IconButton({ state.view = GuideView.Index }) {
                        Icon(Icons.AutoMirrored.Rounded.List, "All steps", tint = guideAccent)
                    }
                }
                GuideNext(state, close, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GuideProgress(state: GuideReaderState, short: Boolean) {
    Row(Modifier.padding(vertical = if (short) 4.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GuideDeviceLabel(state.step, Modifier.weight(1f))
        Text("${state.index + 1} / ${state.topic.steps.size}", fontSize = 13.sp, color = panels.sub,
            fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GuideCaption(step: WalkthroughStep, short: Boolean) {
    Column(Modifier.padding(top = if (short) 6.dp else 22.dp, bottom = 10.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(step.title, Modifier.semantics { heading() }, fontSize = if (short) 20.sp else 24.sp,
            lineHeight = if (short) 25.sp else 30.sp,
            letterSpacing = (-.55).sp, fontWeight = FontWeight.Bold)
        Text(step.instruction, Modifier.padding(top = 8.dp), fontSize = 16.sp,
            lineHeight = 23.sp, color = panels.sub)
    }
}

@Composable
private fun TopicActions(script: WalkthroughScript, state: GuideReaderState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ state.view = GuideView.Index }, Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = 2.dp)) {
            Icon(Icons.AutoMirrored.Rounded.List, null, tint = guideAccent)
            Text("All steps", Modifier.padding(start = 6.dp), color = guideAccent)
        }
        Spacer(Modifier.width(10.dp))
        val link = if (state.related) "Main example" else when (script.featureId) {
            "gesture_recording" -> "Long tap"
            "cross_device" -> "Hardware Remote"
            "flow_builder", "screen_ml" -> "Text (OCR)"
            "semantic_automation" -> "Use a prompt"
            "visual_trigger" -> "Search area"
            else -> null
        }
        if (link != null) {
            TextButton({ if (state.related) state.mainSteps() else state.openTopic(0) },
                Modifier.weight(1.5f), contentPadding = PaddingValues(horizontal = 0.dp)) {
                Spacer(Modifier.weight(1f))
                Text(link, Modifier.weight(5f, fill = false), color = panels.sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = panels.sub)
            }
        }
    }
}

@Composable
internal fun GuideDeviceLabel(step: WalkthroughStep, modifier: Modifier = Modifier) {
    val pc = step.device == GuideDevice.Desktop || step.device == GuideDevice.DesktopDemo
    val demo = step.device == GuideDevice.DesktopDemo || step.device == GuideDevice.PhoneDemo
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(if (pc) Icons.Rounded.Computer else Icons.Rounded.PhoneAndroid, null, Modifier.size(18.dp), tint = guideHint)
        GuideLabel((if (pc) "ON YOUR PC" else "ON YOUR PHONE") + if (demo) "  /  DEMO" else "",
            Modifier.padding(start = 6.dp))
    }
}

@Composable
internal fun GuideNext(state: GuideReaderState, close: () -> Unit, modifier: Modifier) {
    Button({ state.next(close) }, modifier.heightIn(min = 50.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
        colors = ButtonDefaults.buttonColors(guideAccent, if (isSystemInDarkTheme()) Color(0xFF171337) else Color.White)) {
        Text(if (state.last) "Done" else "Next", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.width(6.dp))
        Icon(if (state.last) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(20.dp))
    }
}

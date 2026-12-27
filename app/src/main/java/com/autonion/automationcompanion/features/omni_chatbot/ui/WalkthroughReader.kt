package com.autonion.automationcompanion.features.omni_chatbot.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.autonion.automationcompanion.features.flow_automation.recorder.AssistedRecording
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceOrb
import com.autonion.automationcompanion.features.omni_chatbot.companion.*
import com.autonion.automationcompanion.ui.components.*
import com.autonion.automationcompanion.ui.separatingFold

internal enum class GuideView { Library, Index, Step, Floating, Minimized }

/** One place for reading progress, independent of the window size and the live automation. */
@Stable
internal class GuideReaderState(val inFeature: Boolean) {
    var featureId by mutableStateOf("")
    var view by mutableStateOf(GuideView.Library)
    var mainIndex by mutableIntStateOf(0)
    var topicIndex by mutableIntStateOf(-1)
    var extraIndex by mutableIntStateOf(0)
    var preview by mutableStateOf(false)

    val guide get() = WalkthroughRegistry.getScript(featureId)
    val related get() = topicIndex >= 0
    val topic get() = checkNotNull(guide).let { it.related.getOrNull(topicIndex) ?: it.example }
    val index get() = if (related) extraIndex else mainIndex
    val step get() = topic.steps[index]
    val last get() = index == topic.steps.lastIndex

    fun open(script: WalkthroughScript) {
        featureId = script.featureId
        mainIndex = 0
        topicIndex = -1
        view = if (inFeature) GuideView.Floating else GuideView.Step
    }

    fun select(index: Int) {
        if (index !in topic.steps.indices) return
        if (related) extraIndex = index else mainIndex = index
        if (view != GuideView.Floating) view = GuideView.Step
    }

    fun openTopic(i: Int) {
        topicIndex = i
        extraIndex = 0
        view = GuideView.Step
    }

    fun mainSteps() {
        topicIndex = -1
        view = GuideView.Index
    }

    fun next(close: () -> Unit) {
        when {
            !last -> select(index + 1)
            related -> mainSteps()
            inFeature -> close()
            else -> view = GuideView.Library
        }
    }

    fun back(close: () -> Unit) {
        when {
            preview -> preview = false
            view == GuideView.Index -> view = if (inFeature) GuideView.Floating else GuideView.Step
            view == GuideView.Library -> close()
            related -> mainSteps()
            inFeature -> view = GuideView.Floating
            else -> view = GuideView.Library
        }
    }

    companion object {
        val Saver = listSaver<GuideReaderState, Any>(
            save = { listOf(it.inFeature, it.featureId, it.view.name, it.mainIndex, it.topicIndex, it.extraIndex, it.preview) },
            restore = {
                GuideReaderState(it[0] as Boolean).apply {
                    featureId = it[1] as String
                    view = GuideView.valueOf(it[2] as String)
                    mainIndex = it[3] as Int
                    topicIndex = it[4] as Int
                    extraIndex = it[5] as Int
                    preview = it.getOrNull(6) == true
                }
            }
        )
    }
}

@Composable
internal fun WalkthroughReader(
    feature: WalkthroughScript? = null,
    visible: Boolean = true,
    onDismiss: () -> Unit
) {
    val state = rememberSaveable(feature?.featureId, saver = GuideReaderState.Saver) {
        GuideReaderState(feature != null).apply { if (feature != null) open(feature) }
    }
    if (!visible) return
    if (!state.preview && (state.view == GuideView.Floating || state.view == GuideView.Minimized)) {
        CompanionFloatingBar(state, onDismiss)
        return
    }

    val config = LocalConfiguration.current
    val fold = separatingFold(includeFlatFold = true)
    Dialog(
        onDismissRequest = { state.back(onDismiss) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalConfiguration provides config) {
            val dark = isSystemInDarkTheme()
            val host = LocalView.current
            val window = (host.parent as? DialogWindowProvider)?.window
            val lightBars = !dark && !state.preview
            SideEffect {
                if (window != null) WindowCompat.getInsetsController(window, host).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            val gradient = if (dark) {
                listOf(Color(0xFF192D46), Color(0xFF272042), Color(0xFF0E0F1C))
            } else listOf(Color(0xFFE1ECFC), Color(0xFFEAE3FD), Color(0xFFF5F6FC))
            Workspace(Modifier.fillMaxSize().background(Brush.linearGradient(gradient)).safeDrawingPadding(),
                fold = fold) { size ->
                val script = state.guide
                val library = state.view == GuideView.Library || script == null
                val split = size.first != null || (size.split && size.height >= 500.dp)
                val close: () -> Unit = {
                    if (state.inFeature || library) onDismiss() else state.view = GuideView.Library
                }
                when {
                    library -> GuideLibrary(size, state, close)
                    state.preview -> size.GuidePane {
                        FullScreenshot(state)
                    }
                    split -> size.Panes(
                        mainWidth = (size.width * .44f).coerceIn(320.dp, 460.dp),
                        main = { GuideIndex(state, split = true, close) },
                        detail = { GuidePage(state, split = true, close) }
                    )
                    state.view == GuideView.Index -> GuideIndex(state, split = false, close)
                    else -> GuidePage(state, split = false, close)
                }
            }
        }
    }
}

/** A floating card or uncropped screenshot belongs in the larger pane, clear of the hinge. */
@Composable
internal fun WorkspaceSize.GuidePane(content: @Composable () -> Unit) {
    when {
        first == null || second == null -> content()
        first > (if (tabletop) height else width) - second -> Panes(main = content, detail = {})
        else -> Panes(main = {}, detail = content)
    }
}

internal val guideAccent: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFFC1B9FF) else Color(0xFF51489C)
internal val guideHint: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF8DE2D4) else Color(0xFF286E73)
internal val guidePanel: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF1A1C2F) else Color.White

private val WalkthroughScript.homeGlyph: HomeGlyph?
    get() = when (featureId) {
        "gesture_recording" -> HomeGlyph.Gesture
        "screen_ml" -> HomeGlyph.Recognition
        "visual_trigger" -> HomeGlyph.Visual
        "flow_builder" -> HomeGlyph.Flow
        "system_context" -> HomeGlyph.SignalHub
        "debugger" -> HomeGlyph.Debugger
        "cross_device" -> HomeGlyph.Devices
        "semantic_automation" -> null
        else -> HomeGlyph.Book
    }

@Composable
internal fun GuideIcon(script: WalkthroughScript, modifier: Modifier) {
    val glyph = script.homeGlyph
    if (glyph == null) TraceOrb(modifier, compactIdle = true) else HomeIcon(glyph, modifier)
}

@Composable
internal fun GuideSymbol(script: WalkthroughScript) {
    // Trace has its own shell. Give it the same space as the other framed icons.
    if (script.homeGlyph == null) {
        GuideIcon(script, Modifier.size(42.dp))
        return
    }
    Box(Modifier.size(42.dp).background(guideAccent.copy(.11f), RoundedCornerShape(14.dp)), Alignment.Center) {
        GuideIcon(script, Modifier.size(25.dp))
    }
}

@Composable
internal fun GuideLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = guideHint, fontSize = 11.sp, lineHeight = 16.sp,
        fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
}

@Composable
private fun GuideLibrary(size: WorkspaceSize, state: GuideReaderState, close: () -> Unit) {
    val features = WalkthroughRegistry.features.filter {
        it.featureId != "semantic_automation" || AssistedRecording.supported
    }
    val columns = if (size.split) 2 else 1
    val count = (features.size + columns - 1) / columns
    var headerHeight by remember { mutableIntStateOf(0) }
    @Composable fun list(first: Boolean) {
        Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (first) {
                    Column(Modifier.onSizeChanged { headerHeight = it.height }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                GuideLabel("AUTONION")
                                Text("Walkthroughs", Modifier.semantics { heading() }, fontSize = 28.sp,
                                    lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.7).sp)
                            }
                            IconButton(close) { Icon(Icons.Rounded.Close, "Close walkthroughs") }
                        }
                        Text("Pick an example or jump to any step.", Modifier.padding(vertical = 8.dp),
                            color = panels.sub, fontSize = 15.sp, lineHeight = 21.sp)
                    }
                } else if (!size.tabletop) {
                    Spacer(Modifier.height(with(LocalDensity.current) { headerHeight.toDp() }))
                }
                for (script in if (first) features.take(count) else features.drop(count)) {
                    Surface(onClick = { state.open(script) }, Modifier.fillMaxWidth(),
                        color = guidePanel, contentColor = panels.ink, shape = RoundedCornerShape(19.dp)) {
                        Row(Modifier.heightIn(min = 72.dp).padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            GuideSymbol(script)
                            Column(Modifier.weight(1f)) {
                                Text(script.featureName, fontSize = 16.sp, lineHeight = 21.sp,
                                    fontWeight = FontWeight.SemiBold)
                                Text(script.example.title, color = panels.sub, fontSize = 13.sp, lineHeight = 19.sp)
                            }
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = panels.muted)
                        }
                    }
                }
            }
        }
    }
    if (size.split) size.Panes(main = { list(true) }, detail = { list(false) }) else list(true)
}

package com.autonion.automationcompanion.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.*

@Composable
fun HomeScreen(onOpen: (String) -> Unit, onConnectAI: () -> Unit, onChat: () -> Unit) {
    AdaptivePanels(splitWide = false) { pane -> HomeFeed(pane, onOpen, onConnectAI, onChat) }
}

@Composable
internal fun AdaptivePanels(splitWide: Boolean = true, content: @Composable (HomePane) -> Unit) {
    val hinge = separatingFold()
    val safe = WindowInsets.safeDrawing
    val direction = LocalLayoutDirection.current
    AuroraBackground {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safe)) {
            // FoldingFeature reports window pixels, including the insets consumed above.
            val density = LocalDensity.current
            val bounds = hinge?.bounds
            val vertical = hinge?.orientation == FoldingFeature.Orientation.VERTICAL
            val offset = if (vertical) safe.getLeft(density, direction) else safe.getTop(density)
            val length = if (vertical) constraints.maxWidth else constraints.maxHeight
            val start = (if (vertical) bounds?.left else bounds?.top)?.minus(offset) ?: 0
            val end = (if (vertical) bounds?.right else bounds?.bottom)?.minus(offset) ?: 0
            if (start <= 0 || end >= length) {
                if (splitWide && maxWidth >= 720.dp && maxHeight >= 380.dp) {
                    Row(Modifier.widthIn(max = 1280.dp).fillMaxSize().align(Alignment.TopCenter)) {
                        Box(Modifier.weight(1f)) { content(HomePane.First) }
                        Box(Modifier.weight(1.1f)) { content(HomePane.Second) }
                    }
                } else content(HomePane.Whole)
            } else {
                val first = with(density) { start.toDp() }
                val second = with(density) { (length - end).toDp() }
                if (vertical) {
                    val rtl = direction == LayoutDirection.Rtl
                    Box(Modifier.width(if (rtl) second else first)) { content(HomePane.First) }
                    Box(Modifier.align(Alignment.TopEnd).width(if (rtl) first else second)) { content(HomePane.Second) }
                } else {
                    Box(Modifier.height(first)) { content(HomePane.First) }
                    Box(Modifier.align(Alignment.BottomStart).height(second)) { content(HomePane.Second) }
                }
            }
        }
    }
}

@Composable
internal fun separatingFold(includeFlatFold: Boolean = false): FoldingFeature? {
    val activity = LocalActivity.current ?: return null
    if (LocalInspectionMode.current) return null
    val updates = remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
    val layout by updates.collectAsState(initial = null)
    return layout?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull { it.isSeparating || includeFlatFold }
}

@Composable
private fun HomeFeed(
    pane: HomePane,
    onOpen: (String) -> Unit,
    onConnectAI: () -> Unit,
    onChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val width = maxWidth.coerceAtMost(1200.dp)
        val fontScale = LocalDensity.current.fontScale
        val rows = remember(width, fontScale, pane) { homeRows(width.value.toInt(), fontScale, pane) }
        val short = maxHeight < 500.dp
        val large = width >= 600.dp && !short
        val gutter = when {
            width >= 900.dp -> 36.dp
            width >= 390.dp -> 24.dp
            width >= 360.dp -> 18.dp
            else -> 16.dp
        }
        val titleColor = if (isSystemInDarkTheme()) Color(0xFFF4F4FD) else Color(0xFF1D2139)
        val unread = rememberReleaseNotice()
        Column(Modifier.width(width).fillMaxHeight()) {
            if (pane != HomePane.Second) {
                Row(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = if (short) 0.dp else 8.dp,
                    bottom = if (short) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Autonion", Modifier.weight(1f).semantics { heading() }, color = if (isSystemInDarkTheme()) Color(0xFFB4C9E9) else Color(0xFF465485),
                        fontSize = if (width < 340.dp * fontScale) 22.sp else 27.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onChat) { HomeIcon(HomeGlyph.Chat, Modifier.size(42.dp), "Open Omni-Chat") }
                    IconButton(onClick = { onOpen(AutomationRoutes.SETTINGS) }) {
                        Box {
                            Icon(Icons.Default.Settings, "Settings", tint = panels.ink, modifier = Modifier.size(26.dp))
                            if (unread) Box(Modifier.align(Alignment.TopEnd).size(8.dp).background(panels.soft, CircleShape))
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (pane != HomePane.Second) HomeNotices(onOpen, onConnectAI, unread, width >= 800.dp * fontScale.coerceAtLeast(1f),
                    Modifier.fillMaxWidth().padding(horizontal = gutter))
                Column(Modifier.padding(horizontal = gutter)) {
                    StaggeredEntry(1) {
                        Text(
                            when (pane) {
                                HomePane.Whole -> "Tools & Features"
                                HomePane.First -> "Record & detect"
                                HomePane.Second -> "Build & manage"
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = titleColor,
                            modifier = Modifier.semantics { heading() }.padding(
                                top = if (short) 4.dp else if (large) 18.dp else 8.dp,
                                bottom = if (short) 10.dp else if (large) 20.dp else 14.dp
                            )
                        )
                    }
                    rows.forEachIndexed { index, row ->
                        if (index > 0) Spacer(Modifier.height(if (short) 12.dp else if (large) 20.dp else 14.dp))
                        StaggeredEntry(index + 2) {
                            Row(
                                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(if (large) 16.dp else 12.dp)
                            ) {
                                row.features.forEachIndexed { column, tool ->
                                    val position = CardPosition(column, row.features.size, row.fade)
                                    ToolCard(tool, row.layout, position, large, short, onOpen,
                                        Modifier.weight(1f).fillMaxHeight())
                                }
                            }
                        }
                    }
                    if (pane != HomePane.First) HomeFooter()
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeNotices(
    onOpen: (String) -> Unit,
    onConnectAI: () -> Unit,
    showNews: Boolean,
    wide: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val prefs = remember(context) { OnboardingPreferences.getInstance(context) }
    var dismissed by remember { mutableStateOf(prefs.isGettingStartedDismissed) }
    val showChecklist = !dismissed && !prefs.isChecklistComplete()
    if (!showNews && !showChecklist) return
    FlowRow(
        modifier = modifier.padding(vertical = 6.dp),
        maxItemsInEachRow = if (wide) 2 else 1,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (showNews) {
            WhatsNewCard(
                versionName = BuildConfig.VERSION_NAME,
                onNavigate = onOpen,
                modifier = Modifier.weight(1f)
            )
        }
        if (showChecklist) {
            GettingStartedCard(
                isAIConnected = prefs.hasConnectedAI,
                hasCreatedAutomation = prefs.hasCreatedFirstAutomation,
                onConnectAI = onConnectAI,
                onCreateAutomation = { onOpen(AutomationRoutes.GESTURE) },
                onDismiss = {
                    prefs.isGettingStartedDismissed = true
                    dismissed = true
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ToolCard(
    tool: HomeFeature,
    layout: CardLayout,
    position: CardPosition,
    large: Boolean,
    short: Boolean,
    onOpen: (String) -> Unit,
    modifier: Modifier
) {
    val dark = isSystemInDarkTheme()
    val title = if (dark) Color(0xFFF4F4FD) else Color(0xFF1D2139)
    val supporting = if (dark) Color(0xFFC1C6D7) else Color(0xFF525975)
    val small = layout == CardLayout.Small
    val tile = layout == CardLayout.Tile
    val hero = layout == CardLayout.Hero
    val side = layout == CardLayout.Horizontal
    val contour = when {
        side -> Contour.Side
        hero || position.columns == 1 -> Contour.Wave
        position.column == 0 -> Contour.Left
        position.column == position.columns - 1 -> Contour.Right
        else -> Contour.Wave
    }
    val iconSlot = when {
        small -> 32.dp
        tile || short -> 42.dp
        else -> 48.dp
    }
    val padding = when {
        tile || small -> 13.dp
        hero || short || !large -> 14.dp
        else -> 20.dp
    }
    val chevron = hero || (!large && side && (tool == HomeFeature.Sync || tool == HomeFeature.Flow))
    val titleSize = when {
        large -> 18
        small || tile -> 14
        else -> 16
    }
    val bodySize = when {
        large -> 15
        small -> 12
        else -> 13
    }

    @Composable fun symbol() {
        Box(Modifier.size(iconSlot), contentAlignment = Alignment.Center) {
            val ratio = if (tool == HomeFeature.Context || tool == HomeFeature.Debugger) .844f else .792f
            HomeIcon(tool.glyph, Modifier.size(iconSlot * ratio))
        }
    }
    @Composable fun arrow() {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = supporting, modifier = Modifier.size(24.dp))
    }
    @Composable fun copy(modifier: Modifier = Modifier) {
        Column(modifier) {
            Text(
                tool.title, color = title, fontSize = titleSize.sp, fontWeight = FontWeight.Bold,
                lineHeight = (if (tile || small) 20 else 24).sp,
                letterSpacing = 0.sp
            )
            Spacer(Modifier.height(when {
                small || (side && tool == HomeFeature.Flow) -> 0.dp
                else -> 4.dp
            }))
            Text(
                if (large) tool.wideDescription else tool.description,
                color = supporting, fontSize = bodySize.sp,
                lineHeight = (if (small || tile) 17 else if (large) 22 else 18).sp,
                letterSpacing = 0.sp
            )
        }
    }

    ContourCard(position, contour, small, { onOpen(tool.route) }, modifier) {
        if (side) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (short) 88.dp else if (large) 110.dp else 101.dp)
                    .padding(padding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                symbol()
                Spacer(Modifier.width(if (large) 16.dp else 8.dp))
                copy(Modifier.weight(1f))
                if (chevron) arrow()
            }
        } else {
            val minimum = when {
                small -> 110.dp
                tile -> 157.dp
                short -> 140.dp
                hero -> 142.dp
                large -> 184.dp
                else -> 152.dp
            }
            Column(Modifier.fillMaxWidth().heightIn(min = minimum).padding(padding)) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    symbol()
                    if (chevron) arrow()
                }
                Spacer(Modifier.height(when {
                    small -> 10.dp
                    short -> 8.dp
                    hero -> 4.dp
                    else -> 12.dp
                }))
                copy()
            }
        }
    }
}

@Composable
private fun HomeFooter() {
    val uriHandler = LocalUriHandler.current
    val dark = isSystemInDarkTheme()
    val link = if (dark) Color(0xFFABC8FF) else Color(0xFF3E51A9)
    val style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
    ) {
        Text(
            "v${BuildConfig.VERSION_NAME}", Modifier.align(Alignment.CenterVertically),
            color = if (dark) Color(0xFFC1C6D7) else Color(0xFF525975), style = style
        )
        @Composable fun linkText(label: String, url: String) {
            Text(
                label,
                Modifier.clickable { uriHandler.openUri(url) }.padding(vertical = 16.dp),
                style = style, color = link, textDecoration = TextDecoration.Underline
            )
        }
        linkText("github.com/Autonion", "https://github.com/Autonion")
        linkText("Privacy Policy", "https://autonion.github.io/autonion-policies/")
    }
}

@Preview
@Composable
private fun HomeScreenPreview() {
    HomeScreen(onOpen = {}, onConnectAI = {}, onChat = {})
}

package com.autonion.automationcompanion.ui

import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.window.layout.FoldingFeature
import androidx.lifecycle.compose.LifecycleStartEffect
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.core.backup.BackupManager
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(onOpen: (String) -> Unit, onConnectAI: () -> Unit, onChat: () -> Unit) {
    val fold = separatingFold()
    val unread = rememberReleaseNotice()
    val tip = rememberHomeTip()
    AdaptivePanels(splitWide = false, hinge = fold) { pane ->
        HomeFeed(pane, onOpen, onConnectAI, onChat, unread, tip,
            book = pane != HomePane.Whole && fold?.orientation == FoldingFeature.Orientation.VERTICAL)
    }
}

@Composable
internal fun AdaptivePanels(
    splitWide: Boolean = true,
    hinge: FoldingFeature? = separatingFold(),
    hingeGap: Dp = 0.dp,
    content: @Composable (HomePane) -> Unit
) {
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
                val first = (with(density) { start.toDp() } - hingeGap / 2).coerceAtLeast(0.dp)
                val second = (with(density) { (length - end).toDp() } - hingeGap / 2).coerceAtLeast(0.dp)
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
private fun HomeFeed(
    pane: HomePane,
    onOpen: (String) -> Unit,
    onConnectAI: () -> Unit,
    onChat: () -> Unit,
    unread: Boolean,
    tip: HomeTip?,
    book: Boolean,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val width = maxWidth.coerceAtMost(1200.dp)
        val fontScale = LocalDensity.current.fontScale
        val rows = remember(width, fontScale, pane, book) { homeRows(width.value.toInt(), fontScale, pane, book) }
        val short = maxHeight < 500.dp
        val groupHeight = (maxHeight - 196.dp).coerceIn(470.dp, 570.dp)
        val tabletop = !book && pane != HomePane.Whole
        // A square inner display has room for four rows, but not for tablet-height tiles.
        val denseGrid = pane == HomePane.Whole && width >= 600.dp && maxHeight < 960.dp && rows.size == 4
        val large = width >= 600.dp && !short && !denseGrid
        val compactNotices = (pane == HomePane.First || denseGrid) && width >= 308.dp * fontScale.coerceAtLeast(1f)
        val gutter = when {
            width >= 900.dp -> 36.dp
            width >= 390.dp -> 24.dp
            width >= 360.dp -> 18.dp
            else -> 16.dp
        }
        val titleColor = if (isSystemInDarkTheme()) Color(0xFFF4F4FD) else Color(0xFF1D2139)
        val gettingStarted = tip == HomeTip.GettingStarted
        Column(Modifier.width(width).fillMaxHeight()) {
            if (book || pane != HomePane.Second) {
                Row(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = if (short) 0.dp else 8.dp,
                    bottom = if (short) 0.dp else 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (pane == HomePane.Second) Spacer(Modifier.weight(1f))
                    else Text("Autonion", Modifier.weight(1f).semantics { heading() }, color = if (isSystemInDarkTheme()) Color(0xFFB4C9E9) else Color(0xFF465485),
                        fontSize = if (width < 340.dp * fontScale) 22.sp else 27.sp, fontWeight = FontWeight.Bold)
                    if (compactNotices) HomeNotices(onOpen, onConnectAI, unread, gettingStarted, compact = true)
                    if (!book || pane == HomePane.Second) {
                        IconButton(onClick = onChat) { HomeIcon(HomeGlyph.Chat, Modifier.size(42.dp), "Open Omni-Chat") }
                        IconButton(onClick = { onOpen(AutomationRoutes.SETTINGS) }) {
                            Box {
                                Icon(Icons.Default.Settings, "Settings", tint = panels.ink, modifier = Modifier.size(26.dp))
                                if (unread) ReleaseNoticeDot(Modifier.align(Alignment.TopEnd))
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                if (pane == HomePane.Whole && tip == HomeTip.Backup) BackupReminder(onOpen, Modifier.padding(horizontal = gutter))
                if (!compactNotices && pane == HomePane.Whole) HomeNotices(onOpen, onConnectAI, unread, gettingStarted,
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
                    // Three stacked recording tiles face four compact management rows.
                    // Keep the groups level while allowing wrapped text to grow.
                    val gap = if (short) 12.dp else if (large) 20.dp else 14.dp
                    val rowMin = when {
                        book && !short -> (groupHeight + gap) / rows.size - gap
                        tabletop && pane == HomePane.First -> ((this@BoxWithConstraints.maxHeight - 128.dp) / rows.size).coerceIn(0.dp, 246.dp)
                        tabletop -> ((this@BoxWithConstraints.maxHeight - 116.dp) / rows.size - gap).coerceIn(0.dp, 156.dp)
                        else -> 0.dp
                    }
                    rows.forEachIndexed { index, row ->
                        if (index > 0) Spacer(Modifier.height(gap))
                        StaggeredEntry(index + 2) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = rowMin).height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(if (large) 16.dp else 12.dp)
                            ) {
                                row.features.forEachIndexed { column, tool ->
                                    val position = CardPosition(column, row.features.size, row.fade)
                                    ToolCard(tool, row.layout, position, large, short || denseGrid, onOpen,
                                        Modifier.weight(1f).fillMaxHeight(), book, pane != HomePane.Whole)
                                }
                            }
                        }
                    }
                    if (!compactNotices && pane == HomePane.First) HomeNotices(onOpen, onConnectAI, unread, gettingStarted,
                        Modifier.fillMaxWidth().padding(top = 8.dp))
                    // Keep the two feature groups level and the action clear of the hinge.
                    if (pane == HomePane.Second && tip == HomeTip.Backup) BackupReminder(onOpen, Modifier.padding(top = 8.dp))
                    if (pane != HomePane.First) HomeFooter()
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }
}

private enum class HomeTip { GettingStarted, Backup }

// Share the saved-item check across both tips and both sides of a fold.
@Composable
private fun rememberHomeTip(): HomeTip? {
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { OnboardingPreferences.getInstance(context) }
    val offerStart = !prefs.isGettingStartedDismissed && !prefs.hasCreatedFirstAutomation
    if (prefs.backupTipDismissed && !offerStart) return null

    var hasSavedItems by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(context) {
        val check = scope.launch {
            hasSavedItems = try {
                withContext(Dispatchers.IO) { BackupManager(context).hasSavedAutomations() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A failed storage check should never prevent Home from opening.
                null
            }
            // A saved flow, trigger or recognition preset also completes getting started.
            if (hasSavedItems == true && !prefs.hasCreatedFirstAutomation) {
                prefs.hasCreatedFirstAutomation = true
            }
        }
        onStopOrDispose { check.cancel() }
    }
    return when {
        hasSavedItems == true && !prefs.backupTipDismissed -> HomeTip.Backup
        hasSavedItems == false && offerStart -> HomeTip.GettingStarted
        else -> null
    }
}

@Composable
private fun BackupReminder(onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val prefs = OnboardingPreferences.getInstance(LocalContext.current)
    AppPanel(modifier.padding(vertical = 6.dp), tinted = true) {
        PanelRow(HomeGlyph.Backup, "Back up your automations", "Save a file you can restore later.",
            { onOpen(AutomationRoutes.BACKUP_RESTORE) }, compact = true) {
            IconButton(onClick = prefs::dismissBackupTip) {
                Icon(Icons.Default.Close, "Dismiss backup reminder", Modifier.size(20.dp), tint = panels.sub)
            }
        }
    }
}

@Composable
private fun HomeNotices(
    onOpen: (String) -> Unit,
    onConnectAI: () -> Unit,
    showNews: Boolean,
    showGettingStarted: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    if (!showNews && !showGettingStarted) return
    val prefs = OnboardingPreferences.getInstance(LocalContext.current)
    var expanded by remember { mutableStateOf(false) }
    if (compact) {
        TextButton({
            if (showNews) onOpen(AutomationRoutes.WHATS_NEW) else expanded = true
        }) {
            Text(if (showNews) "What’s new" else "Getting started", color = panels.soft, fontWeight = FontWeight.SemiBold)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = panels.soft)
        }
        if (!expanded) return
    }
    val starter: @Composable (Modifier, Boolean) -> Unit = { card, inline ->
        GettingStartedCard(
            inline = inline,
            isAIConnected = prefs.hasConnectedAI,
            onConnectAI = { expanded = false; onConnectAI() },
            onCreateAutomation = { expanded = false; onOpen(AutomationRoutes.GESTURE) },
            onDismiss = {
                prefs.isGettingStartedDismissed = true
                expanded = false
            },
            modifier = card
        )
    }
    if (compact) {
        val content: @Composable () -> Unit = {
            starter(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), false)
        }
        val fold = separatingFold()
        if (fold != null) FoldDialog(fold, { expanded = false }, dismissOutside = true, content)
        else androidx.compose.ui.window.Dialog({ expanded = false }) { content() }
        return
    }
    BoxWithConstraints(modifier.padding(vertical = 6.dp)) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val inline = maxWidth >= 540.dp * scale
        // Keep both notices one row high when there's room for the two actions.
        if (showNews && showGettingStarted && maxWidth >= 920.dp * scale) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                WhatsNewCard(BuildConfig.VERSION_NAME, onOpen, Modifier.weight(2f))
                starter(Modifier.weight(3f), true)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showNews) WhatsNewCard(BuildConfig.VERSION_NAME, onOpen)
                if (showGettingStarted) starter(Modifier, inline)
            }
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
    modifier: Modifier,
    book: Boolean,
    centerContent: Boolean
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
        book && !short -> 18.dp
        tile || small -> 13.dp
        hero || short || !large -> 14.dp
        else -> 20.dp
    }
    val chevron = !book && (hero || (!large && side && (tool == HomeFeature.Sync || tool == HomeFeature.Flow)))
    val titleSize = when {
        book -> 17
        large -> 18
        small || tile -> 14
        else -> 16
    }
    val bodySize = when {
        book -> 14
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
                if (large || book) tool.wideDescription else tool.description,
                color = supporting, fontSize = bodySize.sp,
                lineHeight = (if (small || tile) 17 else if (large) 22 else if (book) 20 else 18).sp,
                letterSpacing = 0.sp
            )
        }
    }

    ContourCard(position, contour, small, { onOpen(tool.route) }, modifier) {
        val inner = if (centerContent) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
        if (side) {
            Row(
                inner.heightIn(min = if (short) 88.dp else if (large) 110.dp else 101.dp)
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
            Column(inner.heightIn(min = minimum).padding(padding),
                verticalArrangement = if (centerContent) Arrangement.Center else Arrangement.Top) {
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

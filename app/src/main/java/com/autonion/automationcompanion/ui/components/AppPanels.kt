package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.window.layout.FoldingFeature
import com.autonion.automationcompanion.ui.separatingFold

internal class PanelColors(dark: Boolean) {
    val ink = if (dark) Color(0xFFF5F5FF) else Color(0xFF1D2139)
    val sub = if (dark) Color(0xFFC0C7DC) else Color(0xFF525B76)
    val muted = if (dark) Color(0xFFA9B3CB) else Color(0xFF606989)
    val soft = if (dark) Color(0xFFA4C9FF) else Color(0xFF3359A5)
    val violet = if (dark) Color(0xFFBEA6FF) else Color(0xFF6648A7)
    val sheet = if (dark) Color(0xFF181B26) else Color(0xFFF8FAFF)
    val edge = if (dark) Color(0x23C6D7FF) else Color(0x2356679A)
    val panel = if (dark) Color(0xF51C1F2C) else Color(0xE8FFFFFF)
    val tint = Brush.linearGradient(if (dark) listOf(Color(0xF222364F), Color(0xF2272A46), Color(0xF2342A4A))
        else listOf(Color(0xFFE0F1FF), Color(0xFFF5F4FF), Color(0xFFF1E7FF)))
    val action = Brush.horizontalGradient(if (dark) listOf(Color(0xFFB6DAFF), Color(0xFFBCB1FF))
        else listOf(Color(0xFF375EA7), Color(0xFF674DA5)))
    val buttonInk = if (dark) Color(0xFF192045) else Color.White
}

internal val panels: PanelColors
    @Composable get() {
        val dark = isSystemInDarkTheme()
        return remember(dark) { PanelColors(dark) }
    }

@Composable
internal fun AppPanel(
    modifier: Modifier = Modifier, tinted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val colors = panels
    Column(modifier.fillMaxWidth().clip(shape)
        .background(if (tinted) colors.tint else SolidColor(colors.panel))
        .border(1.dp, colors.edge, shape), content = content)
}

@Composable
internal fun PanelRow(
    glyph: HomeGlyph?, title: String, sub: String? = null,
    onClick: (() -> Unit)? = null, divider: Boolean = false, enabled: Boolean = true,
    selected: Boolean = false, compact: Boolean = false, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null
) {
    if (divider) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = panels.edge)
    val highlight = panels.soft
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
        .then(if (selected) Modifier.background(highlight.copy(.09f)).semantics { this.selected = true }
            .drawBehind { drawLine(highlight, Offset(0f, 12.dp.toPx()), Offset(0f, size.height - 12.dp.toPx()), 6.dp.toPx()) }
            else Modifier)
        .then(if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, onClick = onClick))
        .alpha(if (enabled) 1f else .55f).padding(horizontal = 15.dp, vertical = if (compact) 8.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (glyph != null) HomeIcon(glyph, Modifier.size(30.dp)) else leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = if (compact) 14.sp else 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = panels.ink)
            if (!sub.isNullOrBlank()) Text(sub, color = panels.sub, fontSize = if (compact) 12.sp else 13.sp, lineHeight = 18.sp)
        }
        if (trailing != null) trailing() else if (onClick != null)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = panels.muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
internal fun PanelTitle(text: String) {
    Text(text, Modifier.padding(top = 20.dp, bottom = 10.dp).semantics { heading() },
        fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = panels.ink)
}

@Composable
internal fun PanelHeader(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack == null) Spacer(Modifier.width(13.dp))
        else IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = panels.ink) }
        Box(Modifier.weight(1f)) {
            Text(title, Modifier.semantics { heading() }, color = panels.ink, fontSize = 21.sp,
                lineHeight = 26.sp, fontWeight = FontWeight.Bold)
        }
        actions()
    }
}

@Composable
internal fun PanelButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    icon: ImageVector? = null, enabled: Boolean = true
) {
    Row(modifier.heightIn(min = 50.dp).alpha(if (enabled) 1f else .5f)
        .clip(RoundedCornerShape(16.dp)).background(panels.action)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 18.dp, vertical = 12.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = panels.buttonInk)
        Text(text, fontSize = 15.sp, lineHeight = 20.sp, color = panels.buttonInk,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun PanelTabs(items: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup().clip(RoundedCornerShape(18.dp))
        .background(panels.panel).border(1.dp, panels.edge, RoundedCornerShape(18.dp))
        .padding(4.dp).height(IntrinsicSize.Min)) {
        items.forEachIndexed { i, title ->
            val active = i == selected
            Box(Modifier.weight(1f).heightIn(min = 44.dp).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                .then(if (active) Modifier.background(panels.tint) else Modifier)
                .selectable(active, role = Role.Tab) { onSelect(i) }.padding(6.dp), Alignment.Center) {
                Text(title, color = if (active) panels.ink else panels.sub, textAlign = TextAlign.Center,
                    fontSize = 15.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun ContourWave(modifier: Modifier = Modifier) {
    val c = panels
    Canvas(modifier) {
        val gradient = Brush.horizontalGradient(listOf(Color.Transparent, c.soft, c.violet, Color.Transparent))
        val x = size.width / 320f
        val y = size.height / 90f
        repeat(9) { i ->
            drawPath(Path().apply {
                moveTo(-6*x, (45+5*i)*y)
                cubicTo(76*x, (125-7*i)*y, 119*x, (-47+6*i)*y, 210*x, (29+4*i)*y)
                cubicTo(301*x, (105+2*i)*y, 298*x, (52-5*i)*y, 340*x, (16+2*i)*y)
            }, gradient, alpha = .32f, style = Stroke(1.15.dp.toPx()))
        }
    }
}

@Composable
internal fun ChatBadge(size: Dp) {
    Box(Modifier.size(size).background(Brush.linearGradient(listOf(Color(0xFF223956), Color(0xFF221840))), CircleShape)
        .border(1.dp, Color(0x554AA5FA), CircleShape), Alignment.Center) {
        HomeIcon(HomeGlyph.Chat, Modifier.size(size * .71f), "Open Omni-Chat")
    }
}

@Composable
internal fun FeatureArt(glyph: HomeGlyph, size: Dp = 184.dp) {
    val c = panels
    val time by rememberAmbientTime(4400)
    Box(Modifier.fillMaxWidth().height(size), Alignment.Center) {
        ContourWave(Modifier.fillMaxWidth().height(size * .55f))
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension * .48f
            val pulse = ambientPulse(time, 2200)
            drawCircle(Brush.radialGradient(listOf(c.violet.copy(.2f + pulse * .08f), Color.Transparent),
                radius = r), r)
            for (factor in listOf(.57f, .78f, .97f)) {
                drawCircle(c.soft, r * factor, alpha = .23f, style = Stroke(1.dp.toPx()))
            }
            drawCircle(c.soft, 3.dp.toPx(), center + Offset(-.75f*r, -.22f*r))
            drawCircle(c.violet, 4.dp.toPx(), center + Offset(.66f*r, -.71f*r))
            drawCircle(c.violet, 2.5.dp.toPx(), center + Offset(.54f*r, .56f*r))
        }
        HomeIcon(glyph, Modifier.size(size * .4f))
    }
}

@Composable
internal fun PanelPage(
    title: String, onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    maxContentWidth: Dp = 620.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = maxContentWidth).fillMaxSize()) {
            PanelHeader(title, onBack, actions)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 32.dp), content = content)
        }
    }
}

@Composable
internal fun FeatureStart(
    glyph: HomeGlyph, title: String, description: String, action: String,
    onCreate: () -> Unit, onSecondary: () -> Unit
) {
    val fold = separatingFold()
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned {
        if (fold != null) origin = it.positionInWindow()
    }, contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
        val start = if (fold == null) 0.dp else with(density) {
            (if (horizontal) fold.bounds.top - origin.y else fold.bounds.left - origin.x).toDp()
        }
        val end = if (fold == null) 0.dp else with(density) {
            (if (horizontal) fold.bounds.bottom - origin.y else fold.bounds.right - origin.x).toDp()
        }
        val extent = if (horizontal) maxHeight else maxWidth
        val split = start > 0.dp && end < extent
        val compact = maxHeight < 500.dp || horizontal
        val artSize = if (compact) 132.dp else if (maxWidth >= 600.dp) 230.dp else 200.dp
        val textArea = when {
            !split -> Modifier
            horizontal -> Modifier.align(Alignment.BottomCenter).height(maxHeight - end)
            else -> Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight).width(maxWidth - end)
        }
        if (split) {
            val art = if (horizontal) Modifier.align(Alignment.TopCenter).height(start)
                else Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterLeft).width(start)
            Box(art, Alignment.Center) { FeatureArt(glyph, artSize.coerceAtMost(start)) }
        }
        Box(textArea, Alignment.Center) {
            Column(Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!split) FeatureArt(glyph, artSize)
                Text(title, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), fontSize = 22.sp,
                    lineHeight = 28.sp, textAlign = TextAlign.Center, color = panels.ink, fontWeight = FontWeight.Bold)
                Text(description, Modifier.padding(horizontal = 32.dp), textAlign = TextAlign.Center,
                    color = panels.sub, fontSize = 15.sp, lineHeight = 22.sp)
                Spacer(Modifier.height(if (compact) 16.dp else 32.dp))
                PanelButton(action, onCreate, Modifier.widthIn(min = 226.dp), Icons.Default.Add)
                Spacer(Modifier.height(10.dp))
                if (glyph == HomeGlyph.Flow) {
                    if (!split || android.os.Build.VERSION.SDK_INT >= 34) OutlinedButton(onClick = onSecondary, modifier = Modifier.widthIn(min = 226.dp).heightIn(min = 50.dp),
                        shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, panels.edge)) {
                        Text("Record with assistance", color = panels.soft)
                    }
                } else {
                    TextButton(onClick = onSecondary) {
                        Icon(Icons.Default.PlayCircle, null, Modifier.size(20.dp), tint = panels.soft)
                        Spacer(Modifier.width(8.dp))
                        Text("Watch tutorial", color = panels.soft)
                    }
                }
            }
        }
    }
}

/** A detail pane inherits the window's Aurora and motion clock. */
@Composable
internal fun DetailBackground(embedded: Boolean, content: @Composable () -> Unit) {
    if (embedded) content() else AuroraBackground(content = content)
}

package com.autonion.automationcompanion.core.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.autonion.automationcompanion.ui.components.Panes
import com.autonion.automationcompanion.ui.components.Workspace

internal val overlayColors: OverlayPalette
    @Composable get() {
        val dark = isSystemInDarkTheme()
        return remember(dark) { OverlayPalette(dark) }
    }

/** Controls never cover capture pixels. A separating hinge overrides the aspect ratio. */
@Composable
internal fun CaptureWorkspace(
    title: String, icon: ImageVector, name: String, canUndo: Boolean, onUndo: () -> Unit,
    onCancel: () -> Unit, fit: () -> Unit, page: Int, pages: Int, onPage: (Int) -> Unit,
    editing: Boolean, panelHeight: Dp = 235.dp, canvas: @Composable BoxScope.() -> Unit,
    footer: @Composable () -> Unit, controls: @Composable ColumnScope.(roomy: Boolean) -> Unit
) {
    val colors = overlayColors
    val scheme = MaterialTheme.colorScheme.copy(primary = Color(colors.accent), onPrimary = Color(colors.base),
        surface = Color(colors.base), onSurface = Color(colors.ink), onSurfaceVariant = Color(colors.sub),
        primaryContainer = Color(colors.tint), onPrimaryContainer = Color(colors.ink), outline = Color(colors.edge),
        error = Color(colors.bad))
    MaterialTheme(colorScheme = scheme) {
        Workspace(Modifier.fillMaxSize().background(Color(colors.canvas)).windowInsetsPadding(WindowInsets.safeDrawing),
            includeFlatFold = true) { space ->
            val split = space.split || (space.width >= 380.dp && space.width > space.height)
            val roomy = split && !space.tabletop && space.height >= 560.dp
            val pad = when { roomy -> 18.dp; space.height < 380.dp -> 5.dp; else -> 10.dp }
            val main = @Composable {
                Column(Modifier.fillMaxSize().padding(horizontal = pad)) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val showTitle = maxWidth >= 256.dp
                        val showIcon = maxWidth >= 310.dp
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (showTitle) {
                                val tone = Color(if (icon == Icons.Default.Image) colors.accent else colors.blue)
                                if (showIcon) Icon(icon, null, Modifier.size(34.dp).background(tone.copy(.13f), RoundedCornerShape(13.dp)).padding(7.dp), tint = tone)
                                Text(title, Modifier.weight(1f).padding(horizontal = 7.dp), color = Color(colors.ink),
                                    fontSize = if (showIcon) 16.sp else 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            CaptureIcon("Fit image", Icons.Default.FitScreen, click = fit)
                            if (!editing) CaptureIcon("Undo", Icons.AutoMirrored.Filled.Undo, canUndo, click = onUndo)
                            CaptureIcon(if (editing) "Close settings" else "Cancel", Icons.Default.Close, click = onCancel)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center, content = canvas)
                }
            }
            val detail = @Composable {
                Box(Modifier.fillMaxWidth().padding(horizontal = pad, vertical = if (roomy) 14.dp else 6.dp),
                    contentAlignment = Alignment.Center) {
                    Column(Modifier.widthIn(max = if (space.tabletop) 518.dp else 410.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (roomy && space.height > 630.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("CAPTURED SCREEN", Modifier.weight(1f), color = Color(colors.dim), fontSize = 11.sp,
                                    letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold)
                                Canvas(Modifier.size(76.dp, 28.dp)) {
                                    repeat(6) { i ->
                                        val y = (i * 3 + 7).dp.toPx()
                                        val path = androidx.compose.ui.graphics.Path().apply {
                                            moveTo(0f, y)
                                            cubicTo(size.width * .4f, y - 20.dp.toPx(), size.width * .6f, y + 20.dp.toPx(), size.width, y)
                                        }
                                        drawPath(path, Color(if (i % 2 == 0) colors.accent else colors.blue).copy(.4f),
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                                    }
                                }
                            }
                            Text(name.ifBlank { title }, color = Color(colors.ink), fontWeight = FontWeight.Bold, fontSize = 23.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val shape = RoundedCornerShape(25.dp)
                        Column(Modifier.fillMaxWidth().weight(1f, fill = false)
                            .heightIn(min = if (roomy) 0.dp else 218.dp).clip(shape)
                            .background(Brush.linearGradient(colors.panelColors.map { Color(it) })).border(1.dp, Color(colors.edge), shape)
                            .padding(horizontal = if (space.height < 380.dp) 8.dp else 14.dp, vertical = if (roomy) 20.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(if (roomy) 14.dp else 8.dp)) {
                            key(editing, page) {
                                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(if (roomy) 14.dp else 7.dp)) {
                                    controls(roomy)
                                }
                            }
                            HorizontalDivider(color = Color(colors.line))
                            footer()
                        }
                        if (pages > 1 && !editing) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Screen ${page + 1} of $pages", Modifier.weight(1f).padding(start = 6.dp), color = Color(colors.sub), fontSize = 13.sp)
                            CaptureIcon("Previous page", Icons.AutoMirrored.Filled.ArrowBack, page > 0) { onPage(page - 1) }
                            CaptureIcon("Next page", Icons.AutoMirrored.Filled.ArrowForward, page + 1 < pages) { onPage(page + 1) }
                        }
                    }
                }
            }
            if (split) {
                val rail = (space.width * .42f).coerceIn(minOf(284.dp, space.width - 170.dp), 390.dp)
                val inspector = @Composable { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { detail() } }
                val trailing = (if (space.tabletop) space.height else space.width) - (space.second ?: 0.dp)
                if (trailing < (if (space.tabletop) 190.dp else 280.dp) && trailing < (space.first ?: 0.dp)) {
                    space.Panes(space.width - rail, inspector, main)
                } else space.Panes(space.width - rail, main, inspector)
            } else {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { main() }
                    val available = if (editing && space.height <= 260.dp) space.height else
                        minOf(space.height * .62f, (if (editing) 394.dp else panelHeight) + if (pages > 1 && !editing) 58.dp else 0.dp)
                    // A selection must not resize the canvas or reset a pinch in progress.
                    Box(Modifier.fillMaxWidth().then(if (editing) Modifier.heightIn(max = available) else Modifier.height(available)),
                        contentAlignment = Alignment.BottomCenter) { detail() }
                }
            }
        }
    }
}

@Composable
internal fun CaptureIcon(label: String, icon: ImageVector, enabled: Boolean = true, color: Color = Color(overlayColors.sub), click: () -> Unit) {
    IconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, tint = if (enabled) color else color.copy(.38f), modifier = Modifier.size(21.dp))
    }
}

@Composable
internal fun CaptureButton(label: String, modifier: Modifier, primary: Boolean = true, enabled: Boolean = true,
    description: String = label, click: () -> Unit) {
    val c = overlayColors
    val bright = primary && enabled
    val fill = if (bright) Brush.linearGradient(c.primaryColors.map { Color(it) }) else androidx.compose.ui.graphics.SolidColor(Color(c.field))
    Row(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(fill)
        .semantics { contentDescription = description }.clickable(enabled = enabled, role = Role.Button, onClick = click)
        .padding(horizontal = 6.dp, vertical = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val ink = Color(if (bright) c.onPrimary else if (enabled) c.ink else c.dim)
        if (bright) Icon(Icons.Default.Check, null, Modifier.size(20.dp).padding(end = 3.dp), tint = ink)
        Text(label, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = ink, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun CaptureSave(count: Int, enabled: Boolean, recapture: (() -> Unit)?, settings: (() -> Unit)?, save: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val short = settings != null && maxWidth < 242.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (recapture != null) CaptureIcon("Recapture", Icons.Default.CameraAlt, color = Color(overlayColors.blue), click = recapture)
            if (settings != null) CaptureIcon("Run behavior", Icons.Default.Settings, click = settings)
            val picking = settings == null
            CaptureButton(when { picking -> "Use element"; short -> "Save"; count > 1 -> "Save $count targets"; else -> "Save target" },
                Modifier.weight(1f), enabled = enabled, description = if (picking) "Use element" else "Save", click = save)
        }
    }
}

@Composable
internal fun ApplyRow(cancel: () -> Unit, cancelLabel: String = "Cancel", enabled: Boolean = true, apply: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CaptureButton("Cancel", Modifier.weight(.4f), primary = false, description = cancelLabel, click = cancel)
        CaptureButton("Apply", Modifier.weight(.6f), enabled = enabled, click = apply)
    }
}

@Composable
internal fun Segments(labels: List<String>, selected: Int, descriptions: List<String> = labels,
    disabled: Int? = null, compact: Boolean = false, choose: (Int) -> Unit) {
    val c = overlayColors
    Row(Modifier.fillMaxWidth().background(Color(c.field), RoundedCornerShape(15.dp)).selectableGroup().padding(3.dp)) {
        labels.forEachIndexed { i, name ->
            val on = i == selected
            val shape = RoundedCornerShape(12.dp)
            val weight = if (compact && labels.size == 3 && i == 1) .64f else 1f
            Box(Modifier.weight(weight).heightIn(min = 44.dp).clip(shape)
                .then(if (on) Modifier.background(Color(c.base)).border(1.dp, Color(c.edge), shape) else Modifier)
                .semantics { contentDescription = descriptions[i] }
                .selectable(on, enabled = i != disabled, role = Role.RadioButton) { choose(i) }.padding(3.dp),
                contentAlignment = Alignment.Center) {
                Text(name, fontSize = if (compact) 12.sp else 13.sp, lineHeight = 16.sp, textAlign = TextAlign.Center,
                    color = Color(if (on) c.accent else c.sub).copy(alpha = if (disabled == i) .48f else 1f),
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun CaptureTitle(value: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, color = Color(overlayColors.ink), fontSize = 17.sp, lineHeight = 21.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, color = Color(overlayColors.sub), fontSize = 13.sp, lineHeight = 17.sp)
    }
}

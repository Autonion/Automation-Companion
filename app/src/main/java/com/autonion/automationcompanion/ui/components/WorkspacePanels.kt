package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.window.layout.FoldingFeature
import com.autonion.automationcompanion.ui.separatingFold

/** Coordinates are relative to the available content, after system insets, rails and toolbars. */
internal data class WorkspaceSize(
    val width: Dp, val height: Dp, val tabletop: Boolean, val first: Dp?, val second: Dp?
) {
    val split get() = first != null || width >= 720.dp
    val desktop get() = first == null && width >= 1024.dp
}

@Composable
internal fun Workspace(
    modifier: Modifier = Modifier,
    includeFlatFold: Boolean = false,
    fold: FoldingFeature? = separatingFold(includeFlatFold),
    content: @Composable (WorkspaceSize) -> Unit
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInWindow() }) {
        val horizontal = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
        val extent = if (horizontal) maxHeight else maxWidth
        val bounds = fold?.bounds
        val density = LocalDensity.current
        val start = bounds?.let { with(density) {
            (if (horizontal) it.top - origin.y else it.left - origin.x).toDp()
        } }
        val end = bounds?.let { with(density) {
            (if (horizontal) it.bottom - origin.y else it.right - origin.x).toDp()
        } }
        // A flat crease can fall near a window edge after resizing. Only reserve it when both panes fit.
        val separates = start != null && end != null && start > 0.dp && end < extent &&
            (fold?.isSeparating == true || minOf(start, extent - end) >= if (horizontal) 222.dp else 300.dp)
        CompositionLocalProvider(LocalContentColor provides panels.ink) {
            content(WorkspaceSize(maxWidth, maxHeight, horizontal && separates,
                start?.takeIf { separates }, end?.takeIf { separates }))
        }
    }
}

@Composable
internal fun WorkspaceSize.Panes(
    mainWidth: Dp = width * .5f,
    main: @Composable () -> Unit,
    detail: @Composable () -> Unit
) {
    val halfGap = 6.dp
    val leading = ((first ?: mainWidth) - halfGap).coerceAtLeast(0.dp)
    val trailing = ((if (tabletop) height else width) - (second ?: mainWidth) - halfGap).coerceAtLeast(0.dp)
    Box(Modifier.fillMaxSize()) {
        Box(if (tabletop) Modifier.fillMaxWidth().height(leading)
            else Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterLeft).fillMaxHeight().width(leading)) { main() }
        Box(if (tabletop) Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(trailing)
            else Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight).fillMaxHeight().width(trailing)) { detail() }
    }
}

@Composable
internal fun WorkspaceSearch(query: String, hint: String, update: (String) -> Unit) {
    OutlinedTextField(query, update, Modifier.fillMaxWidth(), singleLine = true,
        placeholder = { Text(hint, color = panels.sub) },
        leadingIcon = { WorkspaceIcon(WorkspaceGlyph.Search) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton({ update("") }) {
            Icon(Icons.Default.Close, "Clear search")
        } }), shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = panels.ink, unfocusedTextColor = panels.ink,
            unfocusedContainerColor = panels.panel.copy(alpha = .45f),
            unfocusedBorderColor = panels.edge, focusedBorderColor = panels.soft))
}

@Composable
internal fun Modifier.workspaceSurface(selected: Boolean = false, opaque: Boolean = false): Modifier {
    val shape = RoundedCornerShape(18.dp)
    return clip(shape).background(if (selected || opaque) panels.sheet else panels.panel)
        .border(1.dp, if (selected) panels.violet else panels.edge, shape)
}

/** Use the activity's fold bounds in a full-window dialog. A platform-width dialog
 * has its own origin and otherwise centers its text directly over the crease. */
@Composable
internal fun FoldDialog(
    fold: FoldingFeature,
    dismiss: () -> Unit,
    dismissOutside: Boolean,
    content: @Composable () -> Unit
) {
    val configuration = LocalConfiguration.current
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = dismissOutside
    )) {
        CompositionLocalProvider(LocalConfiguration provides configuration) {
            Workspace(Modifier.fillMaxSize().safeDrawingPadding(), fold = fold) { space ->
                if (dismissOutside) Box(Modifier.fillMaxSize().clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = dismiss
                ))
                val panel: @Composable () -> Unit = {
                    Box(Modifier.fillMaxSize(), Alignment.Center) {
                        Box(Modifier.widthIn(max = 560.dp)) { content() }
                    }
                }
                if (space.first == null) panel()
                else space.Panes(main = {}, detail = panel)
            }
        }
    }
}

/** Keep the form and its primary action on the same side of a separating hinge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceSheet(dismiss: () -> Unit, content: @Composable () -> Unit) {
    // A dialog starts its own composition. Follow the workspace's night mode even
    // when its host activity overrides the system setting.
    val configuration = LocalConfiguration.current
    val textColor = panels.ink
    if (separatingFold() == null) {
        ModalBottomSheet(onDismissRequest = dismiss, containerColor = panels.sheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalContentColor provides textColor) { content() }
        }
        return
    }
    Dialog(onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalConfiguration provides configuration, LocalContentColor provides textColor) {
            Workspace(Modifier.fillMaxSize().safeDrawingPadding()) { space ->
                val panel: @Composable () -> Unit = {
                    Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(20.dp), color = panels.sheet) {
                        Box(Modifier.padding(vertical = 8.dp)) { content() }
                    }
                }
                if (space.first == null) panel()
                else space.Panes(main = { Box(Modifier.fillMaxSize().clickable(onClick = dismiss)) }, detail = panel)
            }
        }
    }
}

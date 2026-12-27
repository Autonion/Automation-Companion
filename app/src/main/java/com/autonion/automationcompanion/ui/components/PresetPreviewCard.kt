package com.autonion.automationcompanion.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.core.util.BitmapUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val ThumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)

/** Shared dashboard card for presets configured from captured screens. */
@Composable
internal fun PresetPreviewCard(
    name: String,
    summary: String,
    captureImagePath: String?,
    glyph: HomeGlyph,
    onClick: () -> Unit,
    onRun: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    useVerticalLayout: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(targetValue = if (isPressed) 0.97f else 1f, label = "scale")
    var thumbnail by remember(captureImagePath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(captureImagePath) {
        thumbnail = withContext(ThumbnailDispatcher) {
            captureImagePath?.let { BitmapUtils.decodeSampledBitmapFromFile(it, 320, 480) }
        }
    }

    val actions: @Composable () -> Unit = {
        IconButton(onClick = onRun) {
            Icon(Icons.Default.PlayArrow, if (glyph == HomeGlyph.Gesture) "Play preset" else "Run",
                Modifier.background(panels.soft.copy(.1f), CircleShape).padding(8.dp), tint = panels.soft)
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, "Delete preset", Modifier.size(21.dp), tint = panels.sub)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale }
        .workspaceSurface()
        .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick)
        .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)) {
        val stacked = useVerticalLayout || maxWidth < 279.dp ||
            (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f && maxWidth < 380.dp)
        Column(Modifier.fillMaxWidth()) {
            val image = thumbnail
            if (useVerticalLayout && image != null) {
                Image(image.asImageBitmap(), "Capture preview",
                    Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 12.dp).height(108.dp)
                        .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!useVerticalLayout && image != null) {
                    Image(image.asImageBitmap(), "Capture preview", Modifier.size(48.dp)
                        .clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                } else HomeIcon(glyph, Modifier.size(32.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, color = panels.ink,
                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (summary.isNotBlank()) Text(summary, fontSize = 12.sp, lineHeight = 18.sp,
                        color = panels.sub, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (!stacked) actions()
            }
            if (stacked) Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End) { actions() }
        }
    }
}

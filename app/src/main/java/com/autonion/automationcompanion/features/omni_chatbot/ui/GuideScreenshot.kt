package com.autonion.automationcompanion.features.omni_chatbot.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.features.omni_chatbot.companion.*
import com.autonion.automationcompanion.ui.components.panels

/** The image and highlight share a single transform even when the capture and window shapes differ. */
internal fun GuideFocus.frame(source: Size, viewport: Size, full: Boolean): Rect {
    val fit = minOf(viewport.width / source.width, viewport.height / source.height)
    val margin = minOf(viewport.width, viewport.height) * .035f
    val limit = minOf(
        (viewport.width - margin * 2) / (source.width * width / 360f),
        (viewport.height - margin * 2) / (source.height * height / 680f)
    )
    // Scale from width for portrait screenshots. On an ultrawide desktop capture,
    // the highlight is the only reliable limit on how far we can zoom in.
    val scale = when {
        full -> fit
        source.width > source.height -> limit
        else -> minOf(viewport.width / source.width * zoom, limit)
    }
    val w = source.width * scale
    val h = source.height * scale
    fun position(space: Float, extent: Float, center: Float, focus: Float, half: Float): Float {
        if (extent <= space) return (space - extent) / 2
        // Keep the control onscreen even when the framing also includes surrounding context.
        val start = maxOf(space - extent, margin - focus + half)
        val end = minOf(0f, space - margin - focus - half)
        return (space / 2 - center).coerceIn(start.coerceAtMost(end), end)
    }
    val left = position(viewport.width, w, w * centerX / 360f, w * centerX / 360f, w * width / 720f)
    val top = position(viewport.height, h, h * framingY / 680f, h * centerY / 680f, h * height / 1360f)
    return Rect(left, top, left + w, top + h)
}

@Composable
internal fun GuideScreenshot(step: WalkthroughStep, modifier: Modifier = Modifier, full: Boolean = false,
                             image: Painter = painterResource(step.screenshot)) {
    val shape = RoundedCornerShape(if (full) 0.dp else 18.dp)
    val outline = panels.edge
    val magnifier = rememberVectorPainter(Icons.Rounded.ZoomIn)
    Canvas(modifier.clip(shape).background(Color(0xFF0A0A15))
        .then(if (full) Modifier else Modifier.border(1.dp, outline, shape))
        .semantics { contentDescription = "Example · ${step.title}" }) {
        val focus = step.focus
        val frame = focus.frame(image.intrinsicSize, size, full)
        translate(frame.left, frame.top) {
            with(image) { draw(frame.size) }
            val xScale = frame.width / 360f
            val yScale = frame.height / 680f
            val offset = Offset((focus.centerX - focus.width / 2f) * xScale,
                (focus.centerY - focus.height / 2f) * yScale)
            val area = Size(focus.width * xScale, focus.height * yScale)
            val radius = CornerRadius(minOf(13.dp.toPx(), area.minDimension * .32f))
            drawRoundRect(Color(0xE0123C47), offset, area, radius, style = Stroke(5.dp.toPx()))
            drawRoundRect(Color(0xFF72F0DE), offset, area, radius, style = Stroke(2.4.dp.toPx()))
        }
        if (!full) {
            // Use the opposite corner so the hint doesn't cover the highlighted control.
            val left = frame.left + frame.width * focus.centerX / 360f < size.width / 2
            val top = frame.top + frame.height * focus.centerY / 680f < size.height / 2
            val inset = 24.dp.toPx()
            val center = Offset(if (left) size.width - inset else inset, if (top) size.height - inset else inset)
            drawCircle(Color(0xEB161829), 16.dp.toPx(), center)
            drawCircle(Color(0x80FFFFFF), 16.dp.toPx(), center, style = Stroke(1.dp.toPx()))
            val radius = 10.dp.toPx()
            translate(center.x - radius, center.y - radius) {
                with(magnifier) { draw(Size(radius * 2, radius * 2), colorFilter = ColorFilter.tint(Color.White)) }
            }
        }
    }
}

@Composable
internal fun FullScreenshot(state: GuideReaderState) {
    val step = state.step
    Column(Modifier.fillMaxSize().background(Color(0xFF0A0A15))) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(step.title, Modifier.weight(1f), color = Color.White, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            IconButton({ state.preview = false }) {
                Icon(Icons.Rounded.Close, "Close screenshot", tint = Color.White)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            ZoomableScreenshot(step)
        }
        Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 480.dp).fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton({ state.select(state.index - 1) }, enabled = state.index > 0,
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = .32f))) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous screenshot")
            }
            Text("${state.index + 1} / ${state.topic.steps.size}", color = Color.White)
            Button({
                if (state.last) state.preview = false else state.select(state.index + 1)
            }, contentPadding = PaddingValues(horizontal = 14.dp),
                colors = ButtonDefaults.buttonColors(Color(0xFFBDB5FF), Color(0xFF171337))) {
                Text(if (state.last) "Done" else "Next")
                if (!state.last) Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.padding(start = 6.dp).size(18.dp))
            }
        }
    }
}

@Composable
private fun ZoomableScreenshot(step: WalkthroughStep) {
    val image = painterResource(step.screenshot)
    var zoom by remember(step) { mutableFloatStateOf(1f) }
    var offset by remember(step) { mutableStateOf(Offset.Zero) }
    GuideScreenshot(step, Modifier.fillMaxSize().pointerInput(step, image) {
        detectTransformGestures { center, pan, factor, _ ->
            val newZoom = (zoom * factor).coerceIn(1f, 4f)
            val delta = center - Offset(size.width / 2f, size.height / 2f)
            val translated = (offset - delta) * (newZoom / zoom) + delta + pan
            val source = image.intrinsicSize
            val scale = minOf(size.width / source.width, size.height / source.height) * newZoom
            val x = (source.width * scale - size.width).coerceAtLeast(0f) / 2
            val y = (source.height * scale - size.height).coerceAtLeast(0f) / 2
            offset = Offset(translated.x.coerceIn(-x, x), translated.y.coerceIn(-y, y))
            zoom = newZoom
        }
    }.graphicsLayer {
        scaleX = zoom
        scaleY = zoom
        translationX = offset.x
        translationY = offset.y
    }, full = true, image = image)
}

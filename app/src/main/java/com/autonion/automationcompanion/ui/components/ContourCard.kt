package com.autonion.automationcompanion.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal enum class Contour { Wave, Left, Right, Side }

/** Coordinates within a row, so adjacent cards share one blue to violet gradient. */
internal data class CardPosition(val column: Int, val columns: Int, val fade: Float)

@Composable
internal fun ContourCard(
    position: CardPosition,
    contour: Contour,
    small: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val dark = isSystemInDarkTheme()
    val radius = if (small || contour == Contour.Side) 20.dp else 24.dp
    val shape = RoundedCornerShape(radius)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .97f else 1f, tween(130), label = "Feature press")

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(3.dp, shape, clip = false, ambientColor = Color(0xFF293260), spotColor = Color(0xFF293260))
            .clip(shape)
            .drawWithCache {
                val (column, columns, fade) = position
                val gap = 16.dp.toPx()
                val start = -column * (size.width + gap)
                val end = start + columns * (size.width + gap) - gap
                // Interpolate the sRGB stops just like the design's paint styles.
                fun gradient(stops: List<Color>, neutral: Color): Brush {
                    fun mix(a: Float, b: Float) = a + (b - a) * fade
                    return Brush.horizontalGradient(stops.map {
                        Color(mix(it.red, neutral.red), mix(it.green, neutral.green), mix(it.blue, neutral.blue))
                    }, start, end)
                }
                val surface = if (dark) gradient(darkFill, Color(0xFF1B1E28))
                    else gradient(lightFill, Color(0xFFFDFDFF))
                val edge = if (dark) gradient(darkEdge, Color(0xFF383C4B))
                    else gradient(lightEdge, Color(0xFFE0E3EE))
                val low = if (dark) Color(0xFF181C31) else Color.White
                val shade = Brush.verticalGradient(listOf(low.copy(alpha = 0f), low.copy(alpha = if (dark) .15f else .38f)))
                val reflection = (1f - fade * .92f) * if (dark) .11f else .23f
                fun glow(x: Float, col: Color, radius: Float) = Brush.radialGradient(
                    listOf(col.copy(alpha = reflection), col.copy(alpha = 0f)), Offset(x, 0f), radius
                )
                val right = columns > 1 && column == columns - 1
                val left = columns > 1 && column == 0
                val cool = if (right) Color(0xFFB0A7FF) else if (dark) Color(0xFF74C9FC) else Color(0xFFBFDFFF)
                val warm = if (left) Color(0xFF90B9FA) else if (dark) Color(0xFFAF95FF) else Color(0xFFCEBEFF)
                val coolGlow = glow(0f, cool, size.height * .72f)
                val warmGlow = glow(size.width * .91f, warm, if (small) 70.dp.toPx() else 105.dp.toPx())
                val lineColor = when (contour) {
                    Contour.Right -> if (dark) Color(0xFFBBA8FF) else Color(0xFF8256B6)
                    Contour.Wave -> if (dark) Color(0xFFB2BFFF) else Color(0xFF726CA5)
                    else -> if (dark) Color(0xFF88CEFC) else Color(0xFF518CBD)
                }
                val alpha = if (dark) .221f * (1f - .5f * fade) else .23f * (1f - .44f * fade)
                fun tint(f: Float) = lineColor.copy(alpha = alpha * f)
                val lines = when (contour) {
                    Contour.Wave -> Brush.horizontalGradient(
                        .20f to tint(0f), .34f to tint(.65f), .52f to tint(1f), .73f to tint(.77f), 1f to tint(.05f)
                    )
                    Contour.Side -> Brush.horizontalGradient(
                        0f to tint(.65f), .40f to tint(.93f), .77f to tint(.57f), 1f to tint(0f),
                        endX = size.width.coerceAtMost(364.dp.toPx())
                    )
                    else -> Brush.horizontalGradient(
                        .28f to tint(0f), .49f to tint(.55f), .84f to tint(.98f), 1f to tint(.87f)
                    )
                }
                val paths = contours(contour, size, density, small)
                val hairline = Stroke(1.dp.toPx())
                val half = hairline.width / 2
                val corner = CornerRadius(radius.toPx() - half)
                onDrawBehind {
                    drawRect(surface)
                    drawRect(shade)
                    drawRect(coolGlow)
                    drawRect(warmGlow)
                    drawPath(paths, lines, style = hairline)
                    drawRoundRect(edge, Offset(half, half), Size(size.width - 2 * half, size.height - 2 * half), corner, style = hairline)
                }
            }
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
    ) { content() }
}

private val darkFill = listOf(Color(0xFF19334B), Color(0xFF202C47), Color(0xFF252743), Color(0xFF2B264A), Color(0xFF332753))
private val lightFill = listOf(Color(0xFFE0F2FF), Color(0xFFE7EFFE), Color(0xFFEFF0FF), Color(0xFFEEEAFE), Color(0xFFEFE5FF))
private val darkEdge = listOf(Color(0xFF496580), Color(0xFF3C5272), Color(0xFF42486C), Color(0xFF504674), Color(0xFF60518B))
private val lightEdge = listOf(Color(0xFFC5DDEE), Color(0xFFCEDAF0), Color(0xFFDADCF2), Color(0xFFDAD4F4), Color(0xFFDCCFF0))

// The two horizontal patterns use 364 and 174 unit artboards. Side lines stay by the icon.
private fun contours(kind: Contour, size: Size, dp: Float, small: Boolean) = Path().apply {
    val x = when (kind) {
        Contour.Wave -> size.width / 364f
        Contour.Side -> dp
        else -> size.width / 174f
    }
    val y = if (kind == Contour.Side) size.height / 116f else dp
    for (i in 0..8) {
        val r = i / 8f
        when (kind) {
            Contour.Wave -> {
                moveTo(66*x, (53-19*r)*y)
                cubicTo(128*x, (69-28*r)*y, 139*x, (-2-6*r)*y, 195*x, (17-13*r)*y)
                cubicTo(251*x, (36-20*r)*y, 265*x, (89-54*r)*y, 386*x, (-23-3*r)*y)
            }
            Contour.Left -> {
                moveTo((69+64*r)*x, -8*y)
                cubicTo((96+39*r)*x, (18-3*r)*y, (113+35*r)*x, (43-28*r)*y, 185*x, (if (small) 46-29*r else 52-30*r)*y)
            }
            Contour.Right -> {
                moveTo(48*x, (48-17*r)*y)
                cubicTo(90*x, (48-45*r)*y, 122*x, (9-15*r)*y, 187*x, (if (small) 30+16*r else 32+21*r)*y)
            }
            Contour.Side -> {
                moveTo((22+52*r)*x, -5*y)
                cubicTo((59+15*r)*x, 31*y, (16+62*r)*x, 28*y, (1+31*r)*x, 52*y)
                cubicTo(-14*x, 76*y, (-6+21*r)*x, 102*y, (37+65*r)*x, 130*y)
            }
        }
    }
}

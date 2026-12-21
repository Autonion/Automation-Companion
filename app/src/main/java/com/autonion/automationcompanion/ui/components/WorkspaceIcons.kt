package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The two strokes of each 24-unit Floating Duotone component in the editor and desktop boards. */
internal enum class WorkspaceGlyph(val primary: String, val accent: String) {
    Devices("M4 5h14v11H3V6q0-1 1-1m2 14h7m-4-3v3", "M15 10h6v10h-6zM17.5 17.5h.1"),
    Rules("M4 6h8l4 6-4 6H4M8 6h4", "M7 6a2 2 0 1 1-4 0 2 2 0 0 1 4 0M7 18a2 2 0 1 1-4 0 2 2 0 0 1 4 0M21 12a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0"),
    Flows("M6 7v10h11M7 6h6q4 0 4 4v5", "M3 3h6v6H3zM14 14h6v6h-6z"),
    Ask("M7 17l-3 3V7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3v7a3 3 0 0 1-3 3Z", "M8 9l2 2-2 2m5-1h3"),
    Remote("M6 6q0-3 3-3h6q3 0 3 3v12q0 3-3 3H9q-3 0-3-3zM12 7v5m-2.5-2.5h5M11 17h2", "M12 7v5M9.5 9.5h5M11 17h2"),
    Image("M20 11v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h7M4 16l5-5 5 5 2-2 4 4", "M18 2v7M14.5 5.5h7"),
    Tap("M4 8V4h4M16 4h4v4M4 16v4h4", "M10 10l11 4-5 2-2 5Z"),
    Launch("M20 13v5a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h5", "M10 14L20 4m-7 0h7v7"),
    Play("M6 4h12q3 0 3 3v10q0 3-3 3H6q-3 0-3-3V7q0-3 3-3", "M10 9l5 3-5 3Z"),
    Search("M17.5 10.5a7 7 0 1 1-14 0 7 7 0 1 1 14 0M16 16l5 5", "M8 11a3 3 0 0 1 3-3"),
    Type("M4 7V5h16v2M12 5v14", "M8 19h8"),
    Scan("M3 8V4h5M16 4h5v4M3 16v4h5M21 16v4h-5", "M7 12q5-8 10 0-5 8-10 0ZM12 12h.01"),
    Clipboard("M8 5H5v16h14V5h-3", "M9 3h6v4H9ZM9 12h6M9 16h4"),
    Time("M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0", "M12 7v6l3 2"),
    Repeat("M4 10V8q0-3 3-3h12l-3-3M16 8l3-3", "M20 14v2q0 3-3 3H5l3 3M8 16l-3 3"),
    Swipe("M12 4v12M7 11l5 5 5-5", "M7 20h10"),
    Gear("M3 7h10M17 7h4M3 17h3M10 17h11", "M17 7a2 2 0 1 1-4 0 2 2 0 0 1 4 0M10 17a2 2 0 1 1-4 0 2 2 0 0 1 4 0"),
    Meet("M5 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2", "M15 11l6-4v10l-6-4"),
    Work("M3 7h18v13H3zM8 7V4h8v3", "M3 11q9 4 18 0M12 12v3"),
    Network("M3 12a9 9 0 1 0 18 0 9 9 0 1 0-18 0M4 12h16", "M12 3q-8 9 0 18 8-9 0-18"),
    Computer("M4 4h16v12H4zM7 20h10M12 16v4", "M8 11l3-3 3 3 2-2"),
    Laptop("M4 17V5h16v12M2 18h20l-2 2H4z", "M10 16h4"),
    Power("M6 6a9 9 0 1 0 12 0", "M12 2v9"),
    Link("M9 15l6-6M7 10L5 12a5 5 0 0 0 7 7l2-2m-4-10 2-2a5 5 0 1 1 7 7l-2 2", "M8 16l8-8"),
    Phone("M6 3h12v18H6z", "M11 17h2"),
    Moon("M13 3a9 9 0 1 0 8 10q-10 1-8-10", "M17 4v5M14.5 6.5h5"),
    Folder("M2.5 6q0-2 2-2h5l3 3h7q2 0 2 2v9q0 2-2 2h-15q-2 0-2-2Z", "M8 13h8"),
    Trace("M5 3h14q3 0 3 6v6q0 6-5 6H7q-5 0-5-6V9q0-6 3-6Z", "M8 8v3M16 8v3M9 15q3 3 6 0")
}

@Composable
internal fun workspaceVector(glyph: WorkspaceGlyph): ImageVector {
    val dark = isSystemInDarkTheme()
    val violet = panels.violet
    return remember(glyph, dark) {
        val icon = ImageVector.Builder(glyph.name, 24.dp, 24.dp, 24f, 24f)
        fun line(data: String, color: Color) {
            icon.addPath(addPathNodes(data), stroke = SolidColor(color), strokeLineWidth = 1.9f,
                strokeLineJoin = StrokeJoin.Round, strokeLineCap = StrokeCap.Round)
        }
        line(glyph.primary, if (dark) Color(0xFF96DEFB) else Color(0xFF397FAF))
        line(glyph.accent, violet)
        icon.build()
    }
}

@Composable
internal fun WorkspaceIcon(glyph: WorkspaceGlyph, modifier: Modifier = Modifier, description: String? = null) {
    Image(workspaceVector(glyph), description, modifier)
}

/** Linked desktop and phone illustration, in the board's 180 × 112 viewport. */
@Composable
internal fun DesktopArt(modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val paths = remember {
        listOf(
            "M76 77h15l3 16H73Z",
            "M30 68V45q15-20 43 0t60-7v28q0 7-6 7H37q-7 0-7-5",
            "M30 67V54q22 20 42 2t61-4v15q0 6-6 6H37q-7 0-7-6",
            "M74 44l5 5 10-11",
            "M126 93h10",
            "M122 65q9-9 18 0m-14 5q5-5 10 0"
        ).map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(modifier.aspectRatio(180f / 112f)) {
        val blue = if (dark) Color(0xFF9FDBFF) else Color(0xFF4267AC)
        val purple = if (dark) Color(0xFFBDA4FF) else Color(0xFF7950BA)
        val bg = if (dark) Color(0xFF1F2850) else Color(0xFFF1F6FF)
        val base = if (dark) Color(0xFF4661A0) else Color(0xFFB8D0FE)
        val metal = Brush.linearGradient(listOf(blue, purple), Offset(26f, 14f), Offset(137f, 81f))
        val glass = Brush.linearGradient(listOf(bg, base), Offset(30f, 18f), Offset(133f, 73f))
        scale(size.width / 180f, size.height / 112f, Offset.Zero) {
            rotate(-12f, Offset(90f, 64f)) {
                drawOval(blue, Offset(10f, 17f), Size(156f, 78f), alpha = .27f, style = Stroke(1f))
                drawOval(blue, Offset(2f, 10f), Size(172f, 92f), alpha = .14f, style = Stroke(1f))
            }
            drawPath(paths[0], metal)
            drawRoundRect(metal, Offset(55f, 90f), Size(53f, 5f), CornerRadius(2.5f))
            drawRoundRect(metal, Offset(26f, 14f), Size(111f, 67f), CornerRadius(8f))
            drawRoundRect(glass, Offset(30f, 18f), Size(103f, 55f), CornerRadius(5f))
            drawPath(paths[1], purple, alpha = .4f)
            drawPath(paths[2], blue, alpha = .63f)
            drawCircle(bg, 15f, Offset(82f, 44f))
            drawPath(paths[3], metal, style = Stroke(4f, cap = StrokeCap.Round))
            drawRoundRect(bg, Offset(111f, 37f), Size(40f, 66f), CornerRadius(9f))
            drawRoundRect(metal, Offset(113f, 39f), Size(36f, 62f), CornerRadius(8f))
            drawRoundRect(glass, Offset(116f, 42f), Size(30f, 56f), CornerRadius(6f))
            drawPath(paths[4], purple, style = Stroke(3f, cap = StrokeCap.Round))
            drawPath(paths[5], metal, style = Stroke(3f, cap = StrokeCap.Round))
            drawCircle(blue, 1.7f, Offset(131f, 75f))
            drawCircle(purple, 4f, Offset(13f, 62f))
            drawCircle(blue, 3f, Offset(149f, 19f))
        }
    }
}

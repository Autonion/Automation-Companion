package com.autonion.automationcompanion.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

internal enum class HomeGlyph { Gesture, Recognition, Visual, Flow, SignalHub, Debugger, Devices, Chat,
    Location, Battery, Time, Network, Apps, Shield, Backup, Notes, Profile, Mail, Ticket, Device, Cloud, Archive, Folder, Book
}

/** The 24-unit Floating Duotone artwork. The parent card supplies the accessible label. */
@Composable
internal fun HomeIcon(glyph: HomeGlyph, modifier: Modifier = Modifier, description: String? = null) {
    val dark = isSystemInDarkTheme() || glyph == HomeGlyph.Chat
    val vector = remember(glyph, dark) { homeVector(glyph, dark) }
    Image(vector, contentDescription = description, modifier)
}

private fun homeVector(glyph: HomeGlyph, dark: Boolean): ImageVector {
    val chat = glyph == HomeGlyph.Chat
    val blue = when {
        chat -> listOf(Color(0xFF9BFEFF), Color(0xFF52D3FF), Color(0xFF3684FF))
        dark -> listOf(Color(0xFFAFD9FA), Color(0xFF94C7F1), Color(0xFF85B6E9))
        else -> listOf(Color(0xFF5286B8), Color(0xFF3A72A7), Color(0xFF2B5F94))
    }
    val violet = when {
        chat -> listOf(Color(0xFFD7CEFF), Color(0xFFAD98FF), Color(0xFF8553FF))
        dark -> listOf(Color(0xFFD6CBFA), Color(0xFFC5B5F5), Color(0xFFB5A4E9))
        else -> listOf(Color(0xFF7865B5), Color(0xFF6553A6), Color(0xFF534592))
    }
    val sky = Brush.linearGradient(blue, Offset(4f, 2f), Offset(18f, 21f))
    val iris = Brush.linearGradient(violet, Offset(5f, 2f), Offset(18f, 22f))
    // The second set of drawings uses the original 48-unit Figma viewport.
    val unit = if (glyph <= HomeGlyph.Chat) 24f else 48f
    val icon = ImageVector.Builder(glyph.name, 24.dp, 24.dp, unit, unit)
    val fade = Brush.linearGradient(
        if (dark) listOf(Color(0xFF96DEFB), Color(0xFFA8B9FC))
        else listOf(Color(0xFF397FAF), Color(0xFF5D5CB2)), Offset.Zero, Offset(21.6f, 48f)
    )
    val purple = SolidColor(if (dark) Color(0xFFBEA6FF) else Color(0xFF6648A7))
    val cutout = SolidColor(if (dark) Color(0xFF222638) else Color(0xFFF6F6FC))
    fun fill(brush: Brush, data: String) {
        icon.addPath(addPathNodes(data), fill = brush, pathFillType = PathFillType.EvenOdd)
    }
    fun line(brush: Brush, width: Float, data: String) {
        icon.addPath(addPathNodes(data), stroke = brush, strokeLineWidth = width, strokeLineCap = StrokeCap.Round)
    }
    fun dot(brush: Brush, x: Float, y: Float, r: Float) {
        fill(brush, "M${x - r} $y a$r $r 0 1 0 ${2 * r} 0 a$r $r 0 1 0 ${-2 * r} 0Z")
    }

    when (glyph) {
        HomeGlyph.Gesture -> {
            line(sky, 2.2f, "M5.2 9.6a5.15 5.15 0 1 1 8.9-2.2")
            fill(iris, "M7.35 15.2V6.75a1.7 1.7 0 0 1 3.4 0v5.19c0 .58.95.58.95 0v-1.6a1.45 1.45 0 0 1 2.9 0v2.31c0 .58.9.58.9 0v-1.1a1.4 1.4 0 0 1 2.8 0v2.3c0 .58.9.58.9 0v-.7c0-1.9 2.6-1.75 2.6.13V16c0 2.6-1.2 4.25-2.4 5.66-.36.4-1 .64-1.53.64h-6.65c-.82 0-1.34-.3-1.95-.82L3 15.28c-1.97-2.1.48-4.32 2.4-2.72Z")
        }
        HomeGlyph.Recognition -> {
            line(sky, 2.5f, "M2.9 8V5.4a2.5 2.5 0 0 1 2.5-2.5H8m8 0h2.6a2.5 2.5 0 0 1 2.5 2.5V8M2.9 16v2.6a2.5 2.5 0 0 0 2.5 2.5H8")
            fill(iris, "M9 7.6c-1-.4-1.8.38-1.48 1.38l4.82 12.24c.38 1 1.78.93 2.03-.12l1.07-4.02 4.2 4.23c1.34 1.36 3.21-.65 1.93-1.89l-4.26-4.23 4.09-1.07c1.05-.3 1.05-1.65.08-2.03Z")
        }
        HomeGlyph.Visual -> {
            fill(sky, "M2 15.1V6.5A3.5 3.5 0 0 1 5.5 3h13A3.5 3.5 0 0 1 22 6.5V11h-2.15l.12-1.6c.12-1.6-1.85-2.34-2.95-1.14l-4.1 4.53-3.37-3.17A1.75 1.75 0 0 0 7 9.58Zm9.65-8.5a1.62 1.62 0 1 0 3.24 0 1.62 1.62 0 1 0-3.24 0")
            fill(iris, "m2.05 17.2 6.2-6.12 3.62 3.13-1.42 1.7A1.8 1.8 0 0 0 11.8 19H14l-.4 1.46H5.5a3.5 3.5 0 0 1-3.45-3.26")
            fill(iris, "m18.59 9.55-.74 4.68h4.05c.67 0 1.05.7.52 1.24l-6.15 6.78c-.49.55-1.19.21-1.08-.39l.74-4.41h-4.04c-.68 0-.9-.61-.48-1.11l6.13-7.15c.47-.5 1.18-.31 1.05.36")
        }
        HomeGlyph.Flow -> {
            line(sky, 2.25f, "M6 6.05h10M9.9 6.05v9.35a2.5 2.5 0 0 0 2.5 2.5H16")
            dot(sky, 5.1f, 6.05f, 3.75f)
            for (y in listOf(2.3f, 14.2f)) {
                fill(iris, "M16.2 $y h3.6a2.2 2.2 0 0 1 2.2 2.2v3.1a2.2 2.2 0 0 1-2.2 2.2h-3.6a2.2 2.2 0 0 1-2.2-2.2v-3.1a2.2 2.2 0 0 1 2.2-2.2Z")
            }
        }
        HomeGlyph.SignalHub -> {
            line(iris, 2.1f, "M12 6.8V3.25M17 10.38L20.32 9.3M15.1 16.25L17.14 19.08M8.9 16.25L6.86 19.08M7 10.38L3.68 9.3")
            dot(iris, 12f, 3.25f, 2.45f)
            dot(iris, 20.32f, 9.3f, 2.45f)
            dot(iris, 17.14f, 19.08f, 2.45f)
            dot(iris, 6.86f, 19.08f, 2.45f)
            dot(iris, 3.68f, 9.3f, 2.45f)
            dot(sky, 12f, 12f, 3.42f)
        }
        HomeGlyph.Debugger -> {
            line(sky, 2.25f, "m7.7 2.4 2.2 2.2m6.4-2.2-2.2 2.2M6 11l-3-3m15 3 3-3M6 14H2.4M18 14h3.6M6.4 17 3 20m14.6-3 3.4 3")
            fill(sky, "M7.5 7.3a4.5 4.5 0 0 1 9 0Z")
            fill(iris, "M8.5 8.8h7a3.05 3.05 0 0 1 3 3v3.6c0 3.4-2.32 6.17-5.55 6.6v-8.35c0-1.29-1.9-1.29-1.9 0V22C7.82 21.57 5.5 18.8 5.5 15.4v-3.6a3.05 3.05 0 0 1 3-3Z")
        }
        HomeGlyph.Devices -> {
            fill(sky, "M12 15.8H4.6a3 3 0 0 1-3-3V5.9a3 3 0 0 1 3-3h11.7a3 3 0 0 1 3 3v1.22h-4.2A3.1 3.1 0 0 0 12 10.22Z")
            line(SolidColor(blue.last()), 2.35f, "M6 18.9h5")
            fill(iris, "M15.4 8.7h5a2 2 0 0 1 2 2v8.7a2 2 0 0 1-2 2h-5a2 2 0 0 1-2-2v-8.7a2 2 0 0 1 2-2Zm1.55 9c-1.17 0-1.17 1.55 0 1.55h1.9c1.17 0 1.17-1.55 0-1.55Z")
        }
        HomeGlyph.Chat -> {
            fill(iris, "M3.48 16.33 2.37 21c-.2.9.57 1.28 1.25.98l4.93-2.08c7.82 2.35 13.9-2.08 13.9-9 0-5.02-4.24-9.05-10.46-9.05S1.55 5.88 1.55 10.9c0 2.2.66 3.99 1.93 5.43Z")
            fill(SolidColor(Color(0xFF21194D)), "M10 5.49h4a5.67 5.67 0 0 1 0 11.65h-4a5.67 5.67 0 0 1 0-11.65Z")
            line(sky, 1.77f, "M8.63 9v2.29M15.37 9v2.29m-5.29 2.16q1.92 1.96 3.84 0")
        }
        HomeGlyph.Location -> {
            fill(fade, "M24 3A14 14 0 0 0 10 17c0 8 9 17 12 20a3 3 0 0 0 4 0c3-3 12-12 12-20A14 14 0 0 0 24 3Z M24 11a6 6 0 1 1 0 12 6 6 0 1 1 0-12Z")
            line(purple, 4f, "M12 31Q-5 39 24 43Q53 39 36 31")
        }
        HomeGlyph.Battery -> {
            fill(fade, "M9 12h25a6 6 0 0 1 6 6v13a6 6 0 0 1 -6 6h-25a6 6 0 0 1 -6 -6v-13a6 6 0 0 1 6 -6Z")
            line(fade, 4f, "M43 21v7")
            fill(purple, "M26 4 11 26h10l-3 17 15-22H23Z")
            line(cutout, 2.4f, "M26 4 11 26h10l-3 17 15-22H23Z")
        }
        HomeGlyph.Time -> {
            line(fade, 5f, "M5 24a19 19 0 1 0 38 0a19 19 0 1 0 -38 0Z")
            line(purple, 5f, "M24 12v13l9 5")
            fill(purple, "M20.5 25a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0Z")
        }
        HomeGlyph.Network -> {
            line(fade, 5.4f, "M4 15Q24-1 44 15M10.5 23Q24 12 37.5 23")
            line(purple, 5f, "M17 31q7-6 14 0")
            fill(purple, "M19.8 39a4.2 4.2 0 1 0 8.4 0a4.2 4.2 0 1 0 -8.4 0Z")
        }
        HomeGlyph.Apps -> {
            fill(fade, "M9 5h7a5 5 0 0 1 5 5v7a5 5 0 0 1 -5 5h-7a5 5 0 0 1 -5 -5v-7a5 5 0 0 1 5 -5Z")
            fill(fade, "M31 5h7a5 5 0 0 1 5 5v7a5 5 0 0 1 -5 5h-7a5 5 0 0 1 -5 -5v-7a5 5 0 0 1 5 -5Z")
            fill(fade, "M9 27h7a5 5 0 0 1 5 5v7a5 5 0 0 1 -5 5h-7a5 5 0 0 1 -5 -5v-7a5 5 0 0 1 5 -5Z")
            fill(purple, "M26 26 46 33 38 36 34 45Z")
        }
        HomeGlyph.Shield -> {
            fill(fade, "M24 3 42 10v11c0 11-8 20-18 24C14 41 6 32 6 21V10Z")
            fill(purple, "M16.5 30a13.5 13.5 0 1 0 27 0a13.5 13.5 0 1 0 -27 0Z")
            line(cutout, 3f, "M16.5 30a13.5 13.5 0 1 0 27 0a13.5 13.5 0 1 0 -27 0Z")
            line(cutout, 4f, "M24 30h12")
        }
        HomeGlyph.Backup -> {
            fill(purple, "M4 18h40v20a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5Z")
            fill(fade, "M6 9h36a4 4 0 0 1 4 4v4a4 4 0 0 1 -4 4h-36a4 4 0 0 1 -4 -4v-4a4 4 0 0 1 4 -4Z")
            line(cutout, 4f, "M18 29h12")
        }
        HomeGlyph.Notes -> {
            fill(fade, "M8 5h31v30q0 8-7 8H13q-7 0-7-7V5Z")
            line(cutout, 3.8f, "M13 14h18M13 22h11M13 30h7")
            fill(purple, "M36 19Q37 29 47 31 37 33 36 44 34 33 24 31 34 29 36 19")
            line(cutout, 2f, "M36 19Q37 29 47 31 37 33 36 44 34 33 24 31 34 29 36 19")
        }
        HomeGlyph.Profile -> {
            fill(fade, "M12 13a10 10 0 1 0 20 0a10 10 0 1 0 -20 0Z")
            fill(purple, "M3 40q0-14 19-14t19 14q-1 2-4 2H7Q3 42 3 40")
            line(cutout, 8f, "m28 33 5 5 11-13")
            line(fade, 4f, "m28 33 5 5 11-13")
        }
        HomeGlyph.Mail -> {
            fill(fade, "M8 9h32a5 5 0 0 1 5 5v21a5 5 0 0 1 -5 5h-32a5 5 0 0 1 -5 -5v-21a5 5 0 0 1 5 -5Z")
            line(cutout, 4f, "M5 12 24 26 43 12")
            fill(purple, "m3 34 14-11 7 5 7-5 14 11v2q0 4-5 4H8q-5 0-5-4Z")
        }
        HomeGlyph.Ticket -> {
            fill(fade, "M5 9a4 4 0 0 1 4-4h30q4 0 4 4v23q0 4-4 4H22L11 45v-9H9q-4 0-4-4Z")
            fill(purple, "M18 29a14 14 0 1 0 28 0a14 14 0 1 0 -28 0Z")
            line(cutout, 3f, "M18 29a14 14 0 1 0 28 0a14 14 0 1 0 -28 0Z")
            line(cutout, 4f, "M32 22v8M32 35v1")
        }
        HomeGlyph.Device -> {
            fill(fade, "M16 3h16a6 6 0 0 1 6 6v30a6 6 0 0 1 -6 6h-16a6 6 0 0 1 -6 -6v-30a6 6 0 0 1 6 -6Z")
            fill(cutout, "M16 7h16a2 2 0 0 1 2 2v25a2 2 0 0 1 -2 2h-16a2 2 0 0 1 -2 -2v-25a2 2 0 0 1 2 -2Z")
            line(cutout, 3f, "M20 40h8")
            fill(purple, "m24 10 3 8 7 3-7 3-3 8-3-8-7-3 7-3Z")
        }
        HomeGlyph.Cloud -> {
            fill(fade, "M13 38a11 11 0 0 1-2-22 14 14 0 0 1 27 2 10 10 0 0 1-2 20Z")
            line(cutout, 5f, "M30 19 19 42")
            line(purple, 5f, "m15 24-7 7 7 7M35 24l7 7-7 7")
        }
        HomeGlyph.Archive -> {
            line(fade, 5f, "M6 24A18 18 0 1 1 12 38")
            fill(fade, "M3 10v14h14Z")
            line(purple, 5f, "M24 14v11l8 5")
        }
        HomeGlyph.Folder -> {
            fill(fade, "M4 12q0-5 5-5h11l6 6h13q5 0 5 5v18q0 4-4 4H8q-4 0-4-4Z")
            fill(purple, "M4 20h40v16q0 4-4 4H8q-4 0-4-4Z")
        }
        HomeGlyph.Book -> {
            fill(fade, "M3 8q11-4 19 3v30q-9-6-19-3Z")
            fill(purple, "M45 8q-11-4-19 3v30q9-6 19-3Z")
        }
    }
    return icon.build()
}

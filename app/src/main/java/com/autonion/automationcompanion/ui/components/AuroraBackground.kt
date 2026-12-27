package com.autonion.automationcompanion.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.random.Random

@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    forceDark: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = forceDark || isSystemInDarkTheme()
    val base = if (isDark) Color(0xFF0F1115) else Color(0xFFF3F6FD)
    AmbientMotionBox(modifier.fillMaxSize().background(base)) {
        AuroraLights(isDark)
        content()
    }
}

@Composable
private fun AuroraLights(isDark: Boolean) {
    val time by rememberAmbientTime(durationMillis = 6800)
    val noise = remember {
        Paint().apply {
            alpha = 10
            shader = BitmapShader(generateNoiseBitmap(100, 100), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    Spacer(Modifier.fillMaxSize().drawWithCache {
        val purple = if (isDark) Color(0xFF7C4DFF).copy(alpha = 0.32f) else Color(0xFFE1BEE7).copy(alpha = 0.65f)
        val blue = if (isDark) Color(0xFF00B0FF).copy(alpha = 0.26f) else Color(0xFFD1E4FF).copy(alpha = 0.65f)
        val right = Offset(size.width * 0.85f, size.height * 0.15f)
        val left = Offset(size.width * 0.1f, size.height * 0.05f)
        val rightRadius = size.width * 0.9f
        val leftRadius = size.width * 0.7f
        val rightGlow = Brush.radialGradient(listOf(purple, Color.Transparent), right, rightRadius)
        val leftGlow = Brush.radialGradient(listOf(blue, Color.Transparent), left, leftRadius)

        // Read time only during drawing. Translate cached gradients along the original paths.
        onDrawBehind {
            val slow = ambientPulse(time, 3400)
            translate(120f * ambientPulse(time, 2800), 72f * slow) {
                drawCircle(rightGlow, rightRadius, right)
            }
            translate(-108f * slow, 84f * ambientPulse(time, 3000)) {
                drawCircle(leftGlow, leftRadius, left)
            }
            drawIntoCanvas { it.nativeCanvas.drawPaint(noise) }
        }
    })
}

private fun generateNoiseBitmap(width: Int, height: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(width * height)
    
    for (i in pixels.indices) {
        val alpha = Random.nextInt(256)
        val gray = Random.nextInt(256)
        pixels[i] = AndroidColor.argb(alpha, gray, gray, gray)
    }
    
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap
}

package com.autonion.automationcompanion.ui.theme

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.core.view.WindowCompat

internal fun ComponentActivity.setEdgeToEdgeContent(content: @Composable () -> Unit) {
    // Android 15 enforces edge-to-edge for our target SDK. Older windows need to opt in.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }
    setContent(content = content)
}

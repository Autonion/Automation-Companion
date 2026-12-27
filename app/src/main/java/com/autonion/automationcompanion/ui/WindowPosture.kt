package com.autonion.automationcompanion.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo

// Keep the current hinge available across navigation and dialog boundaries. Starting
// a new listener on every page briefly lays out controls as if the device were flat.
private val LocalWindowLayout = staticCompositionLocalOf<State<WindowLayoutInfo?>?> { null }

@Composable
private fun windowLayout(): State<WindowLayoutInfo?>? {
    LocalWindowLayout.current?.let { return it }
    val activity = LocalActivity.current ?: return null
    if (LocalInspectionMode.current) return null
    val updates = remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
    return updates.collectAsState(initial = null)
}

@Composable
internal fun ProvideWindowLayout(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalWindowLayout provides windowLayout(), content = content)
}

@Composable
internal fun separatingFold(includeFlatFold: Boolean = false): FoldingFeature? =
    windowLayout()?.value?.displayFeatures?.filterIsInstance<FoldingFeature>()
        ?.firstOrNull { it.isSeparating || includeFlatFold }

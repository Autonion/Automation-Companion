package com.autonion.automationcompanion.ui

import com.autonion.automationcompanion.ui.components.HomeGlyph

internal enum class HomeFeature(
    val route: String,
    val glyph: HomeGlyph,
    val title: String,
    val description: String,
    val wideDescription: String = description
) {
    Gesture(AutomationRoutes.GESTURE, HomeGlyph.Gesture, "Gesture Recording",
        "Record taps and swipes across apps, then replay them as a macro.",
        "Record taps and swipes across apps, then replay them as a macro."),
    Recognition(AutomationRoutes.SCREEN_UNDERSTAND, HomeGlyph.Recognition, "UI Recognition AI",
        "Find controls and read text on screen.",
        "Find buttons, read text with OCR and identify elements on screen."),
    Visual(AutomationRoutes.VISUAL_TRIGGER, HomeGlyph.Visual, "Visual Triggers",
        "Act when an image appears on screen.",
        "Choose an image or screen region and act when it appears."),
    Flow(AutomationRoutes.FLOW_BUILDER, HomeGlyph.Flow, "Flow Builder",
        "Describe a task, show it on screen or connect nodes."),
    Context(AutomationRoutes.SYSTEM_CONTEXT, HomeGlyph.SignalHub, "System Context",
        "Location, time, battery", "Start automations by location, time, Wi-Fi or battery level."),
    Debugger(AutomationRoutes.DEBUGGER, HomeGlyph.Debugger, "Debugger",
        "Review activity logs", "Review activity and troubleshoot failed runs."),
    Sync(AutomationRoutes.CROSS_DEVICE, HomeGlyph.Devices, "Cross-Device Sync",
        "Link your phone and desktop automations.",
        "Pair your desktop to run flows, share your clipboard or use your phone as a remote.")
}

internal enum class HomePane { Whole, First, Second }
internal enum class CardLayout { Hero, Tile, Small, Horizontal, Grid }

internal data class HomeRow(val features: List<HomeFeature>, val layout: CardLayout, val fade: Float)

/** Use the available pane width after insets, also when Android resizes an existing window. */
internal fun homeRows(width: Int, fontScale: Float, pane: HomePane, book: Boolean = false): List<HomeRow> {
    val scale = fontScale.coerceAtLeast(1f)
    val tools = HomeFeature.entries
    val first = tools.take(3)
    val second = tools.drop(3)
    val sideBySide = width >= 336 * scale
    val horizontal = if (width >= 280 * scale) CardLayout.Horizontal else CardLayout.Grid
    val two = width >= 600 && width >= 480 * scale
    val three = width >= 900 && width >= 735 * scale
    // A separating hinge gets two independent scroll areas. Neither contains a spanning card.
    if (book && pane != HomePane.Whole) {
        val recording = pane == HomePane.First
        val toolsInPane = if (recording) first else second
        return toolsInPane.mapIndexed { index, tool ->
            HomeRow(listOf(tool), if (recording) CardLayout.Grid else horizontal,
                .88f * index / toolsInPane.lastIndex)
        }
    }
    if (pane == HomePane.First) {
        return if (width >= 720 * scale) listOf(HomeRow(first, CardLayout.Grid, 0f))
        else first.mapIndexed { index, tool ->
            HomeRow(listOf(tool), if (index == 0) CardLayout.Hero else horizontal, index * .22f)
        }
    }
    if (pane == HomePane.Second) {
        return second.chunked(if (two) 2 else 1).mapIndexed { index, row ->
            HomeRow(row, if (two && width < 730 * scale) CardLayout.Grid else horizontal,
                .52f + index * (if (two) .36f else .12f))
        }
    }
    if (two) {
        val rows = tools.dropLast(1).chunked(if (three) 3 else 2)
        return rows.mapIndexed { i, row -> HomeRow(row, CardLayout.Grid, .65f * i / rows.lastIndex) } +
            HomeRow(listOf(HomeFeature.Sync), horizontal, .88f)
    }
    return buildList {
        add(HomeRow(listOf(HomeFeature.Gesture), CardLayout.Hero, 0f))
        fun pair(a: HomeFeature, b: HomeFeature, layout: CardLayout, fade: Float) {
            if (sideBySide) add(HomeRow(listOf(a, b), layout, fade))
            else {
                add(HomeRow(listOf(a), horizontal, fade))
                add(HomeRow(listOf(b), horizontal, fade))
            }
        }
        pair(HomeFeature.Recognition, HomeFeature.Visual, CardLayout.Tile, .24f)
        add(HomeRow(listOf(HomeFeature.Flow), horizontal, .52f))
        pair(HomeFeature.Context, HomeFeature.Debugger, CardLayout.Small, .73f)
        add(HomeRow(listOf(HomeFeature.Sync), horizontal, .88f))
    }
}

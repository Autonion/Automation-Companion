package com.autonion.automationcompanion.ui.components

import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.ui.AutomationRoutes

internal data class WhatsNewItem(
    val title: String,
    val category: String,
    val description: String,
    val glyph: HomeGlyph,
    val route: String? = null,
    val tag: String? = "NEW"
)

internal data class WhatsNewRelease(
    val versionName: String = BuildConfig.VERSION_NAME,
    val versionCode: Int = BuildConfig.VERSION_CODE,
    val releaseDate: String = "December 2026",
    val headline: String = "Record flows with Trace",
    val description: String = "Semantic Automation has moved to Flow Builder. Describe a task or show Trace what to look for, then approve each step before saving.",
    val youtubeUrl: String = YouTubeTutorials.WHATS_NEW,
    val features: List<WhatsNewItem>
)

internal object WhatsNewRepository {
    fun getCurrentRelease(versionName: String = BuildConfig.VERSION_NAME): WhatsNewRelease {
        return WhatsNewRelease(
            versionName = versionName,
            features = listOf(
                WhatsNewItem(
                    title = "Record with assistance",
                    category = "Flow Builder",
                    description = "On Android 14 or later, tap Trace to describe a task or point to a target. Choose Image Match or Screen Understanding and add more steps.",
                    glyph = HomeGlyph.Flow,
                    route = AutomationRoutes.FLOW_BUILDER
                ),
                WhatsNewItem(
                    title = "Use Ollama through Autonion Agent",
                    category = "Cross-Device Sync",
                    description = "Pair with Agent 2.1.0 or later and turn on Share local AI models. Choose the paired PC in assistant settings. Saved HTTP addresses are blocked.",
                    glyph = HomeGlyph.Devices,
                    route = AutomationRoutes.CROSS_DEVICE,
                    tag = "UPDATED"
                ),
                WhatsNewItem(
                    title = "Choose when to retry",
                    category = "Flow Builder",
                    description = "Set how often to look for a missing target and choose a retry count or keep trying until found or stopped.",
                    glyph = HomeGlyph.Archive,
                    route = AutomationRoutes.FLOW_BUILDER,
                    tag = "UPDATED"
                ),
                WhatsNewItem(
                    title = "Manage location automations",
                    category = "System Context",
                    description = "Check which boundaries are monitored and pause all location rules from the list, even when notifications are off.",
                    glyph = HomeGlyph.Location,
                    route = AutomationRoutes.SYSTEM_CONTEXT,
                    tag = "UPDATED"
                )
            )
        )
    }
}

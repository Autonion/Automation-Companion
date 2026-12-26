package com.autonion.automationcompanion.features.omni_chatbot.companion

import androidx.annotation.DrawableRes

// Coordinates are normalized to a 360 × 680 grid, including desktop and tall phone captures.
data class GuideFocus(
    val centerX: Int, val centerY: Int, val width: Int, val height: Int,
    val zoom: Float = 1f,
    val framingY: Int = centerY
)

enum class GuideDevice { Phone, Desktop, PhoneDemo, DesktopDemo }

data class WalkthroughStep(
    val title: String,
    val instruction: String,
    @param:DrawableRes val screenshot: Int,
    val focus: GuideFocus,
    val device: GuideDevice = GuideDevice.Phone
)

data class GuideTopic(val title: String, val steps: List<WalkthroughStep>)

data class WalkthroughScript(
    val featureId: String,
    val featureName: String,
    val route: String,
    val example: GuideTopic,
    val related: List<GuideTopic> = emptyList()
)

package com.autonion.automationcompanion.features.flow_automation.model

import kotlinx.serialization.Serializable

/**
 * Canvas position for a node in the flow editor.
 */
@Serializable
data class NodePosition(
    val x: Float = 0f,
    val y: Float = 0f
)

/** Shared by canvas hit testing, drawing, and automatic placement of recorded steps. */
object NodeDimensions {
    const val WIDTH = 550f
    const val HEIGHT = 175f
    const val HEADER_HEIGHT = 0f
    const val CORNER_RADIUS = 24f
    const val PORT_RADIUS = 20f
    const val PORT_HIT_RADIUS = 50f
    const val GRID_SIZE = 40f
    const val ICON_SIZE = 32f
    const val ROW_STEP = HEIGHT + 3 * GRID_SIZE
    const val COLUMN_STEP = WIDTH + 3 * GRID_SIZE
}

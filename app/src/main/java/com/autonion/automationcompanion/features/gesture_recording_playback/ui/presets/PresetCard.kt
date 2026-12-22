package com.autonion.automationcompanion.features.gesture_recording_playback.ui.presets

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.autonion.automationcompanion.ui.components.HomeGlyph
import com.autonion.automationcompanion.ui.components.PresetPreviewCard

/**
 * Preset item card with press scale animation and theme-aware styling.
 */
@Composable
fun PresetCard(
    name: String,
    subtitle: String = "",
    onClick: () -> Unit = {},
    onPlay: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    PresetPreviewCard(
        name = name,
        summary = subtitle,
        captureImagePath = null,
        glyph = HomeGlyph.Gesture,
        onClick = onClick,
        onRun = { onPlay(name) },
        onDelete = { onDelete(name) },
        modifier = modifier
    )
}

@Preview(showBackground = true)
@Composable
fun PresetCardPreview() {
    PresetCard(name = "Morning", subtitle = "Open music, set brightness")
}

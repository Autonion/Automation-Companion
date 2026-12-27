package com.autonion.automationcompanion.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autonion.automationcompanion.BuildConfig
import com.autonion.automationcompanion.core.tutorials.Tutorial
import com.autonion.automationcompanion.core.tutorials.TutorialStatus
import com.autonion.automationcompanion.core.tutorials.TutorialVideo
import com.autonion.automationcompanion.features.flow_automation.recorder.AssistedRecording
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceOrb
import com.autonion.automationcompanion.ui.components.*

@Composable
internal fun VideoTutorialsContent(onBack: (() -> Unit)?) {
    val catalog = currentTutorialCatalog()
    val videos = remember(catalog) {
        catalog.library(BuildConfig.VERSION_NAME, assistedRecording = AssistedRecording.supported)
            .entries.groupBy { it.value.status }
    }
    PanelPage("Video tutorials", onBack) {
        if (videos.isEmpty()) {
            AppPanel {
                PanelRow(HomeGlyph.Book, "No videos available", "You can still browse the FAQ in Omni-Chat.")
            }
            return@PanelPage
        }
        Text("Choose a video to open it on YouTube.", color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
        for (status in listOf(TutorialStatus.CURRENT, TutorialStatus.EARLIER)) {
            val entries = videos[status] ?: continue
            val earlier = status == TutorialStatus.EARLIER
            Spacer(Modifier.height(18.dp))
            AppPanel {
                Box(Modifier.fillMaxWidth()) {
                    ContourWave(Modifier.align(Alignment.TopEnd).width(140.dp).height(42.dp))
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(if (earlier) "Earlier version" else "Current version",
                            Modifier.semantics { heading() }, color = panels.ink,
                            fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                        if (earlier) Text("Some controls may look different.", color = panels.sub,
                            fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
                entries.forEach { (topic, video) ->
                    key(topic) { TutorialRow(topic, video) }
                }
            }
        }
    }
}

@Composable
private fun TutorialRow(topic: Tutorial, video: TutorialVideo) {
    val watch = openTutorialVideo(video)
    @Composable
    fun row(glyph: HomeGlyph?, title: String, detail: String, leading: (@Composable () -> Unit)? = null) {
        PanelRow(glyph, title, detail, onClick = watch, divider = true, leading = leading,
            trailing = { Icon(Icons.Default.PlayCircle, null, Modifier.size(24.dp), tint = panels.soft) })
    }
    when (topic) {
        Tutorial.WHATS_NEW, Tutorial.WHATS_NEW_1_2_0 ->
            row(HomeGlyph.Notes, "Autonion overview", "Take a tour of the app")
        Tutorial.GESTURE -> row(HomeGlyph.Gesture, "Gesture Recording", "Record and replay taps and swipes")
        Tutorial.SCREEN_UNDERSTANDING -> row(HomeGlyph.Recognition, "UI Recognition AI", "Select a control on screen")
        Tutorial.VISUAL_TRIGGERS -> row(HomeGlyph.Visual, "Visual Triggers", "Act when an image appears")
        Tutorial.FLOW_BUILDER -> row(HomeGlyph.Flow, "Flow Builder", "Connect steps on the canvas")
        Tutorial.RECORD_WITH_ASSISTANCE -> row(null, "Record with assistance",
            if (video.status == TutorialStatus.EARLIER) "Semantic Automation is now in Flow Builder"
            else "Review each step with Trace") {
            TraceOrb(Modifier.size(30.dp), compactIdle = true)
        }
        Tutorial.SYSTEM_CONTEXT -> row(HomeGlyph.SignalHub, "System Context", "Start with a time, place or device event")
        Tutorial.CROSS_DEVICE -> row(HomeGlyph.Devices, "Cross-Device Sync", "Connect a desktop to your phone")
        Tutorial.HARDWARE_REMOTE -> row(null, "Hardware Remote", "Use volume buttons as desktop shortcuts") {
            WorkspaceIcon(WorkspaceGlyph.Remote, Modifier.size(30.dp))
        }
        Tutorial.OMNI_CHAT -> row(HomeGlyph.Chat, "Omni-Chat", "Find answers and explore commands")
        Tutorial.DEBUGGER -> row(HomeGlyph.Debugger, "Debugger", "Check what happened during a run")
    }
}

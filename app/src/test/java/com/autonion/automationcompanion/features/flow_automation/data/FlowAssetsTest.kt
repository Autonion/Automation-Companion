package com.autonion.automationcompanion.features.flow_automation.data

import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import com.autonion.automationcompanion.features.visual_trigger.models.VisionRegion
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FlowAssetsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun graph(crop: File, frame: File?): FlowGraph {
        val preset = VisionPreset(name = "Image", captureImagePath = frame?.path, regions = listOf(
            VisionRegion(1, 10, 10, 30, 30, templatePath = crop.path, color = 0, sourceCapturePath = frame?.path)
        ))
        return FlowGraph(name = "Find a result", nodes = listOf(
            VisualTriggerNode(assistedPackage = "fixture", visionPresetJson = Json.encodeToString(preset))
        ))
    }

    @Test fun draftAndUndoEachKeepTheirOwnFilesAcrossDeletion() {
        val root = folder.newFolder("flow_assets")
        val frame = File(root, "viz_capture_flow_test.png").apply { writeText("frame") }
        val crop = File(root, "viz_flow_test.png").apply { writeText("crop") }
        val unrelated = File(root, "other.png").apply { writeText("unrelated") }
        val external = folder.newFile("external.png")
        val disk = FlowAssets(folder.root)
        val paths = listOf(frame.path, crop.path, external.path)
        val draft = File(folder.newFolder("flow_drafts"), "draft.json").apply {
            writeText(Json.encodeToString(graph(crop, frame)))
        }
        disk.release(paths, emptyList())
        assertTrue(frame.exists())
        assertTrue(crop.exists())
        draft.delete()
        disk.release(paths, listOf(crop.path))
        assertFalse(frame.exists())
        assertTrue(crop.exists())
        disk.release(paths, emptyList())
        assertFalse(crop.exists())
        assertTrue(unrelated.exists())
        assertTrue(external.exists())
    }

    @Test fun sharedImportedAssetSurvivesUntilTheFinalOwnerReleasesIt() {
        val imported = folder.newFolder("flow_assets", "import_example")
        val crop = File(imported, "crop.png").apply { writeText("retained") }
        val discarded = File(imported, "other.png").apply { writeText("obsolete") }
        val saved = File(folder.newFolder("flows"), "kept.json").apply {
            writeText(Json.encodeToString(graph(crop, null)))
        }
        val disk = FlowAssets(folder.root)
        disk.release(listOf(crop.path, discarded.path), emptyList())
        assertTrue(crop.exists())
        assertFalse(discarded.exists())
        saved.delete()
        disk.release(listOf(crop.path), emptyList())
        assertFalse(imported.exists())
    }

    @Test fun cropsAreRequiredButEditingScreenshotsAreOptional() {
        val crop = folder.newFile("crop.png")
        assertEquals(setOf(crop.path), graph(crop, null).requiredTemplates())
        assertEquals(setOf(crop.path), graph(crop, folder.newFile("frame.png")).requiredTemplates())
        assertTrue(runCatching { graph(File(""), null).requiredTemplates() }.isFailure)
        val preset = VisionPreset(name = "Empty")
        val invalid = FlowGraph(name = "Flow", nodes = listOf(
            VisualTriggerNode(assistedPackage = "fixture", visionPresetJson = Json.encodeToString(preset))))
        assertTrue(runCatching { invalid.requiredTemplates() }.isFailure)
    }
}

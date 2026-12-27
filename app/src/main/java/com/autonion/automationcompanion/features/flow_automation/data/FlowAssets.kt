package com.autonion.automationcompanion.features.flow_automation.data

import com.autonion.automationcompanion.core.backup.BackupImagePaths
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import kotlinx.serialization.json.Json
import java.io.File

private val presetJson = Json { ignoreUnknownKeys = true }

/** A missing editing preview is recoverable. A missing playback template is not. */
internal fun FlowGraph.requiredTemplates(allowMissingLegacyTemplate: Boolean = false): Set<String> = buildSet {
    for (node in nodes.filterIsInstance<VisualTriggerNode>()) {
        if (node.visionPresetJson.isNotBlank()) {
            val preset = presetJson.decodeFromString<VisionPreset>(node.visionPresetJson)
            require(preset.regions.isNotEmpty()) { "An Image Match step has no targets." }
            preset.regions.forEach { region ->
                require(region.templatePath.isNotBlank()) { "An image template is missing." }
                add(region.templatePath)
            }
        } else if (node.assistedPackage != null || node.recordedImage != null ||
            !allowMissingLegacyTemplate && node.templateImagePath.isNotBlank()) {
            require(node.templateImagePath.isNotBlank()) { "A recorded crop is missing." }
            add(node.templateImagePath)
        }
    }
}

/** Flow data and non-flow presets can share files after import. Only consider files released by
 * a particular save, discard or deletion. A concurrent editor may still be preparing other files.
 */
internal class FlowAssets(private val filesDir: File) {
    private val root = File(filesDir, "flow_assets").canonicalFile

    fun recordedPaths(id: String): List<String> {
        val directory = File(root, "recorded_$id")
        return if (directory.canonicalFile.parentFile != root) emptyList()
        else directory.listFiles().orEmpty().map { it.absolutePath }
    }

    fun release(paths: Collection<String>, retained: Collection<String>) {
        if (paths.isEmpty()) return
        val candidates = paths.mapNotNullTo(mutableSetOf()) { path ->
            val file = File(path).canonicalFile
            file.takeIf { it.isFile && it.path.startsWith(root.path + File.separator) }
        }
        if (candidates.isEmpty()) return
        fun protect(path: String) { candidates.remove(File(path).canonicalFile) }
        retained.forEach(::protect)
        for (directory in listOf("flows", "flow_drafts", "vision_presets", "ml_presets")) {
            if (candidates.isEmpty()) return
            val folder = File(filesDir, directory)
            if (!folder.exists()) continue
            // If we cannot inspect every remaining owner, leave the candidate files alone.
            for (file in folder.listFiles() ?: return) {
                if (file.extension == "json" || file.name.endsWith(".json.bak")) {
                    BackupImagePaths.collect(file.readText()).forEach(::protect)
                }
            }
        }
        candidates.forEach { file ->
            if (file.delete()) {
                // Never recursively delete an imported directory. Files inside it can be shared.
                var parent = file.parentFile
                while (parent != null && parent != root && parent.delete()) parent = parent.parentFile
            }
        }
    }
}

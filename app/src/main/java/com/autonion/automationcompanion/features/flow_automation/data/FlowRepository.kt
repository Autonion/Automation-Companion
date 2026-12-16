package com.autonion.automationcompanion.features.flow_automation.data

import android.content.Context
import android.net.Uri
import android.system.ErrnoException
import android.system.Os
import android.util.AtomicFile
import androidx.core.util.writeBytes
import android.util.Log
import com.autonion.automationcompanion.core.backup.BackupImagePaths
import com.autonion.automationcompanion.features.flow_automation.model.EdgeCondition
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.WeakHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val TAG = "FlowRepository"
private const val FLOW_JSON_ENTRY = "flow.json"
private const val ASSETS_DIR_PREFIX = "assets/"
private val flowSaveLock = Any()
private val editingAssets = WeakHashMap<FlowRepository, MutableSet<String>>()

@Serializable
private data class FlowDraft(val baseRevision: String, val graph: FlowGraph)

/**
 * File-based persistence for flow graphs.
 * Flows are stored as individual JSON files under `flows/` in internal storage.
 *
 * Supports import/export as `.zip` archives that bundle the JSON metadata
 * together with all referenced image assets (template images, capture images,
 * vision region templates). This ensures flows remain functional when shared
 * across devices.
 *
 * Legacy plain-JSON imports are also supported for backward compatibility.
 */
class FlowRepository(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val flowsDir: File
        get() = File(context.filesDir, "flows").also { it.mkdirs() }

    /** Directory for extracted flow image assets. */
    private val flowAssetsDir: File
        get() = File(context.filesDir, "flow_assets").also { it.mkdirs() }

    private val assets = FlowAssets(context.filesDir)
    private fun draftFile(id: String) = AtomicFile(File(context.filesDir, "flow_drafts/$id.json"))
    private fun savedFile(id: String) = AtomicFile(File(flowsDir, "$id.json"))

    private fun decodeGraph(text: String) = json.decodeFromString<FlowGraph>(text).upgradeLaunchSearches()

    // Undo can restore a graph with an older updatedAt. Bind a checkpoint to the exact saved
    // revision instead of comparing editable graph timestamps.
    private fun savedRevision(id: String): String {
        val file = savedFile(id)
        if (!file.baseFile.exists()) return ""
        return UUID.nameUUIDFromBytes(file.readFully()).toString()
    }

    fun checkpoint(graph: FlowGraph) = synchronized(flowSaveLock) {
        val old = draftPaths(graph.id)
        val draft = FlowDraft(savedRevision(graph.id), graph)
        draftFile(graph.id).writeBytes(json.encodeToString(draft).toByteArray())
        retainForUndo(graph)
        release(old)
    }

    fun draft(id: String): FlowGraph? = synchronized(flowSaveLock) {
        runCatching {
            val file = draftFile(id)
            val text = file.readFully().decodeToString()
            val root = json.parseToJsonElement(text).jsonObject
            if ("baseRevision" in root) {
                val draft = json.decodeFromJsonElement(FlowDraft.serializer(), root)
                draft.graph.takeIf { draft.baseRevision == savedRevision(id) }?.upgradeLaunchSearches()
            } else {
                // Existing installations wrote plain graphs. Ignore older recrop checkpoints.
                decodeGraph(text).takeIf { file.baseFile.lastModified() >= savedFile(id).baseFile.lastModified() }
            }
        }.getOrNull()
    }

    fun listDrafts(): List<FlowGraph> = File(context.filesDir, "flow_drafts").listFiles()
        ?.filter { it.extension == "json" }?.sortedByDescending { it.lastModified() }
        ?.mapNotNull { draft(it.nameWithoutExtension) }.orEmpty()

    fun latestDraft(): FlowGraph? = listDrafts().firstOrNull()

    private fun draftPaths(id: String) = runCatching {
        BackupImagePaths.collect(draftFile(id).readFully().decodeToString())
    }.getOrDefault(emptySet())

    fun clearDraft(id: String) = synchronized(flowSaveLock) {
        val old = draftPaths(id)
        draftFile(id).delete()
        release(old)
    }

    fun beginEditing(graph: FlowGraph) = synchronized(flowSaveLock) {
        editingAssets[this] = mutableSetOf()
        retainForUndo(graph)
    }

    fun retainForUndo(graph: FlowGraph) = synchronized(flowSaveLock) {
        editingAssets[this]?.addAll(collectImagePaths(graph))
        Unit
    }

    fun retainVisionAssets(visionPresetJson: String) = synchronized(flowSaveLock) {
        if (visionPresetJson.isNotBlank()) editingAssets[this]?.addAll(BackupImagePaths.collect(visionPresetJson))
        Unit
    }

    /** Release this editor's undo history. Other editors and persisted owners still hold references. */
    fun pruneRecordedCrops(id: String) = synchronized(flowSaveLock) {
        release(editingAssets.remove(this).orEmpty() + assets.recordedPaths(id))
    }

    private fun release(paths: Collection<String>) {
        if (paths.isEmpty()) return
        editingAssets[this]?.let { it.addAll(paths); return }
        try {
            assets.release(paths, editingAssets.values.flatten())
        } catch (failure: Exception) {
            Log.w(TAG, "Could not verify all flow asset owners. Keeping the files.", failure)
        }
    }

    /** Replace the saved graph first. A crash before deleting the draft leaves a stale revision. */
    fun save(graph: FlowGraph): FlowGraph = synchronized(flowSaveLock) {
        val old = load(graph.id)?.let(::collectImagePaths).orEmpty() + draftPaths(graph.id)
        val saved = writeGraph(graph)
        draftFile(graph.id).delete()
        retainForUndo(saved)
        release(old)
        saved
    }

    fun rename(id: String, newName: String) = synchronized(flowSaveLock) {
        val draft = draft(id)
        load(id)?.let { writeGraph(it.copy(name = newName)) }
        draft?.let { checkpoint(it.copy(name = newName)) }
        Unit
    }

    private fun writeGraph(graph: FlowGraph): FlowGraph {
        val directory = File(context.filesDir, "flow_assets/ml_${UUID.randomUUID()}")
        return try {
            val saved = retainCachedMlCaptures(graph, directory)
            savedFile(graph.id).writeBytes(json.encodeToString(saved).toByteArray())
            saved
        } catch (failure: Throwable) {
            directory.deleteRecursively()
            throw failure
        }
    }

    private fun retainCachedMlCaptures(graph: FlowGraph, directory: File): FlowGraph {
        val cache = context.cacheDir.canonicalFile
        fun retain(path: String): String {
            val source = File(path)
            if (source.parentFile?.canonicalFile != cache ||
                !(source.name.endsWith(".png") || source.name.endsWith(".capture.json"))) return path
            val capture = source.canonicalFile
            if (capture.parentFile != cache || !capture.isFile) return path
            val target = File(directory, capture.name)
            if (!target.exists()) {
                check(directory.isDirectory || directory.mkdirs()) { "Cannot create flow capture directory" }
                try {
                    // The immutable capture survives eviction of its cache entry, without copying on the UI thread.
                    Os.link(capture.path, target.path)
                } catch (_: ErrnoException) {
                    val pending = File(directory, "${capture.name}.new")
                    capture.copyTo(pending)
                    check(pending.renameTo(target)) { "Cannot store flow capture" }
                }
            }
            return target.absolutePath
        }
        return graph.copy(nodes = graph.nodes.map { node ->
            if (node !is ScreenMLNode) return@map node
            val steps = node.automationStepsJson
            node.copy(captureImagePath = retain(node.captureImagePath),
                automationStepsJson = if (steps.isBlank()) steps else BackupImagePaths.rewrite(steps, ::retain))
        })
    }

    /** Load a flow graph by ID. Returns null if not found or corrupt. */
    fun load(id: String): FlowGraph? {
        val file = File(flowsDir, "$id.json")
        if (!file.exists()) return null
        return try {
            decodeGraph(BackupImagePaths.removeExpiredOverlayPreviews(file.readText()))
        } catch (e: Exception) {
            null
        }
    }

    /** List all saved flow graphs (metadata only — full deserialize). */
    fun listAll(): List<FlowGraph> {
        return flowsDir.listFiles()
            ?.filter { it.extension == "json" }
            ?.mapNotNull { file ->
                try {
                    decodeGraph(file.readText())
                } catch (e: Exception) {
                    null
                }
            }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    /** Delete a flow graph by ID. Returns true if deleted. */
    fun delete(id: String): Boolean = synchronized(flowSaveLock) {
        val candidates = load(id)?.let(::collectImagePaths).orEmpty() + draftPaths(id) + assets.recordedPaths(id)
        val file = File(flowsDir, "$id.json")
        val existed = file.exists() || draftFile(id).baseFile.exists()
        if (file.exists() && !file.delete()) return@synchronized false
        draftFile(id).delete()
        release(candidates)
        existed
    }

    /** Check if a flow exists. */
    fun exists(id: String): Boolean = File(flowsDir, "$id.json").exists()

    // ─── Import / Export ──────────────────────────────────────────────────

    /**
     * Export a flow graph as a `.zip` archive to a content URI (e.g. from SAF picker).
     *
     * The ZIP contains:
     * - `flow.json` — the serialized [FlowGraph]
     * - `assets/<filename>` — all image files referenced by [VisualTriggerNode]
     *   and [ScreenMLNode] nodes (template images, capture images, vision region
     *   templates).
     *
     * Image paths inside the JSON are rewritten to use relative `assets/` prefixes
     * so they can be correctly resolved on import.
     *
     * Returns true if successful.
     */
    fun exportToUri(flowId: String, uri: Uri): Boolean {
        val graph = load(flowId) ?: return false
        return try {
            // 1. Collect all image file paths from the graph
            val imagePaths = collectImagePaths(graph)
            requireLocalTemplates(graph)
            Log.d(TAG, "Export: found ${imagePaths.size} image assets to bundle")

            // 2. Build a map of absolute path → relative archive name
            //    Use counter prefix to prevent collisions when different paths
            //    share the same basename (e.g. dirA/capture.png vs dirB/capture.png)
            val pathToArchiveName = mutableMapOf<String, String>()
            val usedArchiveNames = mutableSetOf<String>()
            for (path in imagePaths) {
                val file = File(path)
                if (isLocalAsset(file)) {
                    var candidate = "$ASSETS_DIR_PREFIX${file.name}"
                    if (candidate in usedArchiveNames) {
                        // Collision — add incrementing counter prefix
                        var counter = 1
                        do {
                            candidate = "${ASSETS_DIR_PREFIX}${counter}_${file.name}"
                            counter++
                        } while (candidate in usedArchiveNames)
                    }
                    usedArchiveNames.add(candidate)
                    pathToArchiveName[path] = candidate
                } else {
                    Log.w(TAG, "Export: image file missing, skipping: $path")
                }
            }

            // 3. Rewrite the graph so all image paths use relative archive names
            val exportGraph = remapImagePaths(graph, pathToArchiveName)

            // 4. Write the ZIP archive
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot open export destination")
            output.use { outStream ->
                ZipOutputStream(outStream).use { zip ->
                    // Write flow.json
                    zip.putNextEntry(ZipEntry(FLOW_JSON_ENTRY))
                    zip.write(json.encodeToString(exportGraph).toByteArray())
                    zip.closeEntry()

                    // Write each image asset
                    for ((absolutePath, archiveName) in pathToArchiveName) {
                        val file = File(absolutePath)
                        zip.putNextEntry(ZipEntry(archiveName))
                        FileInputStream(file).use { fis -> fis.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }

            Log.d(TAG, "Exported flow '${graph.name}' to $uri (ZIP with ${pathToArchiveName.size} assets)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Export failed", e)
            false
        }
    }

    /**
     * Import a flow graph from a content URI.
     *
     * Supports two formats:
     * 1. **ZIP archive** (new) — Contains `flow.json` + `assets/` images.
     *    Images are extracted to [flowAssetsDir] and paths are rewritten.
     * 2. **Plain JSON** (legacy) — Read directly as a [FlowGraph].
     *    Required image templates must already be available in this app's storage.
     *
     * The imported flow is assigned a new ID to avoid collisions.
     * Returns the imported graph, or null on failure.
     */
    fun importFromUri(uri: Uri): FlowGraph? {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val buffered = BufferedInputStream(inputStream)

            // Peek at the first bytes to detect ZIP magic number (PK\x03\x04)
            buffered.mark(4)
            val header = ByteArray(4)
            val bytesRead = buffered.read(header)
            buffered.reset()

            if (bytesRead >= 4 && isZipMagic(header)) {
                importFromZip(buffered)
            } else {
                // Legacy: plain JSON
                val text = buffered.bufferedReader().readText()
                buffered.close()
                importFromJson(text)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Import failed", e)
            null
        }
    }

    // ─── ZIP Import ───────────────────────────────────────────────────────

    private fun importFromZip(inputStream: BufferedInputStream): FlowGraph? {
        var flowJsonText: String? = null
        val extractedAssets = mutableMapOf<String, String>() // archiveName → local absolute path

        // Create a unique subdirectory for this import to avoid filename collisions
        val importId = UUID.randomUUID().toString()
        val importDir = File(flowAssetsDir, "import_$importId")
        check(importDir.mkdir()) { "Could not create import directory" }
        var committed = false
        try {

            ZipInputStream(inputStream).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    when {
                        entry.name == FLOW_JSON_ENTRY -> {
                            flowJsonText = zip.bufferedReader().readText()
                        }
                        entry.name.startsWith(ASSETS_DIR_PREFIX) && !entry.isDirectory -> {
                            val fileName = entry.name.removePrefix(ASSETS_DIR_PREFIX)
                            val outFile = File(importDir, fileName)
                            require(entry.name !in extractedAssets && !fileName.contains('\\') && !fileName.startsWith('/') &&
                                fileName.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                                outFile.canonicalPath.startsWith(importDir.canonicalPath + File.separator)) { "Invalid asset path" }
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { out ->
                                zip.copyTo(out)
                            }
                            extractedAssets[entry.name] = outFile.absolutePath
                            Log.d(TAG, "Import: extracted ${entry.name} → ${outFile.absolutePath}")
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            if (flowJsonText == null) {
                Log.e(TAG, "Import: ZIP does not contain $FLOW_JSON_ENTRY")
                return null
            }

            val imported = decodeGraph(flowJsonText!!)
            Log.d(TAG, "Import: deserialized flow '${imported.name}' with ${imported.nodes.size} nodes, ${imported.edges.size} edges")

            // Log edge conditions for diagnostics
            imported.edges.forEach { edge ->
                if (edge.condition != null) {
                    Log.d(TAG, "Import: edge ${edge.id.take(8)} has condition: ${edge.condition::class.simpleName}")
                }
                if (edge.isFailurePath) {
                    Log.d(TAG, "Import: edge ${edge.id.take(8)} is a failure path")
                }
            }

            // Remap the relative archive paths back to the extracted local paths
            require(imported.requiredTemplates().all { it in extractedAssets }) {
                "An image template is missing from the archive."
            }
            val remapped = remapImagePaths(imported, extractedAssets)
            requireLocalTemplates(remapped)
            val referenced = collectImagePaths(remapped)
            extractedAssets.values.filterNot { it in referenced }.forEach { File(it).delete() }

            // Regenerate IDs to avoid collisions (same logic as before)
            return finalizeImport(remapped, importId).also { committed = true }
        } finally {
            if (!committed) importDir.deleteRecursively()
        }
    }

    // ─── Legacy JSON Import ──────────────────────────────────────────────

    private fun importFromJson(text: String): FlowGraph? {
        val imported = decodeGraph(text)
        requireLocalTemplates(imported)
        return finalizeImport(imported)
    }

    // ─── Shared import finalization ──────────────────────────────────────

    /**
     * Assigns new IDs to the imported graph's nodes, edges, and the graph
     * itself, then saves and returns it.
     */
    private fun finalizeImport(imported: FlowGraph, graphId: String = UUID.randomUUID().toString()): FlowGraph {
        // Bug #6 fix: Regenerate ALL IDs (graph, nodes, edges) to prevent
        // collision when the same flow is imported twice.
        val nodeIdMap = mutableMapOf<String, String>() // old ID → new ID
        imported.nodes.forEach { node ->
            nodeIdMap[node.id] = UUID.randomUUID().toString()
        }

        val edgeIdMap = mutableMapOf<String, String>() // old edge ID → new edge ID
        imported.edges.forEach { edge ->
            edgeIdMap[edge.id] = UUID.randomUUID().toString()
        }

        // Remap nodes with new IDs and updated onFailureEdgeId references
        val remappedNodes = imported.nodes.map { node ->
            val newId = nodeIdMap[node.id]!!
            val newFailureEdgeId = node.onFailureEdgeId?.let { edgeIdMap[it] }
            remapNode(node, newId, newFailureEdgeId)
        }

        // Remap edges with new IDs and updated from/to node references
        val remappedEdges = imported.edges.map { edge ->
            val from = nodeIdMap[edge.fromNodeId] ?: edge.fromNodeId
            // Text-entry outcomes are keyed by the source node ID. Explicit output keys on
            // image, clipboard and screen nodes remain stable across imports.
            val condition = if (imported.nodeById(edge.fromNodeId) is InputNode) {
                when (edge.condition) {
                    EdgeCondition.IfImageFound(edge.fromNodeId) -> EdgeCondition.IfImageFound(from)
                    EdgeCondition.IfNotImageFound(edge.fromNodeId) -> EdgeCondition.IfNotImageFound(from)
                    else -> edge.condition
                }
            } else edge.condition
            edge.copy(
                id = edgeIdMap[edge.id]!!,
                condition = condition,
                fromNodeId = from,
                toNodeId = nodeIdMap[edge.toNodeId] ?: edge.toNodeId
            )
        }

        val newGraph = imported.copy(
            id = graphId,
            name = "${imported.name} (imported)",
            nodes = remappedNodes,
            edges = remappedEdges,
            updatedAt = System.currentTimeMillis()
        )

        // Diagnostic: log summary of the finalized graph
        Log.d(TAG, "Import finalized: '${newGraph.name}' → id=${newGraph.id.take(8)}, " +
                "${remappedNodes.size} nodes, ${remappedEdges.size} edges")
        val conditionCounts = remappedEdges.groupBy { it.condition?.let { c -> c::class.simpleName } ?: "none" }
        conditionCounts.forEach { (type, edges) ->
            Log.d(TAG, "  Edge conditions: $type × ${edges.size}")
        }
        val failureEdgeCount = remappedEdges.count { it.isFailurePath }
        if (failureEdgeCount > 0) {
            Log.d(TAG, "  Failure edges: $failureEdgeCount")
        }

        val saved = save(newGraph)
        Log.d(TAG, "Imported flow '${newGraph.name}' → id=${newGraph.id}")
        return saved
    }

    // ─── Image path helpers ──────────────────────────────────────────────

    /**
     * Collects all unique file paths referenced by image-dependent nodes
     * in the flow graph: [VisualTriggerNode.templateImagePath],
     * [ScreenMLNode.captureImagePath], and template paths inside
     * [VisualTriggerNode.visionPresetJson] (VisionPreset regions).
     */
    private fun collectImagePaths(graph: FlowGraph): Set<String> {
        val paths = mutableSetOf<String>()

        for (node in graph.nodes) {
            when (node) {
                is VisualTriggerNode -> {
                    // Simple template image
                    if (node.templateImagePath.isNotBlank()) {
                        paths.add(node.templateImagePath)
                    }
                    // Vision preset embedded JSON — contains captureImagePath + region templatePaths
                    if (node.visionPresetJson.isNotBlank()) {
                        try {
                            val preset = json.decodeFromString<VisionPreset>(node.visionPresetJson)
                            preset.captureImagePath?.let { if (it.isNotBlank()) paths.add(it) }
                            for (region in preset.regions) {
                                if (region.templatePath.isNotBlank()) {
                                    paths.add(region.templatePath)
                                }
                                // Also collect sourceCapturePath
                                region.sourceCapturePath?.let { if (it.isNotBlank()) paths.add(it) }
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to parse visionPresetJson for image paths", e)
                        }
                    }
                }
                is ScreenMLNode -> {
                    if (node.captureImagePath.isNotBlank()) {
                        paths.add(node.captureImagePath)
                    }
                    if (node.automationStepsJson.isNotBlank()) paths.addAll(BackupImagePaths.collect(node.automationStepsJson))
                }
                else -> { /* No image paths for other node types */ }
            }
        }

        return paths
    }

    /**
     * Returns a copy of [graph] with all image paths replaced according to
     * [pathMap]. Works on:
     * - [VisualTriggerNode.templateImagePath]
     * - [VisualTriggerNode.visionPresetJson] (internal captureImagePath + region templatePaths)
     * - [ScreenMLNode.captureImagePath]
     */
    private fun remapImagePaths(graph: FlowGraph, pathMap: Map<String, String>): FlowGraph {
        val remappedNodes = graph.nodes.map { node ->
            when (node) {
                is VisualTriggerNode -> {
                    val newTemplatePath = pathMap[node.templateImagePath].orEmpty()
                    var newPresetJson = node.visionPresetJson

                    // Remap paths inside visionPresetJson
                    if (node.visionPresetJson.isNotBlank()) {
                        try {
                            val preset = json.decodeFromString<VisionPreset>(node.visionPresetJson)
                            val newCapturePath = preset.captureImagePath?.let { pathMap[it] }
                            val newRegions = preset.regions.map { region ->
                                val newRegionPath = pathMap.getValue(region.templatePath)
                                val newSourceCapture = region.sourceCapturePath?.let { pathMap[it] }
                                region.copy(
                                    templatePath = newRegionPath,
                                    sourceCapturePath = newSourceCapture
                                )
                            }
                            val newPreset = preset.copy(
                                captureImagePath = newCapturePath,
                                regions = newRegions
                            )
                            newPresetJson = json.encodeToString(newPreset)
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to remap visionPresetJson paths", e)
                        }
                    }

                    node.copy(
                        templateImagePath = newTemplatePath,
                        visionPresetJson = newPresetJson
                    )
                }
                is ScreenMLNode -> {
                    val newCapturePath = pathMap[node.captureImagePath].orEmpty()
                    val steps = if (node.automationStepsJson.isBlank()) node.automationStepsJson
                        else BackupImagePaths.rewrite(node.automationStepsJson) { pathMap[it] }
                    node.copy(captureImagePath = newCapturePath, automationStepsJson = steps)
                }
                else -> node
            }
        }

        return graph.copy(nodes = remappedNodes)
    }

    private fun isLocalAsset(file: File): Boolean = file.isFile && file.length() > 0 &&
        (file.canonicalPath.startsWith(context.filesDir.canonicalPath + File.separator) ||
            file.canonicalPath.startsWith(context.cacheDir.canonicalPath + File.separator))

    private fun requireLocalTemplates(graph: FlowGraph) {
        require(graph.requiredTemplates().all { isLocalAsset(File(it)) }) {
            "A required image template is unavailable. Recapture it before exporting or importing."
        }
    }

    // ─── Utility ─────────────────────────────────────────────────────────

    /** Create a copy of a node with a new ID and optionally updated onFailureEdgeId. */
    private fun remapNode(node: FlowNode, newId: String, newFailureEdgeId: String?): FlowNode {
        return when (node) {
            is com.autonion.automationcompanion.features.flow_automation.model.StartNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.GestureNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is VisualTriggerNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is ScreenMLNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.DelayNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.LaunchAppNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.RepeatNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.ClipboardNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
            is com.autonion.automationcompanion.features.flow_automation.model.InputNode -> node.copy(id = newId, onFailureEdgeId = newFailureEdgeId)
        }
    }

    /** Check if the first 4 bytes match the ZIP local file header magic number. */
    private fun isZipMagic(header: ByteArray): Boolean {
        return header[0] == 0x50.toByte() && // P
               header[1] == 0x4B.toByte() && // K
               header[2] == 0x03.toByte() &&
               header[3] == 0x04.toByte()
    }
}

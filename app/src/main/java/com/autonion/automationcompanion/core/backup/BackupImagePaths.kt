package com.autonion.automationcompanion.core.backup

import kotlinx.serialization.json.*
import java.io.File

/** Visits persisted capture assets (images and metadata), including JSON embedded in Flow nodes. */
internal object BackupImagePaths {
    private val imageKeys = setOf("captureImagePath", "captureMetadataPath", "templateImagePath", "templatePath", "sourceCapturePath")
    private val embeddedKeys = setOf("visionPresetJson", "automationStepsJson")
    private val json = Json { ignoreUnknownKeys = true }
    private val overlayCapture = Regex("""capture_\d+\.png""")

    // Older Image Match nodes kept the overlay's temporary screenshot alongside their full preset.
    fun removeExpiredOverlayPreviews(flow: String): String {
        if (!overlayCapture.containsMatchIn(flow)) return flow
        val graph = json.parseToJsonElement(flow).jsonObject
        val nodes = graph["nodes"] as? JsonArray ?: return flow
        val updated = nodes.map { element ->
            val node = element.jsonObject
            val template = node["templateImagePath"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val file = File(template)
            if (node["type"]?.jsonPrimitive?.content == "visual_trigger" &&
                file.parentFile?.name == "cache" && overlayCapture.matches(file.name) &&
                !node["visionPresetJson"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() && !file.isFile) {
                JsonObject(node - "templateImagePath")
            } else node
        }
        return if (updated == nodes) flow else JsonObject(graph + ("nodes" to JsonArray(updated))).toString()
    }

    fun collect(text: String): Set<String> = buildSet {
        rewrite(text) { path -> add(path); path }
    }

    fun rewrite(text: String, replace: (String) -> String?): String {
        fun visit(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.mapValues { (key, child) ->
                when {
                    key in imageKeys && child is JsonPrimitive && child.isString && child.content.isNotBlank() ->
                        replace(child.content)?.let(::JsonPrimitive) ?: JsonNull
                    key in embeddedKeys && child is JsonPrimitive && child.isString && child.content.isNotBlank() ->
                        JsonPrimitive(visit(json.parseToJsonElement(child.content)).toString())
                    else -> visit(child)
                }
            })
            is JsonArray -> JsonArray(value.map(::visit))
            else -> value
        }
        return visit(json.parseToJsonElement(text)).toString()
    }
}

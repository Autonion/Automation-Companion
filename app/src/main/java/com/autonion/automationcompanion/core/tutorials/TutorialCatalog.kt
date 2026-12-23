package com.autonion.automationcompanion.core.tutorials

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

internal enum class Tutorial(val key: String) {
    GESTURE("gesture_recording"),
    SCREEN_UNDERSTANDING("screen_understanding"),
    VISUAL_TRIGGERS("visual_triggers"),
    FLOW_BUILDER("flow_builder"),
    RECORD_WITH_ASSISTANCE("record_with_assistance"),
    SYSTEM_CONTEXT("system_context"),
    CROSS_DEVICE("cross_device"),
    HARDWARE_REMOTE("hardware_remote"),
    OMNI_CHAT("omni_chat"),
    DEBUGGER("debugger"),
    WHATS_NEW("whats_new"),
    WHATS_NEW_1_2_0("whats_new_1_2_0")
}

@Serializable
internal enum class TutorialStatus {
    @SerialName("earlier") EARLIER,
    @SerialName("current") CURRENT
}

@Serializable
internal data class TutorialVideo(val videoId: String, val status: TutorialStatus) {
    init {
        require(idPattern.matches(videoId))
    }

    val url: String get() = "https://www.youtube.com/watch?v=" + videoId

    private companion object {
        val idPattern = Regex("[A-Za-z0-9_-]{11}")
    }
}

@Serializable
private data class TutorialDocument(
    val schemaVersion: Int,
    val tutorials: Map<String, TutorialVideo?>,
    val agentLatest: JsonElement? = null
)

/** A missing key retains its previous value. Only an explicit null retires a video. */
internal class TutorialCatalog private constructor(
    private val videos: Map<String, TutorialVideo?>,
    val agentLatest: String? = null
) {
    operator fun get(topic: Tutorial): TutorialVideo? = videos[topic.key]

    fun overview(version: String): TutorialVideo? =
        videos["whats_new_" + version.replace('.', '_')] ?: this[Tutorial.WHATS_NEW]

    /** One overview, then available features in the same order as the app. */
    fun library(version: String, assistedRecording: Boolean): Map<Tutorial, TutorialVideo> = buildMap {
        overview(version)?.let { put(Tutorial.WHATS_NEW, it) }
        for (topic in Tutorial.entries) {
            if (topic == Tutorial.WHATS_NEW || topic == Tutorial.WHATS_NEW_1_2_0) continue
            if (topic == Tutorial.RECORD_WITH_ASSISTANCE && !assistedRecording) continue
            this@TutorialCatalog[topic]?.let { put(topic, it) }
        }
    }

    fun updated(body: String): TutorialCatalog {
        val document = Json.decodeFromString<TutorialDocument>(body)
        require(document.schemaVersion == 1)
        val known = document.tutorials.filterKeys { it in keys }
        require(known.isNotEmpty())
        // Neither a download URL nor the compatibility floor is configurable.
        val version = (document.agentLatest as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { releaseVersion.matches(it) }
        return TutorialCatalog(videos + known, version)
    }

    fun encode(): String = Json.encodeToString(TutorialDocument(1, videos, agentLatest?.let { JsonPrimitive(it) }))

    companion object {
        private val releaseVersion = Regex("""(?:0|[1-9][0-9]{0,5})(?:\.(?:0|[1-9][0-9]{0,5})){2}""")
        private val keys = Tutorial.entries.mapTo(mutableSetOf()) { it.key }
        val empty = TutorialCatalog(emptyMap())
    }
}

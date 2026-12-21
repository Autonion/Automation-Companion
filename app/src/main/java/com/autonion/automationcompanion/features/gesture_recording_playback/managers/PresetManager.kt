package com.autonion.automationcompanion.features.gesture_recording_playback.managers

import android.content.Context
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID

object PresetManager {
    // Older presets are action arrays named after the preset. New presets store the display
    // name inside the document. A display name must never be interpreted as a file path.
    @Serializable
    private data class Document(val name: String, val actions: List<Action>)
    private data class Entry(val file: File, val name: String, val legacy: Boolean)
    private val json = Json { ignoreUnknownKeys = true }
    private val documentFile = Regex("""gesture-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\.json""")

    fun nameError(name: String): String? = when {
        name.isBlank() -> "Preset name is required"
        name.any { it.isISOControl() } -> "Remove line breaks and control characters from the name."
        name.length > 250 -> "Use a preset name of 250 characters or fewer."
        else -> null
    }

    private fun directory(context: Context) = File(context.filesDir, "presets")

    // Only inspect the header of new documents. Loading the list should not decode every gesture.
    private fun entry(file: File): Entry {
        val legacy = Entry(file, file.nameWithoutExtension, true)
        if (!documentFile.matches(file.name)) return legacy
        JsonReader(file.bufferedReader()).use { reader ->
            if (reader.peek() == JsonToken.BEGIN_ARRAY) return legacy
            reader.beginObject()
            while (reader.hasNext()) {
                if (reader.nextName() == "name") {
                    val name = reader.nextString()
                    require(nameError(name) == null && name == name.trim())
                    return Entry(file, name, false)
                }
                reader.skipValue()
            }
        }
        throw IOException("Missing gesture preset name")
    }

    private fun entries(context: Context): Sequence<Entry> {
        val dir = directory(context)
        if (!dir.exists()) return emptySequence()
        val files = dir.listFiles() ?: throw IOException("Gesture presets are unavailable")
        return files.asSequence().filter { it.isFile && it.extension == "json" }.mapNotNull { file ->
            try {
                entry(file)
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: IllegalStateException) {
                null
            }
        }
    }

    /** Validate both backup formats and return the logical key used for duplicate detection. */
    internal fun backupName(fileName: String, text: String): String {
        if (text.trimStart().startsWith("[")) {
            json.decodeFromString<List<Action>>(text)
            return fileName.removeSuffix(".json")
        }
        val document = json.decodeFromString<Document>(text)
        require(documentFile.matches(fileName) && nameError(document.name) == null && document.name == document.name.trim()) {
            "Invalid gesture preset"
        }
        return document.name
    }

    @Synchronized
    fun createPreset(context: Context, name: String): Boolean {
        if (presetExists(context, name)) return false
        write(context, name.trim(), emptyList(), existing = null)
        return true
    }

    @Synchronized
    fun savePreset(context: Context, presetName: String, actions: List<Action>) {
        val name = presetName.trim()
        val existing = entries(context).firstOrNull { it.name == name }
        write(context, name, actions, existing)
    }

    private fun write(context: Context, name: String, actions: List<Action>, existing: Entry?) {
        if (existing == null) require(nameError(name) == null) { "Invalid gesture preset name" }
        val file = existing?.file ?: File(directory(context), "gesture-${UUID.randomUUID()}.json")
        val text = if (existing?.legacy == true) json.encodeToString(actions)
            else json.encodeToString(Document(name, actions))
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
        DebugLogger.success(context, LogCategory.GESTURE_RECORDING, "Preset saved: $name",
            "Saved ${actions.size} actions to file", "PresetManager")
    }

    @Synchronized
    fun loadPreset(context: Context, presetName: String): List<Action> {
        val found = entries(context).firstOrNull { it.name == presetName.trim() } ?: return emptyList()
        val text = found.file.readText()
        return if (found.legacy) json.decodeFromString<List<Action>>(text)
            else json.decodeFromString<Document>(text).actions
    }

    @Synchronized
    fun deletePreset(context: Context, presetName: String) {
        val found = entries(context).firstOrNull { it.name == presetName.trim() } ?: return
        if (!found.file.delete()) throw IOException("Could not delete gesture preset")
        DebugLogger.info(context, LogCategory.GESTURE_RECORDING, "Preset deleted: ${found.name}",
            "Removed preset file from storage", "PresetManager")
    }

    @Synchronized
    fun presetExists(context: Context, presetName: String): Boolean =
        entries(context).any { it.name.equals(presetName.trim(), ignoreCase = true) }

    @Synchronized
    fun listPresets(context: Context): List<String> = entries(context).map { it.name }.toList()
}

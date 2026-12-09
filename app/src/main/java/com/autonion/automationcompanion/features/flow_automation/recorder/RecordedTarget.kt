package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.serialization.Serializable

/** Only stable, observed tree attributes are serialized. Bounds belong to a single snapshot. */
@Serializable
data class RecordedSelector(
    val packageName: String,
    val role: String,
    val resourceId: String?,
    val text: String?,
    val description: String?,
    val parentId: String?,
    val parentRole: String?,
    /** Full visible name the user approved on a clickable chat row. */
    val chatRowName: String? = null
) {
    val identifiable get() = listOf(chatRowName, resourceId, text, description).any { !it.isNullOrBlank() }
    val title get() = chatRowName ?: description ?: text ?: resourceId?.substringAfterLast('/') ?: role.substringAfterLast('.')
}

@Serializable
data class RecordedImage(val packageName: String, val displayWidth: Int, val displayHeight: Int)

@Serializable
data class RecordedChatTitle(val label: String, val role: String, val resourceId: String?)

@Serializable
data class RecordedMessage(val title: RecordedChatTitle, val field: RecordedSelector, val text: String, val send: Boolean = false)

/** Pure authoring hints. A package is proposed only if one installed label matches a whole phrase. */
internal object RecorderHints {
    fun nameMatches(query: String, displayed: String): Boolean {
        fun words(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
            .lowercase(java.util.Locale.ROOT).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }
        val requested = words(query)
        return requested.isNotEmpty() && words(displayed).windowed(requested.size).any { group ->
            requested.indices.all { group[it].startsWith(requested[it]) }
        }
    }

    fun packageFor(prompt: String, apps: List<Pair<String, String>>): String? =
        apps.filter { (label, _) ->
            label.isNotBlank() && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(label) + "(?![\\p{L}\\p{N}])",
                RegexOption.IGNORE_CASE).containsMatchIn(prompt)
        }.singleOrNull()?.second

    fun control(prompt: String): String = Regex(
        """\b(?:go(?:es)?\s+to|taps?(?:\s+on)?|clicks?(?:\s+on)?|selects?)\s+(.+)""",
        RegexOption.IGNORE_CASE
    ).find(prompt)?.groupValues?.get(1)?.trim()?.trimEnd('.', '?', '!').orEmpty()

    fun score(hint: String, selector: RecordedSelector): Int {
        val words = hint.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val fields = listOfNotNull(selector.description, selector.text, selector.resourceId?.substringAfterLast('/'),
            selector.role.substringAfterLast('.'), selector.parentId?.substringAfterLast('/')).map { it.lowercase() }
        return (if (hint.isNotBlank() && hint.trim().lowercase() in fields) 100 else 0) +
            words.count { word -> fields.any { word in it } }
    }
}

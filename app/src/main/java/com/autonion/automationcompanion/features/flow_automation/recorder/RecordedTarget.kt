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
    val chatRowName: String? = null,
    /** A preceding approved image tap focuses an editable field with no unique tree identity. */
    val requiresFocus: Boolean = false
) {
    val identifiable get() = listOf(chatRowName, resourceId, text, description).any { !it.isNullOrBlank() }
    val title get() = chatRowName ?: description ?: text ?: resourceId?.substringAfterLast('/') ?: role.substringAfterLast('.')
}

private val labelSpacing = Regex("\\s+")
private val tabPosition = Regex("""[,·]\s*tab\s+\d+\s+of\s+\d+$""")
private val buttonRoles = setOf("android.widget.ImageButton", "android.widget.Button")
private fun normalizedLabel(value: String?) = value?.trim()?.lowercase(java.util.Locale.ROOT)
    ?.replace(labelSpacing, " ")?.replace(tabPosition, "")?.trim()?.takeIf { it.isNotEmpty() }

/** Return every equally strong candidate. Callers must resolve ambiguity before interacting. */
internal fun <T> RecordedSelector.resolve(candidates: List<T>, field: Boolean = false,
                                        observed: (T) -> RecordedSelector?): List<T> {
    if (!identifiable) return emptyList()
    val name = normalizedLabel(description ?: text)
    val result = mutableListOf<T>()
    var best = 0
    for (candidate in candidates) {
        val other = observed(candidate) ?: continue
        if (other.packageName != packageName || other.chatRowName != chatRowName) continue
        val idMatch = !resourceId.isNullOrBlank() && resourceId == other.resourceId
        val labels = listOfNotNull(normalizedLabel(other.description), normalizedLabel(other.text))
        val nameMatch = name != null && name in labels
        val roleMatch = role == other.role
        if (!roleMatch && !(idMatch && nameMatch) && !(nameMatch && role in buttonRoles && other.role in buttonRoles)) continue
        // A recycled result row may keep its ID and accessibility description but show a different item.
        if (!field && text != null && description != null && normalizedLabel(text) !in labels) continue
        if (chatRowName == null && !nameMatch && !(idMatch && (name == null || field && labels.isEmpty()))) continue
        val score = (if (other == this) 64 else 0) + (if (idMatch) 16 else 0) +
            (if (nameMatch) 8 else 0) + (if (roleMatch) 4 else 0) +
            (if (parentId != null && parentId == other.parentId) 2 else 0) +
            (if (parentRole != null && parentRole == other.parentRole) 1 else 0)
        if (score > best) { result.clear(); best = score }
        if (score == best) result.add(candidate)
    }
    return result
}

@Serializable
data class RecordedImage(val packageName: String, val displayWidth: Int, val displayHeight: Int)

/** A null path means the ID and parent attributes were unique on the reviewed screen. */
@Serializable
data class RecordedTextSource(val packageName: String, val role: String, val resourceId: String?,
                              val parentId: String?, val path: List<Int>? = null, val fromDescription: Boolean = false)

@Serializable
data class RecordedSwipe(val packageName: String, val direction: String)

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

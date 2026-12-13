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

// Common Android action IDs can identify an unlabelled or localized Search button.
internal fun RecordedSelector.hasSearchActionId(): Boolean {
    val name = resourceId?.substringAfterLast('/')?.replace("_", "")?.lowercase(java.util.Locale.ROOT)
    return name in setOf("search", "menusearch", "actionsearch", "searchbutton", "searchicon", "searchbar", "opensearch")
}

private val labelSpacing = Regex("\\s+")
private val tabPosition = Regex("""[,·]\s*tab\s+\d+\s+of\s+\d+$""")
private val buttonRoles = setOf("android.widget.ImageButton", "android.widget.Button")
private fun normalizedLabel(value: String?) = value?.trim()?.lowercase(java.util.Locale.ROOT)
    ?.replace(labelSpacing, " ")?.replace(tabPosition, "")?.trim()?.takeIf { it.isNotEmpty() }

private val navigationId = Regex("""(?:^|_)(?:navigation|nav|tab|tabs)(?:_|$)""")

/** A selected Material navigation item can lose ACTION_CLICK. Require the recorded
 * ID and label together so a page title or selected list row cannot satisfy a tap. */
internal fun RecordedSelector.isActiveTab(selected: List<RecordedSelector>): Boolean {
    if (selected.isEmpty() || resourceId.isNullOrBlank() || chatRowName != null || requiresFocus) return false
    if (listOfNotNull(resourceId, parentId).none {
            navigationId.containsMatchIn(it.substringAfterLast('/').lowercase(java.util.Locale.ROOT))
        }) return false
    val active = selected.singleOrNull { it.packageName == packageName && it.resourceId == resourceId } ?: return false
    if (active.role != role || active.parentId != parentId || active.chatRowName != null) return false
    val labels = listOfNotNull(normalizedLabel(description), normalizedLabel(text))
    return labels.isNotEmpty() && listOfNotNull(normalizedLabel(active.description), normalizedLabel(active.text)).containsAll(labels)
}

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
        if (chatRowName != null && !resourceId.isNullOrBlank() && !idMatch) continue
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

private val queryBarIds = setOf("search", "searchquery", "searchbox", "searchbar", "searchfield", "searchtext", "searchsrctext")
private val editSearchLabels = setOf("edit search", "edit search query", "search box", "search field", "change search")

@Serializable
data class RecordedSearchField(val field: RecordedSelector, val previousQuery: String? = null) {
    internal fun matchesQueryBar(control: RecordedSelector): Boolean {
        val query = previousQuery?.trim()?.takeIf { it.isNotBlank() } ?: return false
        if (control.packageName != field.packageName ||
            listOf(control.text, control.description).none { it?.trim().equals(query, ignoreCase = true) }) return false
        // A result or suggestion with exactly the same title must never act as the search bar.
        if (control.text?.trim().equals(query, ignoreCase = true) &&
            control.description?.trim()?.lowercase(java.util.Locale.ROOT) in editSearchLabels) return true
        return listOfNotNull(control.resourceId, control.parentId).any { id ->
            id.substringAfterLast('/').replace("_", "").lowercase(java.util.Locale.ROOT) in queryBarIds
        } || control.parentId?.substringAfterLast('/')?.contains("toolbar", true) == true
    }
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

    fun packageFor(prompt: String, apps: List<Pair<String, String>>): String? {
        val mentions = apps.flatMap { (label, pkg) ->
            if (label.isBlank()) return@flatMap emptyList()
            val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(label) + "(?![\\p{L}\\p{N}])",
                RegexOption.IGNORE_CASE)
            pattern.findAll(prompt).map { it.range to pkg }.toList()
        }
        // "Podcast Lite" is one app mention even when "Podcast" is also installed.
        // Separate mentions and duplicate installed labels still need disambiguation.
        return mentions.filterNot { (range, _) ->
            mentions.any { (other, _) -> other != range && range.first in other && range.last in other }
        }.map { it.second }.distinct().singleOrNull()
    }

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

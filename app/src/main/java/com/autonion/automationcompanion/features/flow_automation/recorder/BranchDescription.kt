package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.serialization.Serializable

@Serializable
internal data class BranchDescription(
    val whenResult: BranchWhen, val action: String, val argument: String = "", val value: String = "",
    val recheck: Boolean = false, val attempts: Int? = null
) {
    companion object {
        private val missingApp = Regex("""(?:on|if|when) (?:the )?(?:image|element|target|control)(?: is)? (?:not found|missing)[, ]+(?:then )?(?:open|launch) (.+)""", RegexOption.IGNORE_CASE)
        private val recovery = Regex(
            """(?:on|if|when) (?:the )?(?:it|image|element|target|control|button|result)(?: is)? (?:not found|missing|isn't there)[, ]+(?:then )?(?:(?:swipe|scroll) (up|down|left|right)|wait (\d+) seconds?)(?:[, ]+(?:and |then )?(?:check again|look again|retry|recheck))?(?: until (?:you find it|found)|[., ]+(?:retry )?(?:(?:at most|up to) )?(\d+) times?)?""",
            RegexOption.IGNORE_CASE)
        private val missingSearch = Regex(
            """(?:on|if|when)\s+(?:the\s+)?(?:image|element|target|control|result)(?:\s+is)?\s+(?:not\s+found|missing)[,\s]+(?:then\s+)?(?:search(?:\s+for)?|look\s+up)\s+(.+)""",
            RegexOption.IGNORE_CASE)
        private val sameField = Regex("""\s+(?:(?:again\s+)?(?:in|using)\s+(?:the\s+)?(?:same|previous|original)\s+(?:search\s+)?(?:box|field|bar)(?:\s+again)?|again)$""", RegexOption.IGNORE_CASE)
        private val thisTime = Regex("""\s+this\s+time$""", RegexOption.IGNORE_CASE)
        private val quotedQuery = Regex("""["“](.+)["”]|['‘](.+)['’]""")
        private val multipleActions = Regex("""\s+(?:and\s+then|then|and\s+(?:open|tap|select|swipe|search|play|wait|click))\s+""", RegexOption.IGNORE_CASE)

        fun common(description: String): BranchDescription? {
            val phrase = description.trim().trimEnd('.')
            missingSearch.matchEntire(phrase)?.let {
                val literal = it.groupValues[1].replace(thisTime, "").replace(sameField, "").replace(thisTime, "").trim()
                val quoted = quotedQuery.matchEntire(literal)
                val query = quoted?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty) ?: literal
                if (quoted == null && (multipleActions.containsMatchIn(query) ||
                    Regex("""\s+(?:in|using)\s+(?:the\s+)?(?:same|another|a different)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query))) return null
                return BranchDescription(BranchWhen.MISSING, "SEARCH", query).validated()
            }
            missingApp.matchEntire(phrase)?.let {
                return BranchDescription(BranchWhen.MISSING, "OPEN_APP", it.groupValues[1].trim())
            }
            val normalized = phrase.replace('’', '\'').replace(Regex("""(?i)\bit's\b"""), "it is")
                .replace(Regex("""(?i)\b[a-z]+(?= (?:seconds?|times?)\b)""")) { numberText(it.value) }
            val match = recovery.matchEntire(normalized) ?: return null
            val direction = match.groupValues[1].lowercase()
            val count = match.groups[3]?.value?.toInt()
            return BranchDescription(BranchWhen.MISSING, if (direction.isEmpty()) "WAIT" else "SWIPE",
                direction.ifEmpty { match.groupValues[2] }, recheck = true, attempts = count).validated()
        }
    }

    fun validated(): BranchDescription {
        require(action in setOf("OPEN_APP", "SWIPE", "WAIT", "SEARCH", "CHOOSE_NODE")) { "Describe one condition and its action, or choose a node." }
        require(whenResult in setOf(BranchWhen.MISSING, BranchWhen.FOUND) || value.isNotBlank()) { "Specify the text to compare." }
        require(attempts == null || (attempts > 0 && recheck && whenResult == BranchWhen.MISSING)) { "Specify a positive count for the missing-target recheck." }
        require(!recheck || action in setOf("SWIPE", "WAIT")) { "Use a wait or swipe to recheck this screen." }
        when (action) {
            "SEARCH" -> require(argument.isNotBlank() && argument.length <= 200) { "Enter a search query of 1–200 characters." }
            "SWIPE" -> require(argument in setOf("up", "down", "left", "right")) { "Specify a swipe direction." }
            "WAIT" -> require(argument.toLongOrNull() in 1L..86400L) { "Specify the wait in seconds (1–86400)." }
            "OPEN_APP" -> require(argument.isNotBlank()) { "Which app should open?" }
        }
        return this
    }

    fun describe(node: FlowNode): String {
        val predicate = when (whenResult) {
            BranchWhen.MISSING -> "the target is missing"
            BranchWhen.FOUND -> "the target is found"
            BranchWhen.CONTAINS -> "the step output contains “$value”"
            BranchWhen.NOT_CONTAINS -> "the step output does not contain “$value”"
            BranchWhen.EQUALS -> "the step output equals “$value”"
            BranchWhen.NOT_EQUALS -> "the step output differs from “$value”"
        }
        val again = if (!recheck) "" else attempts?.let { ", then check again (up to $it times)" } ?: ", then check again until found or stopped"
        if (action == "SEARCH") return "If $predicate, reopen the recorded search field if needed and submit “$argument” once."
        return "If $predicate, use “${node.label}”$again."
    }
}

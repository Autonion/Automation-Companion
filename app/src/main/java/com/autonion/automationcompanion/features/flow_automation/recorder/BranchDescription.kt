package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.visual_trigger.models.VisionAction
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

internal class MissingSwipeDirection(val count: Int, val interval: Int?) :
    IllegalArgumentException("Which way should I swipe? I’ll retry at most $count times and stop when found.") {
    fun choose(direction: String) = BranchDescription(BranchWhen.MISSING, "SWIPE", direction,
        recheck = true, attempts = count, intervalSeconds = interval).validated()
}

@Serializable
internal data class BranchDescription(
    val whenResult: BranchWhen, val action: String, val argument: String = "", val value: String = "",
    val recheck: Boolean = false, val attempts: Int? = null, val backAfterLimit: Boolean = false,
    // Derived from the user's words, never supplied by the model.
    @Transient val intervalSeconds: Int? = null,
    @Transient val needsRetryCount: Boolean = false,
    @Transient val tapWhenFound: Boolean = false
) {
    companion object {
        private val missingApp = Regex("""(?:on|if|when) (?:the )?(?:it|image|element|target|control)(?: is|[’']s)? (?:not found|missing)[, ]+(?:then )?(?:open|launch) (.+)""", RegexOption.IGNORE_CASE)
        private val missingPrefix = Regex(
            """^(?:on|if|when) (?:(?:the )?(?:it|image|element|target|control|button|result)(?: is)? )?(?:not found|missing|gone|isn't there)[, ]+(?:then )?""")
        private val recovery = Regex(
            """(?:(?:swipe|scroll) (up|down|left|right)(?: (?:for )?every \d+ seconds?)?|(?:just )?(?:wait|pause)(?: for)? (\d+) seconds?|(?:keep checking|check|recheck|retry) every (\d+) seconds?|retry|recheck)(?:[, ]+(?:and |then )?(?:check again|look again|retry|recheck))?(?:[., ]+(?:(?:retry|for) )?(?:(?:at most|up to) )?\d+ times?)?""")
        private val interval = Regex("""\bevery (\d+) seconds?\b""")
        private val unbounded = Regex("""\b(?:(?:until|till) (?:you (?:find|see) it|found(?: or stopped)?|(?:it|the (?:image|target|element)) (?:is found|appears|shows up)|(?:manually )?stopped|i stop(?: it)?)|forever|indefinitely|without (?:a )?limit)$""")
        private val recheckWords = Regex("""\b(?:retry|recheck|check again|look again|try again|keep checking|check every)\b""")
        private val countWords = Regex("""\b(\d+) times?\b""")
        // A closing reference to the same target describes the tap already on the graph.
        // Only remove it after recognizing a complete missing-target retry instruction.
        private const val target = "(?:it|the (?:image|target|element|button))"
        private const val found = "(?:$target (?:is )?)?found"
        private val sameTargetTap = Regex(
            """(?: ?[,.;] ?| )(?:and )?(?:then )?(?:tap|click)(?: (?:on )?$target)?(?: (?:if|when|once) $found)?$""")
        private val multipleConditions = Regex("""(?i)\b(?:if|when|unless)\b""")
        private fun normalize(description: String) = description.lowercase().trim().trimEnd('.')
            .replace('’', '\'').replace(Regex("""\bit's\b"""), "it is")
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\b(?:just )?once\b(?! $found)"""), "1 time").replace(Regex("""\btwice\b"""), "2 times")
            .replace(Regex("""(?<=\d)\s*(?:s|secs?)\b"""), " seconds")
            .replace(Regex("""\b[a-z]+(?= (?:seconds?|times?)\b)""")) { numberText(it.value) }

        private val missingSearch = Regex(
            """(?:on|if|when)\s+(?:the\s+)?(?:image|element|target|control|result)(?:\s+is)?\s+(?:not\s+found|missing)[,\s]+(?:then\s+)?(?:search(?:\s+for)?|look\s+up)\s+(.+)""",
            RegexOption.IGNORE_CASE)
        private val sameField = Regex("""\s+(?:(?:again\s+)?(?:in|using)\s+(?:the\s+)?(?:same|previous|original)\s+(?:search\s+)?(?:box|field|bar)(?:\s+again)?|again)$""", RegexOption.IGNORE_CASE)
        private val thisTime = Regex("""\s+this\s+time$""", RegexOption.IGNORE_CASE)
        private val quotedQuery = Regex("""["“](.+)["”]|['‘](.+)['’]""")
        private val multipleActions = Regex("""\s+(?:and\s+then|then|and\s+(?:open|tap|select|swipe|search|play|wait|click))\s+""", RegexOption.IGNORE_CASE)

        fun common(description: String): BranchDescription? {
            val phrase = description.trim().trimEnd('.')
            val normalized = normalize(phrase)
            Regex("""try (\d+) swipes?(?: (up|down|left|right))?[.,] if it still isn't there,? go back and stop""")
                .matchEntire(normalized.replace(Regex("""\b[a-z]+(?= swipes?\b)""")) { numberText(it.value) })?.let {
                    val count = requireNotNull(it.groupValues[1].toIntOrNull()) { "Enter a positive swipe count." }
                    return BranchDescription(BranchWhen.MISSING, "SWIPE", it.groupValues[2].ifEmpty { "up" },
                        recheck = true, attempts = count, backAfterLimit = true).validated()
                }
            val beforeTap = normalized.replaceFirst(sameTargetTap, "")
            if (beforeTap != normalized && missingPrefix.containsMatchIn(beforeTap)) {
                val rule = recoveryRule(beforeTap)
                if (rule?.action == "SWIPE" && rule.recheck) return rule.copy(tapWhenFound = true)
            }
            val instructions = phrase.replace(quotedText, " literal ")
            require(multipleConditions.findAll(instructions).count() <= 1 &&
                !Regex("""(?i)\b(?:otherwise|else|unless)\b""").containsMatchIn(instructions)) {
                "This has more than one outcome. Describe one path first, then add the other condition separately."
            }
            missingSearch.matchEntire(phrase)?.let {
                val literal = it.groupValues[1].replace(thisTime, "").replace(sameField, "").replace(thisTime, "").trim()
                val quoted = quotedQuery.matchEntire(literal)
                val query = quoted?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty) ?: literal
                if (quoted == null && (multipleActions.containsMatchIn(query) ||
                    Regex("""\s+(?:in|using)\s+(?:the\s+)?(?:same|another|a different)\b""", RegexOption.IGNORE_CASE).containsMatchIn(query))) return null
                return BranchDescription(BranchWhen.MISSING, "SEARCH", query).validated()
            }
            require(!multipleActions.containsMatchIn(normalize(instructions).replaceFirst(missingPrefix, "").replace(Regex("""\bthen (?:check again|recheck|retry)\b"""), ""))) {
                "Describe one action for this condition. Add the next action to its path in the editor."
            }
            missingApp.matchEntire(phrase)?.let {
                return BranchDescription(BranchWhen.MISSING, "OPEN_APP", it.groupValues[1].trim()).validated()
            }
            return recoveryRule(normalized)
        }

        private fun recoveryRule(normalized: String): BranchDescription? {
            val body = normalized.replaceFirst(missingPrefix, "")
            if (body == normalized && !body.startsWith("keep checking") && !body.startsWith("retry") &&
                !interval.containsMatchIn(body)) return null
            // A cap takes precedence over the early-exit condition. Never infer a swipe direction.
            val bounded = Regex("""(?:keep )?(?:swiping|scrolling|scroll|swipe)(?: (up|down|left|right))?(?: every (\d+) seconds?)? (?:until|till) (?:found|you (?:find|see) it|it (?:appears|shows up)),? (?:but )?(?:only|at most|up to) (\d+) times?""").matchEntire(body)
            if (bounded != null) {
                val (direction, seconds, limit) = bounded.destructured
                val count = requireNotNull(limit.toIntOrNull()?.takeIf { it > 0 }) { "Enter a positive retry count." }
                val intervalSec = seconds.takeIf { it.isNotBlank() }?.let {
                    requireNotNull(it.toIntOrNull()?.takeIf { n -> n in 1..86400 }) { "Enter an interval of 1–86400 seconds." }
                }
                if (direction.isEmpty()) throw MissingSwipeDirection(count, intervalSec)
                return BranchDescription(BranchWhen.MISSING, "SWIPE", direction, recheck = true,
                    attempts = count, intervalSeconds = intervalSec).validated()
            }
            val match = recovery.matchEntire(body.replace(unbounded, "").trimEnd(' ', ',')) ?: return null
            val direction = match.groupValues[1]
            val seconds = match.groups[2]?.value ?: match.groups[3]?.value ?: "1"
            return BranchDescription(BranchWhen.MISSING, if (direction.isEmpty()) "WAIT" else "SWIPE",
                direction.ifEmpty { seconds }).validatedFor(normalized)
        }
    }

    /** A model can suggest a delay or swipe, but only user instructions can add a loop. */
    fun validatedFor(description: String): BranchDescription {
        if (action != "WAIT" && action != "SWIPE") return validated()
        val words = normalize(description.replace(quotedText, " literal "))
        require(!words.hasProhibition("wait|delay|retry|recheck|check|look|repeat|keep")) {
            "Choose a single action or describe the retry behavior without a conflicting instruction."
        }
        if (action == "WAIT") {
            require(Regex("""\b(?:wait|pause|delay|retry|recheck|check|checking)\b""").containsMatchIn(words)) {
                "What action should happen when this condition matches?"
            }
            Regex("""\b(\d+) seconds?\b""").find(words)?.let {
                require(it.groupValues[1] == argument) { "Please confirm the wait time in seconds." }
            }
        }
        val limit = countWords.find(words)?.groupValues?.get(1)?.let {
            requireNotNull(it.toIntOrNull()?.takeIf { count -> count > 0 }) { "Specify a positive retry count." }
        }
        val every = interval.find(words)?.groupValues?.get(1)?.let {
            requireNotNull(it.toIntOrNull()?.takeIf { seconds -> seconds in 1..86400 }) {
                "Enter an interval of 1–86400 seconds."
            }
        }
        require(!Regex("""\bevery\b""").containsMatchIn(words) || every != null) {
            "How often should I retry? Use whole seconds, for example “every 3 seconds”."
        }
        val unlimited = unbounded.containsMatchIn(words) || every == null && "keep checking" in words && limit == null
        require(limit == null || !unlimited) { "Choose a retry count or retry until found." }
        val retry = every != null || unlimited || recheckWords.containsMatchIn(words)
        require(limit == null || retry || limit == 1) { "Do you want to recheck the target after each action?" }
        val ask = every != null && limit == null && !unlimited
        return copy(recheck = retry, attempts = if (retry && !unlimited && !ask) limit ?: 1 else null,
            intervalSeconds = every, needsRetryCount = ask).validated()
    }

    /** null explicitly selects unlimited retries. Zero performs the action without a recheck. */
    fun withRetries(count: Int?): BranchDescription {
        require(count == null || count >= 0)
        return copy(recheck = count != 0, attempts = count?.takeIf { it > 0 },
            intervalSeconds = intervalSeconds.takeUnless { count == 0 }, needsRetryCount = false,
            tapWhenFound = tapWhenFound && count != 0).validated()
    }

    fun withInterval(seconds: Int): BranchDescription {
        require(recheck && action in setOf("SWIPE", "WAIT") && !backAfterLimit)
        return copy(argument = if (action == "WAIT") seconds.toString() else argument,
            intervalSeconds = seconds, attempts = null, needsRetryCount = true).validated()
    }

    fun checkSource(node: FlowNode) {
        if (!tapWhenFound) return
        val singleTap = when (node) {
            is ScreenMLNode -> node.recordedSelector != null || node.recordedOcr != null
            is VisualTriggerNode -> if (node.visionPresetJson.isBlank()) node.recordedImage != null else {
                val preset = Json.decodeFromString<VisionPreset>(node.visionPresetJson)
                preset.regions.singleOrNull()?.action == VisionAction.Click
            }
            else -> false
        }
        require(singleTap) { "Choose a step that taps a single element or image when found." }
    }

    fun toBranch(node: FlowNode, nextStep: FlowNode? = null): AssistedBranch {
        check(!needsRetryCount) { "Choose a retry count or retry until found." }
        validated()
        // WAIT already supplies its own delay.
        val intervalMs = if (action == "SWIPE") (intervalSeconds ?: 0) * 1000L else 0L
        return AssistedBranch(node, whenResult, value, recheck, attempts, nextStep, backAfterLimit, intervalMs)
    }

    fun validated(): BranchDescription {
        require(intervalSeconds == null || recheck && intervalSeconds in 1..86400)
        require(!needsRetryCount || intervalSeconds != null && attempts == null)
        require(!backAfterLimit || action == "SWIPE" && recheck && attempts != null) { "Specify how many swipes to try before going back." }
        require(action in setOf("OPEN_APP", "SWIPE", "WAIT", "SEARCH", "CHOOSE_NODE")) { "Describe one condition and its action, or choose a node." }
        require(whenResult in setOf(BranchWhen.MISSING, BranchWhen.FOUND) || value.isNotBlank()) { "Specify the text to compare." }
        require(attempts == null || (attempts > 0 && recheck && whenResult == BranchWhen.MISSING)) { "Specify a positive count for the missing-target recheck." }
        require(!recheck || whenResult == BranchWhen.MISSING && action in setOf("SWIPE", "WAIT")) { "Use a wait or swipe to recheck this screen." }
        when (action) {
            "SEARCH" -> require(argument.isNotBlank() && argument.length <= 200) { "Enter a search query of 1–200 characters." }
            "SWIPE" -> require(argument in setOf("up", "down", "left", "right")) { "Specify a swipe direction." }
            "WAIT" -> require(argument.toLongOrNull() in 1L..86400L) { "Specify the wait in seconds (1–86400)." }
            "OPEN_APP" -> require(argument.isNotBlank()) { "Which app should open?" }
        }
        return this
    }

    fun describe(node: FlowNode): String {
        if (tapWhenFound && !needsRetryCount) {
            val delay = intervalSeconds?.let { if (it == 1) " every second" else " every $it seconds" }.orEmpty()
            val limit = when (attempts) {
                null -> "until found or stopped"
                1 -> "once"
                else -> "up to $attempts times"
            }
            return "If the target is missing, swipe $argument$delay and check again $limit. Tap the target once when found."
        }
        if (intervalSeconds != null && attempts != 1) {
            val actionText = if (action == "SWIPE") "swipe $argument" else "check again"
            val intervalText = if (intervalSeconds == 1) "every second" else "every $intervalSeconds seconds"
            val plan = "If the target is missing, $actionText $intervalText"
            return when {
                needsRetryCount -> "$plan. How many times should I retry?"
                attempts == null -> "$plan until found or stopped."
                else -> "$plan, up to $attempts times. Stop retrying as soon as the target is found."
            }
        }
        val predicate = when (whenResult) {
            BranchWhen.MISSING -> "the target is missing"
            BranchWhen.FOUND -> "the target is found"
            BranchWhen.CONTAINS -> "the step output contains “$value”"
            BranchWhen.NOT_CONTAINS -> "the step output does not contain “$value”"
            BranchWhen.EQUALS -> "the step output equals “$value”"
            BranchWhen.NOT_EQUALS -> "the step output differs from “$value”"
        }
        val again = when {
            !recheck -> " once"
            attempts == null -> ", then check again until found or stopped"
            attempts == 1 -> ", then check again once"
            else -> ", then check again (up to $attempts times)"
        }
        if (action == "SEARCH") return "If $predicate, reopen the recorded search field if needed and submit “$argument” once."
        if (backAfterLimit) return "If missing, swipe $argument and check again up to $attempts times. If still missing, press Back once and stop."
        return "If $predicate, use “${node.label}”$again."
    }
}

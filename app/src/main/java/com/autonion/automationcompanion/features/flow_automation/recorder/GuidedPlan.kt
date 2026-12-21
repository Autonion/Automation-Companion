package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.serialization.Serializable

@Serializable
internal enum class GuideAction {
    TAP, IMAGE, QUERY, READ_TEXT, OPEN_APP, INPUT_TEXT, INPUT_VALUE, INPUT_CLIPBOARD,
    SWIPE, WAIT, REPEAT, READ_CLIPBOARD, WRITE_CLIPBOARD,
    READ_FIRST_LINE, QUERY_VALUE, APPEND_VALUE, PICK_RESULT, SCROLL_TO_END
}

@Serializable
internal data class GuideStep(val action: GuideAction, val value: String = "", val amount: Int = 0,
                              val verifyReturn: Boolean = false) {
    val description get() = when (action) {
        GuideAction.TAP -> "Tap $value"
        GuideAction.IMAGE -> "Select an image to tap • $value"
        GuideAction.QUERY -> "Search for “$value”"
        GuideAction.READ_TEXT -> "Read the current $value from the screen"
        GuideAction.READ_FIRST_LINE -> "Read the first line of the selected text"
        GuideAction.QUERY_VALUE -> "Search for the text read earlier and submit"
        GuideAction.APPEND_VALUE -> "Append the text read earlier on a new line in the selected field"
        GuideAction.PICK_RESULT -> "Choose a result to open"
        GuideAction.SCROLL_TO_END -> "Scroll down slowly until the end of the page"
        GuideAction.OPEN_APP -> if (verifyReturn) "Return to $value and check the original page title" else "Open $value"
        GuideAction.INPUT_TEXT -> "Enter “$value”"
        GuideAction.INPUT_VALUE -> "Enter the text read earlier"
        GuideAction.INPUT_CLIPBOARD -> "Paste the clipboard"
        GuideAction.SWIPE -> "Swipe $value"
        GuideAction.WAIT -> when (amount) {
            1 -> "Wait 1 second"
            in 2..3600 -> "Wait $amount seconds"
            else -> "Enter a wait of 1–3600 seconds"
        }
        GuideAction.REPEAT -> when (amount) {
            0 -> "Repeat the remaining steps until stopped"
            1 -> "Run the remaining steps once"
            else -> if (amount > 1) "Repeat the remaining steps $amount times" else "Enter a repeat count"
        }
        GuideAction.READ_CLIPBOARD -> "Read the clipboard into this flow"
        GuideAction.WRITE_CLIPBOARD -> if (value.isEmpty()) "Copy the text read earlier to the clipboard" else "Copy “$value” to the clipboard"
    }
}

internal fun RecorderRequest.checkedPlan(): RecorderRequest {
    require(supported && app.isNotBlank() && app.length <= 120 && steps.size in 1..32) { "Review the starting app and steps." }
    var hasValue = false
    var loop = false
    for ((index, step) in steps.withIndex()) {
        require(step.value.length <= 2000) { "Shorten the step text." }
        require(!step.verifyReturn || step.action == GuideAction.OPEN_APP && hasValue) { "Read the page title before returning to its app." }
        when (step.action) {
            GuideAction.SWIPE -> require(step.value in setOf("up", "down", "left", "right")) { "Choose a swipe direction." }
            GuideAction.WAIT -> require(step.amount in 1..3600) { "Choose a wait of 1–3600 seconds." }
            GuideAction.REPEAT -> {
                require(!loop) { "Which actions should repeat together? Use one repeat for the group." }
                require(index < steps.lastIndex) { "What should repeat? Move Repeat before the actions you want to repeat." }
                require(step.amount >= 0) { "Choose a repeat count or select Until stopped." }
                loop = true
            }
            GuideAction.READ_TEXT, GuideAction.READ_FIRST_LINE, GuideAction.READ_CLIPBOARD -> {
                require(step.action != GuideAction.READ_TEXT || step.value.isNotBlank()) { "Which text should I read from the source screen?" }
                hasValue = true
            }
            GuideAction.QUERY_VALUE, GuideAction.INPUT_VALUE, GuideAction.APPEND_VALUE ->
                require(hasValue) { "Choose a text source before inserting its value." }
            GuideAction.WRITE_CLIPBOARD -> require(hasValue || step.value.isNotBlank()) { "Choose text to copy." }
            GuideAction.QUERY -> require(step.value.isNotBlank() && step.value.length <= 200) { "Review the search query." }
            GuideAction.OPEN_APP, GuideAction.TAP, GuideAction.INPUT_TEXT -> require(step.value.isNotBlank()) { "Specify the app, control or text for this step." }
            else -> Unit
        }
    }
    return copy(intent = "plan")
}

/** Reject an invented effect even if the model produced well-formed JSON. Only inspect
 * verbs outside quoted content, so a message such as “scroll down” stays literal. */
internal fun RecorderRequest.checkInstructions(prompt: String): RecorderRequest {
    val actions = prompt.replace(quotedText, " literal ")
    fun mentions(verbs: String) = Regex("""(?i)\b(?:$verbs)\b""").containsMatchIn(actions)
    val taps = RecorderScope.controls(targets, steps)
    RecorderScope.check(prompt, taps)
    for (verb in listOf("send", "install", "start", "play", "submit", "delete", "scroll", "swipe")) {
        if (actions.hasProhibition(verb)) {
            require(taps.none { Regex("""(?i)\b$verb\b""").containsMatchIn(it) }) {
                "The proposed tap conflicts with your request to skip $verb. Review the controls."
            }
        }
    }
    if (messageInstructions(prompt, app).draftOnly && mentions("chat|draft|unsent|message|recipient|send")) {
        require(taps.none { Regex("""(?i)\b(?:send|submit)\b""").containsMatchIn(it) }) {
            "This draft should stay unsent. Choose the message field without a Send step."
        }
    }
    if (steps.any { it.action == GuideAction.INPUT_CLIPBOARD || it.action == GuideAction.READ_CLIPBOARD }) {
        require(mentions("clipboard|paste|copied")) {
            "Choose which text to read from the source app. This plan uses the clipboard instead."
        }
    }
    if (mentions("if|unless|otherwise") && steps.isNotEmpty()) {
        error("Record the target first, then add this condition to its output. Running every step in order would skip the condition.")
    }
    for (step in steps) when (step.action) {
        GuideAction.READ_FIRST_LINE -> require(mentions("first line")) { "Which line should I read?" }
        GuideAction.QUERY_VALUE -> require(mentions("search|look it up|look up") && !actions.hasProhibition("search|submit")) { "Should I submit the text as a search?" }
        GuideAction.APPEND_VALUE -> require(mentions("below|after|append")) { "Where should I append the text?" }
        GuideAction.PICK_RESULT -> require(mentions("choose|pick|select|page title")) { "Which result should I open?" }
        GuideAction.SCROLL_TO_END -> require(mentions("scroll") && mentions("bottom|end") && !actions.hasProhibition("scroll")) { "Where should I stop scrolling?" }
        GuideAction.SWIPE -> require(mentions("swipe|swiping|scroll|scrolling|flick|drag|next (?:short|reel|video)") && !actions.hasProhibition("swipe|scroll")) {
            "The suggested plan added an unrequested swipe. Review the actions or choose a step manually."
        }
        GuideAction.REPEAT -> require(RecurringActions.explicitLimit(actions) == step.amount) {
            "How many times should the steps repeat?"
        }
        GuideAction.WAIT -> require(mentions("wait|delay|seconds?|pause|apart")) { "The suggested plan added an unrequested wait. Review the actions or choose a step manually." }
        GuideAction.INPUT_TEXT, GuideAction.WRITE_CLIPBOARD -> require(step.value.isEmpty() ||
            prompt.contains(step.value) || step.value.lines().all { it.isNotBlank() && prompt.contains(it) }) {
            "The proposed text wasn't in your request. Select live text or enter the exact words to use."
        }
        GuideAction.QUERY -> require(prompt.contains(step.value, ignoreCase = true)) {
            "Which words should I search for?"
        }
        else -> Unit
    }
    return this
}

/** Preserve the data dependency even when a smaller model returns only the initial search. */
internal fun explicitTransfer(prompt: String): RecorderRequest? {
    val transfer = Regex("""(?i)^(?:please\s+)?(?:search for|look up)\s+(.+?)\s+(?:in|on|using)\s+(.+?)\s*[,;]?\s+(?:and\s+(?:then\s+)?|then\s+)(?:paste|put|insert|write)\s+(?:it|that|the (?:quote|result|text))\s+(?:in(?:to)?|to)\s+(?:the\s+)?(.+?)(?:\s+app)?[.!?]?$""")
        .matchEntire(prompt.trim()) ?: return null
    val (query, source, destination) = transfer.destructured
    return RecorderRequest(source.trim(), emptyList(), true, steps = listOf(
        GuideStep(GuideAction.QUERY, query.trim()), GuideStep(GuideAction.READ_TEXT, "result"),
        GuideStep(GuideAction.OPEN_APP, destination.trim()), GuideStep(GuideAction.INPUT_VALUE)
    )).checkedPlan()
}

/** Parse only complete, unambiguous clauses. Leave free phrasing and quoted conjunctions to the model. */
internal fun explicitOperations(prompt: String, app: String?): RecorderRequest? {
    if (app.isNullOrBlank()) return null
    val name = Regex.escape(app)
    val body = prompt.trim().trimEnd('.', '!', '?').replaceFirst(
        Regex("""(?i)^(?:please\s+)?(?:open|in|on)\s+$name(?:\s+app)?(?:\s*,\s*|\s+(?:and\s+)?(?:then\s+)?)"""), "")
    val clauses = Regex("""(?i)\s+(?:and then|and|then)\s+|\s*[,;]\s*""").split(body)
    val result = mutableListOf<GuideStep>()
    for (raw in clauses) {
        val clause = raw.trim().removePrefix("then ").trim()
        fun arg(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).matchEntire(clause)?.groupValues?.get(1)
        val direction = arg("""(?:swipe|scroll)\s+(up|down|left|right)""")
        val wait = arg("""wait\s+(\d+)\s*(?:s|sec|seconds?)""")
        val repeat = arg("""repeat(?: the following steps)?\s+(\d+)\s+times""")
        val target = arg("""(?:tap|click)\s+(?:on\s+)?(.+)""")
        val launch = arg("""(?:open|launch|switch to)\s+(?:the\s+)?(.+?)(?:\s+app)?""")
        val literal = arg("""(?:type|enter)\s+["“](.+)["”]""")
        val copy = arg("""copy\s+["“](.+)["”]\s+to\s+(?:the\s+)?clipboard""")
        val op = when {
            direction != null -> GuideStep(GuideAction.SWIPE, direction.lowercase())
            wait != null -> GuideStep(GuideAction.WAIT, amount = wait.toIntOrNull() ?: return null)
            repeat != null -> GuideStep(GuideAction.REPEAT, amount = repeat.toIntOrNull() ?: return null)
            target != null -> GuideStep(GuideAction.TAP, target.trim('"', '“', '”'))
            launch != null && (clause.endsWith(" app", true) || !clause.startsWith("open ", true)) ->
                GuideStep(GuideAction.OPEN_APP, launch)
            literal != null -> GuideStep(GuideAction.INPUT_TEXT, literal)
            copy != null -> GuideStep(GuideAction.WRITE_CLIPBOARD, copy)
            clause.matches(Regex("(?i)read (?:the )?clipboard")) -> GuideStep(GuideAction.READ_CLIPBOARD)
            clause.matches(Regex("(?i)paste (?:the )?clipboard")) -> GuideStep(GuideAction.INPUT_CLIPBOARD)
            else -> return null
        }
        result.add(op)
    }
    if (result.all { it.action == GuideAction.TAP } || body == prompt.trim() && result.first().action == GuideAction.OPEN_APP) return null
    return RecorderRequest(app, emptyList(), true, steps = result).checkedPlan()
}

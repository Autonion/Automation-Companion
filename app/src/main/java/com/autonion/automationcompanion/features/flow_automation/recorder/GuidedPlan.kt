package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.serialization.Serializable

@Serializable
internal enum class GuideAction {
    TAP, IMAGE, QUERY, READ_TEXT, OPEN_APP, INPUT_TEXT, INPUT_VALUE, INPUT_CLIPBOARD,
    SWIPE, WAIT, REPEAT, READ_CLIPBOARD, WRITE_CLIPBOARD
}

@Serializable
internal data class GuideStep(val action: GuideAction, val value: String = "", val amount: Int = 0) {
    val description get() = when (action) {
        GuideAction.TAP -> "Tap $value"
        GuideAction.IMAGE -> "Select an image to tap • $value"
        GuideAction.QUERY -> "Search for “$value”"
        GuideAction.READ_TEXT -> "Read the current $value from the screen"
        GuideAction.OPEN_APP -> "Open $value"
        GuideAction.INPUT_TEXT -> "Enter “$value”"
        GuideAction.INPUT_VALUE -> "Enter the text read earlier"
        GuideAction.INPUT_CLIPBOARD -> "Paste the clipboard"
        GuideAction.SWIPE -> "Swipe $value"
        GuideAction.WAIT -> "Wait $amount seconds"
        GuideAction.REPEAT -> if (amount == 0) "Repeat the remaining steps until stopped" else "Repeat the remaining steps $amount times"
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
        when (step.action) {
            GuideAction.SWIPE -> require(step.value in setOf("up", "down", "left", "right")) { "Choose a swipe direction." }
            GuideAction.WAIT -> require(step.amount in 1..3600) { "Choose a wait of 1–3600 seconds." }
            GuideAction.REPEAT -> {
                require(!loop && index < steps.lastIndex && step.amount >= 0) { "Choose one repeat with steps after it." }
                loop = true
            }
            GuideAction.READ_TEXT, GuideAction.READ_CLIPBOARD -> hasValue = true
            GuideAction.INPUT_VALUE -> require(hasValue) { "Choose a text source before inserting its value." }
            GuideAction.WRITE_CLIPBOARD -> require(hasValue || step.value.isNotBlank()) { "Choose text to copy." }
            GuideAction.QUERY -> require(step.value.isNotBlank() && step.value.length <= 200) { "Review the search query." }
            GuideAction.OPEN_APP, GuideAction.TAP, GuideAction.INPUT_TEXT -> require(step.value.isNotBlank()) { "Specify the app, control or text for this step." }
            else -> Unit
        }
    }
    return copy(intent = "plan")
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

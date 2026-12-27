package com.autonion.automationcompanion.features.flow_automation.recorder

/** User-supplied limits. A model response cannot authorize Send or change the repeat count. */
internal data class MessageInstructions(
    val draftOnly: Boolean,
    val count: String,
    val seconds: String,
    val recipient: String,
    val literal: String?,
    val explicitMessage: Boolean
)

internal val numberWords = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
    "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
internal fun numberText(value: String): String = numberWords.indexOf(value.lowercase()).let {
    if (it < 0) value else it.toString()
}

internal val quotedText = Regex("""["“]([^"”]*)["”]|‘([^’]*)’|(?<!\w)'([^']*)'(?!\w)""")
internal fun MatchResult.literalText() = groupValues.drop(1).firstOrNull { it.isNotEmpty() }

internal fun String.hasProhibition(verb: String): Boolean =
    Regex("""(?i)\b(?:don['’]t|do\s+not|never|without|no|not)\s+(?:ever\s+)?(?:$verb)\b""").containsMatchIn(this)

/** Only a single request to open a conversation. Keep any additional actions in the full plan. */
internal fun String.opensChatOnly(app: String, recipient: String): Boolean {
    if (recipient.isBlank()) return false
    val name = Regex.escape(app)
    val chat = Regex.escape(recipient)
    return Regex("""(?i)(?:please\s+)?(?:(?:in|on)\s+$name[, ]+)?open\s+$chat(?:['’]s\s+(?:chat|conversation))?(?:\s+(?:in|on)\s+$name)?[.!?]?""")
        .matches(trim())
}

/** The follow-up field only adds a draft. Quoted text in a typing instruction is literal. */
internal fun draftReply(value: String): String? {
    val reply = value.trim()
    val action = Regex("""(?i)^(?:now\s+|please\s+)?(?:type|enter|write)\s+""").find(reply)
    val text = if (action == null) reply else {
        val rest = reply.drop(action.value.length)
        val quoted = quotedText.find(rest) ?: return null
        if (quoted.range.first != 0) return null
        quoted.literalText() ?: return null
    }
    return text.takeIf { it.isNotBlank() && it.length <= 2000 }
}

internal fun messageInstructions(prompt: String, app: String?): MessageInstructions {
    val actions = prompt.replace(quotedText, " literal ")
    val draft = actions.hasProhibition("send|sending|submit|submitting") ||
        Regex("""(?i)\b(?:unsent|draft|for (?:my review|me to review)|leave (?:it|the text) (?:there|in the (?:box|field)))\b""")
            .containsMatchIn(actions)
    val asksSend = Regex("""(?i)\bsend\b|(?:^|\b(?:and|then|please|to)\s+)(?:text|message)\s+""").containsMatchIn(actions)
    val draftOnly = draft || !asksSend
    val hasChat = Regex("""(?i)\b(?:chat|conversation|friend|recipient|message)\b""").containsMatchIn(actions)
    val quoted = quotedText.findAll(prompt).singleOrNull()
    val before = quoted?.let { prompt.take(it.range.first) }.orEmpty()
    val explicitSend = Regex("""(?i)\b(?:send|text|message)(?:\s+(?:a|the|this|message|text))*\s*$""").containsMatchIn(before)
    val explicitType = (hasChat || draft) && Regex("""(?i)\b(?:type|enter|write)\s*$""").containsMatchIn(before)
    val number = """(?:\d+(?:\.\d+)?|${numberWords.joinToString("|")})"""
    val interval = Regex("""(?i)\b(?:every\s+)?($number)\s*(?:s|secs?|seconds?)\b""").find(actions)
    val times = Regex("""(?i)\b($number)\s+times?\b""").find(actions)
    val count = when {
        draftOnly -> "1"
        times != null -> numberText(times.groupValues[1]).takeIf { (it.toIntOrNull() ?: 0) > 0 }.orEmpty()
        Regex("""(?i)\btwice\b""").containsMatchIn(actions) -> "2"
        Regex("""(?i)\b(?:every|repeat|repeatedly|apart)\b""").containsMatchIn(actions) -> ""
        else -> "1"
    }
    val owner = Regex("""(?i)\bopen\s+([^,.;\n]{1,80}?)['’]s\s+(?:chat|conversation)\b""").find(prompt)
    val chat = app?.let {
        Regex("""(?i)\bopen\s+([^,.;\n]{1,80}?\s+chat)\s+(?:in|on)\s+${Regex.escape(it)}\b""").find(prompt)
    }
    val recipient = (owner ?: chat)?.groupValues?.get(1)?.trim().orEmpty()
    return MessageInstructions(draftOnly, count, interval?.let { numberText(it.groupValues[1]) }.orEmpty(),
        recipient, quoted?.takeIf { explicitSend || explicitType }?.literalText(), explicitSend || explicitType)
}

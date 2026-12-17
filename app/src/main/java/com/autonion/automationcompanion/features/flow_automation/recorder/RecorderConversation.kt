package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.serialization.Serializable

/** The recorder owns the conversation. Only the destination of future model calls changes. */
internal class RecorderSession(
    initial: RecorderModel,
    private val send: suspend (RecorderModel, Boolean, String, String) -> String
) {
    var model = initial
        private set
    private var explicitlyChosen = false
    val assistant = RecorderAssistant { system, input -> send(model, explicitlyChosen, system, input) }

    fun confirmSwitch(next: RecorderModel, configured: RecorderModel?): Boolean {
        if (configured != next) return false
        model = next
        explicitlyChosen = true
        return true
    }
}

/** A reply edits one open recording. It can never start a new task or run a model-generated action. */
internal enum class ReplyKind {
    REJECT, RESCAN, PICK, IMAGE, EDIT_QUERY, EDIT_TEXT, ADD_DRAFT, SEARCH_ONLY, RECIPIENT, TARGET, CONDITION,
    CHOOSE, SAVE_ONLY, SKIP, UNDO, FINISH, MODEL, MORE, HELP, UNKNOWN
}

internal data class RecorderReply(val kind: ReplyKind, val value: String = "")

@Serializable
internal data class ReplyContext(
    val step: String,
    val completed: Int,
    val highlighted: Boolean,
    val rejected: Int,
    val choices: Int,
    val canEditQuery: Boolean = false,
    val canEditText: Boolean = false,
    val canAddDraft: Boolean = false,
    val canStopAfterSearch: Boolean = false,
    val needsRecipient: Boolean = false,
    val canAddCondition: Boolean = false
)

internal sealed interface RetryReply {
    data class Count(val count: Int) : RetryReply
    data object Unlimited : RetryReply
    data object Invalid : RetryReply

    companion object {
        private val counted = Regex("""(?:(?:retry|try|stop after|up to|at most|only|do it|for) )?([0-9]+|[a-z]+)(?: times?| retr(?:y|ies)| attempts?| swipes?)?""")
        private val unlimited = Regex("""(?:keep (?:going|trying|swiping|checking) |retry )?(?:until (?:found(?: or stopped)?|stopped|you find it|i stop(?: it)?|(?:it|the image|the target) (?:is found|appears))|unlimited(?: retries)?|indefinitely|forever|no limit|without a limit)""")
        fun parse(text: String): RetryReply {
            val words = text.trim().lowercase().trimEnd('.', '!').replace(Regex("""\s+"""), " ")
            if (unlimited.matches(words)) return Unlimited
            val count = when (words) {
                "once" -> 1
                "twice" -> 2
                else -> counted.matchEntire(words)?.groupValues?.get(1)?.let(::numberText)?.toIntOrNull()
            }
            return if (count != null && count > 0) Count(count) else Invalid
        }
    }
}

/** Local interpretation keeps literals (especially messages) out of classification requests. */
internal object ConversationReplies {
    private val changeText = Regex("""(?i)^(?:actually[ ,]+)?(?:make (?:that|it)|change (?:it|that|the query|the message|the text) to|replace (?:it|that) with|i meant?|use the text) +(.+)$""")
    private val query = Regex("""(?i)^(?:actually[ ,]+)?(?:search (?:for )?|look up |change (?:the )?query to )(.+)$""")
    private val message = Regex("""(?is)^(?:actually[ ,]+)?(?:type|enter|write|change (?:the )?message to) +(.+)$""")
    private val target = Regex("""(?i)^(?:actually[ ,]+)?(?:find|look for|tap|select|choose|use) +(.+)$""")
    private val condition = Regex("""^(?:(?:add (?:a )?condition|condition)[: ,]+)?(?:if|when|on|unless|retry|recheck|keep checking|check every|try \w+ swipes?)\b""")
    private val asImage = Regex("""(?:(?:please |let me |i want to |can i )*(?:save|use|select|pick|choose|record|capture|switch to|try)(?: it| this| that| the target| this control| this field)?(?: as)? )?(?:an? |the |that )?(?:image|visual trigger)(?: for (?:this|the) (?:field|step|control))?(?: instead| again)?""")
    private val pick = Regex("""(?:(?:let me |i want to |can i )?(?:show you|show me|pick|choose|select)(?: where it is| the chat| the target| it| one| the right one)?(?: myself| manually)?|(?:use |select (?:it )?as )?(?:an? )?(?:ui element|screen understanding)(?: instead)?)""")
    private val refusal = Regex("""(?:no(?:[, ]+that.s .+)?|(?:no[, ]+)?(?:that.s not (?:it|the .+)|wrong (?:one|control|button|field|target)|the other (?:one|[\p{L} ]+)|that.s .+[, ]+try again|not (?:it|this|that|this one|that one)))""")
    private fun literal(text: String) = text.trim().let { quotedText.matchEntire(it)?.literalText() ?: it }
    private fun Regex.value(raw: String) = matchEntire(raw)?.groupValues?.get(1)?.let(::literal)

    fun local(raw: String, context: ReplyContext): RecorderReply {
        val text = raw.trim()
        val words = text.lowercase().replace('’', '\'').trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ")
        fun reply(kind: ReplyKind, value: String = "") = RecorderReply(kind, value)
        when (words) {
            "stop", "finish", "done", "finish recording", "stop recording", "review flow", "review graph" -> return reply(ReplyKind.FINISH)
            "undo", "undo that", "undo last step", "remove this step" -> return reply(ReplyKind.UNDO)
            "more", "options", "more options" -> return reply(ReplyKind.MORE)
            "change model", "switch model", "switch assistant" -> return reply(ReplyKind.MODEL)
            "help", "what can i say", "what are we doing" -> return reply(ReplyKind.HELP)
            "save only", "just save", "save for replay", "save without tapping" -> return reply(ReplyKind.SAVE_ONLY)
            "add condition", "add a condition", "add a rule" -> return reply(ReplyKind.CONDITION)
            "skip", "skip this", "skip this step" -> return reply(ReplyKind.SKIP)
            "try again", "check again", "look again", "scan again", "rescan" -> return reply(ReplyKind.RESCAN)
        }
        if (context.canStopAfterSearch && words in setOf("save just the steps up to the search", "just search",
                "don't pick a video", "don't pick a video. save just the steps up to the search", "stop after the search",
                "stop after searching", "search only")) return reply(ReplyKind.SEARCH_ONLY)
        if (context.canAddDraft && Regex("""^(?:now |please )?(?:type|enter|write) """).containsMatchIn(words)) {
            val draft = draftReply(text)
            return if (draft == null) reply(ReplyKind.HELP) else reply(ReplyKind.ADD_DRAFT, draft)
        }
        if (condition.containsMatchIn(words)) return reply(ReplyKind.CONDITION,
            text.replaceFirst(Regex("""(?i)^(?:add (?:a )?condition|condition)[: ,]+"""), ""))
        if (asImage.matches(words)) return reply(ReplyKind.IMAGE)
        if (pick.matches(words)) return reply(ReplyKind.PICK)
        if (refusal.matches(words)) return reply(ReplyKind.REJECT)
        if (context.choices > 0) {
            val n = listOf("first","second","third","fourth","fifth").indexOf(words.removePrefix("the ").removeSuffix(" one")) + 1
            val ordinal = if (n > 0) n else words.removePrefix("number ").toIntOrNull()
            if (ordinal != null) return reply(ReplyKind.CHOOSE, ordinal.toString())
        }
        if (context.canEditQuery) (query.value(text.removeSuffix(".")) ?: changeText.value(text.removeSuffix(".")))?.let { return reply(ReplyKind.EDIT_QUERY, it) }
        if (context.canEditText) (message.value(text) ?: changeText.value(text))?.let { return reply(ReplyKind.EDIT_TEXT, it) }
        if (context.needsRecipient && words !in setOf("yes", "ok", "okay") && text.isNotBlank())
            return reply(ReplyKind.RECIPIENT, literal(text))
        if (context.step == "navigation" || context.step == "finished") {
            target.value(text)?.let { return reply(ReplyKind.TARGET, it) }
        }
        return reply(ReplyKind.UNKNOWN)
    }
}

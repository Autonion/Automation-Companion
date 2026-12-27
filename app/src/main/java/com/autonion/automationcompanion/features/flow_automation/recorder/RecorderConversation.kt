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
    // The same assistant survives a mid-recording switch. Recheck the destination for each request.
    val assistant = RecorderAssistant({ model.mode }) { system, input -> send(model, explicitlyChosen, system, input) }

    fun confirmSwitch(next: RecorderModel, configured: RecorderModel?): Boolean {
        if (configured != next) return false
        model = next
        explicitlyChosen = true
        return true
    }
}

/** A reply edits one open recording. It can never start a new task or run a model-generated action. */
internal enum class ReplyKind {
    REJECT, RESCAN, PICK, IMAGE, OCR, EDIT_QUERY, EDIT_TEXT, ADD_DRAFT, SEARCH_ONLY, RECIPIENT, TARGET, CONDITION,
    CHOOSE, SAVE_ONLY, CONFIRM_SAVE, PAUSE, RESUME, CLARIFY, SKIP, UNDO, FINISH, MODEL, MORE, HELP, UNKNOWN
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
    data class Interval(val seconds: Int) : RetryReply
    data object Unlimited : RetryReply
    data object Invalid : RetryReply

    companion object {
        private val counted = Regex("""(?:(?:retry|try|stop after|up to|at most|only|do it|for) )?([0-9]+|[a-z]+)(?: times?| retr(?:y|ies)| attempts?| swipes?)?""")
        private val unlimited = Regex("""(?:just )?(?:keep (?:going|trying|swiping|checking) |retry )?(?:(?:until|till) (?:found(?: or stopped)?|stopped|you (?:find|see) it|i stop(?: it)?|(?:it|the image|the target) (?:is found|appears|shows up))|unlimited(?: retries)?|indefinitely|forever|no limit|without a limit)""")
        fun parse(text: String): RetryReply {
            val words = text.trim().lowercase().trimEnd('.', '!').replace(Regex("""\s+"""), " ")
            if (unlimited.matches(words)) return Unlimited
            Regex("""(?:actually[, ]+)?(?:make (?:that|it) )?every (\d+|[a-z]+) (?:s|secs?|seconds?)""").matchEntire(words)?.let {
                val seconds = numberText(it.groupValues[1]).toIntOrNull()
                return if (seconds != null && seconds in 1..86400) Interval(seconds) else Invalid
            }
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
    private val ocr = Regex("""(?i)(?:please )?(?:(?:use|try|select|pick|choose|switch to|save)(?: it| this| that)?(?: as)? )?(?:text \(ocr\)|ocr|text recognition|text ocr)(?: instead| again)?[.!?]?""")
    fun wantsOcr(value: String) = ocr.matches(value.trim())
    // Match whole instructions so that quoted titles and requests to skip only ads stay literal.
    private val resultsOnly = Regex(
        """(?:please )?(?:(?:just|only)(?: show| list)? (?:me )?(?:the )?(?:search )?results|(?:show |list )?(?:me )?(?:the )?(?:search )?results (?:only|are enough|are fine|will do)|(?:just search|search only|stop (?:at (?:the )?results|after (?:the )?search(?:ing)?)|save just the steps up to the search))""")
    private val noResult = Regex(
        """(?:please )?(?:don'?t|do not|never) (?:open|play|select|choose|pick|tap|click)(?: on)?(?: anything(?: else)?| any(?:thing)? of them| (?:a |an |the |any )?(?:first )?(?:results?|videos?|links?|items?|songs?|tracks?)| it| one)?(?: please)?""")

    private fun stopAfterSearch(words: String): Boolean {
        val clauses = words.split(Regex("""\s*[,.;!]+\s*| (?:and|but) """)).filter(String::isNotBlank)
        return clauses.any { resultsOnly.matches(it) || noResult.matches(it) } &&
            clauses.all { it == "that's enough" || resultsOnly.matches(it) || noResult.matches(it) }
    }

    private val manual = Regex(
        """(?:(?:please|can i|could i|i'll|i will|let me|lemme|i want to) )?(?:point (?:it out|to (?:it|(?:the |a )?(?:right |correct )?(?:spot|one|target|control|field|button)))|show you (?:where|which one|the (?:right |correct )?(?:spot|one|target|field)))(?: myself| manually)?""")
    private val option = Regex(
        """(?:(?:could we|could you|can we|let's|please) )?(?:(?:go with|choose|pick|use|select|take) )?(?:the )?(?:number |option |#)?(\d+|first|second|third|fourth|fifth|one|two|three|four|five|runner[- ]?up)(?: one)?(?:,? (?:pls|please|plz))?""")
    private val recipientDescription = Regex(
        """(?i)(?:please )?(?:the )?(?:one|chat|contact) (?:from|at|with|in|for) (?:the )?(.+?)(?: please)?""")

    // These labels are local only. CHOOSE rechecks the row on the current screen before review.
    fun recipientChoice(text: String, labels: List<String>): RecorderReply? {
        if (labels.isEmpty()) return null
        val hint = recipientDescription.matchEntire(text.trim().trimEnd('.', '!', '?'))?.groupValues?.get(1)
            ?: return null
        val word = Regex("""(?i)(?<![\p{L}\p{M}\p{N}])${Regex.escape(hint)}(?![\p{L}\p{M}\p{N}])""")
        val index = labels.indices.singleOrNull { word.containsMatchIn(labels[it]) }
            ?: return RecorderReply(ReplyKind.CLARIFY, "Which chat do you mean? Choose a visible name or enter the full name.")
        return RecorderReply(ReplyKind.CHOOSE, (index + 1).toString())
    }

    private val correction = Regex(
        """(?i)^(?:(?:oops|sorry|actually|no)[, ]+)*(?:i meant?|i wanted|it should be|make that) +(.+)$""")
    private val contrast = Regex("""(?i),\s*(?:not|instead of)\s+.+$""")

    private val changeText = Regex("""(?i)^(?:actually[ ,]+)?(?:make (?:that|it)|change (?:it|that|the query|the message|the text) to|replace (?:it|that) with|i meant?|use the text) +(.+)$""")
    private val query = Regex("""(?i)^(?:actually[ ,]+)?(?:search (?:for )?|look up |change (?:the )?query to )(.+)$""")
    private val message = Regex("""(?is)^(?:actually[ ,]+)?(?:type|enter|write|change (?:the )?message to) +(.+)$""")
    private val target = Regex("""(?i)^(?:actually[ ,]+)?(?:find|look for|tap|select|choose|use) +(.+)$""")
    private val condition = Regex("""^(?:(?:add (?:a )?condition|condition)[: ,]+)?(?:if|when|on|unless|retry|recheck|keep checking|check every|try \w+ swipes?)\b""")
    private val asImage = Regex("""(?:(?:please |let me |i want to |can i )*(?:save|use|select|pick|choose|record|capture|switch to|try)(?: it| this| that| the target| this control| this field)?(?: as)? )?(?:an? |the |that )?(?:image(?: match)?|visual trigger)(?: for (?:this|the) (?:field|step|control))?(?: instead| again)?""")
    private val pick = Regex("""(?:(?:let me |i want to |can i )?(?:show you|show me|pick|choose|select)(?: where it is| the chat| the target| it| one| the right one)?(?: myself| manually)?|(?:use |select (?:it )?as )?(?:an? )?(?:ui element|screen understanding)(?: instead)?)""")
    private val refusal = Regex("""(?:no(?:[, ]+that.s .+)?|(?:no[, ]+)?(?:that.s not (?:it|the .+)|wrong (?:one|control|button|field|target)|the other (?:one|[\p{L} ]+)|that.s .+[, ]+try again|not (?:it|this|that|this one|that one)))""")
    private fun literal(text: String) = text.trim().let { quotedText.matchEntire(it)?.literalText() ?: it }
    private fun Regex.value(raw: String) = matchEntire(raw)?.groupValues?.get(1)?.let(::literal)

    fun local(raw: String, context: ReplyContext, currentQuery: String? = null): RecorderReply {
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
            "just save it", "save it", "save this" -> return reply(ReplyKind.CONFIRM_SAVE)
            "wait", "pause", "pause recording", "wait, don't do that", "wait don't do that", "don't do that", "hold on", "stop that" -> return reply(ReplyKind.PAUSE)
            "resume", "resume recording", "continue from where we left off" -> return reply(ReplyKind.RESUME)
            "can you look again now", "look again now", "please look again" -> return reply(ReplyKind.RESCAN)
            "add condition", "add a condition", "add a rule" -> return reply(ReplyKind.CONDITION)
            "skip", "skip this", "skip this step" -> return reply(ReplyKind.SKIP)
            "try again", "check again", "look again", "scan again", "rescan" -> return reply(ReplyKind.RESCAN)
        }
        if (context.canStopAfterSearch && stopAfterSearch(words)) return reply(ReplyKind.SEARCH_ONLY)
        if (words in setOf("don't open anything", "do not open anything", "don't tap anything", "do not tap anything"))
            return reply(ReplyKind.PAUSE)
        if (context.canAddDraft && Regex("""^(?:now |please )?(?:type|enter|write) """).containsMatchIn(words)) {
            val draft = draftReply(text)
            return if (draft == null) reply(ReplyKind.HELP) else reply(ReplyKind.ADD_DRAFT, draft)
        }
        if (condition.containsMatchIn(words)) return reply(ReplyKind.CONDITION,
            text.replaceFirst(Regex("""(?i)^(?:add (?:a )?condition|condition)[: ,]+"""), ""))
        if (wantsOcr(words)) return reply(ReplyKind.OCR)
        if (asImage.matches(words) || context.highlighted &&
            Regex("""(?:use|save) (?:the |this )?(?:album cover|cover|thumbnail|icon|button) as (?:an? )?image(?: instead)?""").matches(words))
            return reply(ReplyKind.IMAGE)
        if (context.step == "search results" && Regex("""(?:the )?one with (?:the |a )?.+ (?:cover|thumbnail|picture)""").matches(words))
            return reply(ReplyKind.PICK)
        if (context.highlighted && Regex("""(?:nah|nope)[, ]+.+""").matches(words)) return reply(ReplyKind.REJECT)
        if (manual.matches(words)) return reply(ReplyKind.PICK)
        if (pick.matches(words)) return reply(ReplyKind.PICK,
            if ("screen understanding" in words || "ui element" in words) "element" else "")
        if (refusal.matches(words)) return reply(ReplyKind.REJECT)
        val choice = option.matchEntire(words)
        if (choice != null && (context.choices > 0 || words.toIntOrNull() == null && !context.needsRecipient)) {
            val token = choice.groupValues[1]
            if (token.startsWith("runner")) return reply(ReplyKind.CHOOSE, "2")
            val index = listOf("first", "second", "third", "fourth", "fifth").indexOf(token) + 1
            val ordinal = if (index > 0) index.toString() else numberText(token)
            return reply(ReplyKind.CHOOSE, ordinal)
        }
        if (context.canEditText && words in setOf("just put mine there", "put mine there", "replace it", "append it"))
            return reply(ReplyKind.CLARIFY, "What text should I use? The existing draft is unchanged. Specify whether to append or replace it.")
        if (context.canEditQuery) {
            val input = text.removeSuffix(".")
            correction.matchEntire(input)?.groupValues?.get(1)?.let { value ->
                // A comma inside a quoted title belongs to the title, even if followed by "not".
                val previous = currentQuery?.takeIf(String::isNotBlank)?.let {
                    Regex("""(?i)\s+(?:not|instead of)\s+${Regex.escape(it)}$""").find(value)
                }
                val split = (contrast.find(value) ?: previous)?.range?.first
                val title = if (split == null || quotedText.findAll(value).any { split in it.range })
                    value else value.take(split)
                return reply(ReplyKind.EDIT_QUERY, literal(title))
            }
            (query.value(input) ?: changeText.value(input))?.let { return reply(ReplyKind.EDIT_QUERY, it) }
        }
        if (context.canEditText) (message.value(text) ?: changeText.value(text))?.let { return reply(ReplyKind.EDIT_TEXT, it) }
        if (context.needsRecipient && words !in setOf("yes", "ok", "okay") && text.isNotBlank())
            return reply(ReplyKind.RECIPIENT, literal(text))
        if (context.step == "navigation" || context.step == "finished") {
            target.value(text)?.let { return reply(ReplyKind.TARGET, it) }
        }
        return reply(ReplyKind.UNKNOWN)
    }
}

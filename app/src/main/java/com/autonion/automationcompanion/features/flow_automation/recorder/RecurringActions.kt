package com.autonion.automationcompanion.features.flow_automation.recorder

/**
 * A time interval is not a count. Parse the schedule separately and ask the assistant
 * for one pass only. The user supplies the scope and limit before any nodes are saved.
 */
internal object RecurringActions {
    private val number = """(?:\d+|${numberWords.joinToString("|")})"""
    private const val units = """(?:seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)"""
    private val interval = Regex("""(?i)\b(?:(?:once|for)\s+)?(?:every|each)\s+(?:(-?\d+(?:\.\d+)?|(?:a few|[a-z]+)(?=\s))\s*)?($units)\b""")
    private val apart = Regex("""(?i)\b($number)\s*($units)\s+apart\b""")
    private val limit = Regex("""(?i)\b(?:(?:for|only|up to|at most|stop after)\s+)?(-?\d+(?:\.\d+)?|$number)\s+times?\b|\btwice\b""")
    private val unlimited = Regex("""(?i)\b(?:(?:until|till) (?:stopped|i stop(?: it)?|i say stop)|forever|indefinitely|without a limit|no limit)\b""")
    private val repeating = Regex("""(?i)\b(?:repeatedly|over and over(?: again)?|on repeat|keep (?=swiping|scrolling|tapping|clicking|pressing)|repeat(?: this| that| it)?(?=\s+(?:every|until|forever|twice|$number times)|$))\b""")
    private val separate = Regex("""(?i)\s*[,;]\s*(?:and )?(?:then )?|\s+(?:and then|and|then)\s+""")
    private val direction = Regex("""(?i)(?:swipe|scroll|flick|swiping|scrolling)(?: (up|down|left|right))?""")
    private val feeds = Regex("""(?i)(?:(?:open|watch|play|go to|launch|in|on) )?(?:(youtube|yt) shorts|shorts (?:in|on) (youtube|yt)|(?:instagram|insta) reels|reels (?:in|on) (?:instagram|insta))""")
    private val next = Regex("""(?i)(?:(?:go|move|swipe|scroll|skip) to (?:the )?)?next (?:short|reel|video)""")

    private fun masked(text: String) = text.replace(quotedText) { "#".repeat(it.value.length) }

    private fun seconds(amount: String, unit: String): Int? {
        val factor = when (unit.first().lowercaseChar()) {
            'm' -> 60
            'h' -> 3600
            else -> 1
        }
        return numberText(amount.ifBlank { "1" }).toIntOrNull()?.takeIf { it in 1..3600 / factor }?.times(factor)
    }

    private fun count(text: String): Int? {
        if (unlimited.matches(text.trim().trimEnd('.', '!')) || text.equals("unlimited", true)) return 0
        return (RetryReply.parse(text) as? RetryReply.Count)?.count
    }

    private fun parseLimit(match: MatchResult): Int? = when {
        unlimited.matches(match.value) -> 0
        match.value.equals("twice", true) -> 2
        else -> numberText(match.groupValues[1]).toIntOrNull()?.takeIf { it > 0 }
    }

    fun explicitLimit(words: String): Int? =
        (limit.findAll(words) + unlimited.findAll(words)).singleOrNull()?.let(::parseLimit)

    suspend fun interpret(
        prompt: String, namedApp: String?, single: suspend (String) -> RecorderRequest
    ): RecorderRequest? {
        val raw = prompt.trim().trimEnd('.', '!', '?')
        val words = masked(raw)
        val intervals = (interval.findAll(words) + apart.findAll(words)).toList()
        val limits = (limit.findAll(words) + unlimited.findAll(words)).toList()
        val marker = repeating.find(words)
        if (intervals.isEmpty() && limits.isEmpty() && marker == null) return null
        // Chat has a dedicated send review, including recipient, count and spacing.
        if (!messageInstructions(prompt, namedApp).draftOnly || words.contains(Regex("""(?i)\b(?:if|unless|otherwise|whenever|when)\b"""))) return null
        if (intervals.isEmpty() && marker == null && !Regex("""(?i)\b(?:tap|click|press|swipe|scroll|type|enter|paste|read|copy|search|repeat|open|play)\b""").containsMatchIn(words)) return null
        // Preserve the explicit "repeat ... times then ..." syntax and specialized multi-step recipes.
        if (intervals.isEmpty() && (explicitInstructions(prompt, namedApp) != null ||
                Regex("""(?i)\brepeat(?: the following steps)?\s+\d+ times (?:and |then )""").containsMatchIn(words))) return null
        require(intervals.size <= 1 && limits.size <= 1) {
            "I found more than one interval or stopping point. Which single action or sequence should repeat?"
        }
        require(!words.hasProhibition("repeat|loop|tap|click|press|swipe|scroll|type|enter|paste|open|play") &&
            !Regex("""(?i)\b(?:until|till)\b""").containsMatchIn(words.replace(unlimited, ""))) {
            "What should I repeat? For a stop condition such as finding an image, record the target and add a condition."
        }
        val timing = intervals.singleOrNull()
        require(!Regex("""(?i)(?:^|\s)-\d+(?:\.\d+)?\s+times?\b""").containsMatchIn(words)) {
            "Use a positive repeat count or say “until stopped”."
        }
        val bound = limits.singleOrNull()
        val requested = bound?.let(::parseLimit)
        val period = timing?.let { seconds(it.groupValues[1], it.groupValues[2]) }
        val parts = listOfNotNull(timing, bound, marker).sortedBy { it.range.first }
        val body = StringBuilder(raw)
        for (part in parts.asReversed()) body.replace(part.range.first, part.range.last + 1, " ")
        val action = body.toString().trim(' ', ',', ';').replace(Regex("""(?i)\s+(?:and|then)$"""), "")
            .trimEnd(' ', ',', ';').replaceFirst(Regex("""(?i)^(?:please |i want to |can you |could you )"""), "")
        require(action.isNotBlank()) { "Which app and action should I repeat?" }
        val suffix = words.drop(parts.last().range.last + 1).trim(' ', ',', ';')
        require(!Regex("""(?i)^(?:and |then |after that )""").containsMatchIn(suffix)) {
            "Which steps should repeat? Put the one-time actions first and the repeating actions last."
        }
        val prefixLoop = words.take(parts.first().range.first).trim().isBlank()
        fun finish(request: RecorderRequest, from: Int) =
            schedule(request, from, timing != null, period, requested)
        if (namedApp == null && !Regex("""(?i)\b(?:in|on|open|launch|using|youtube|yt|instagram|insta)\b""").containsMatchIn(masked(action)) &&
            Regex("""(?i)^(?:tap|click|press|swipe|scroll|paste|type|enter|read|copy)\b""").containsMatchIn(action)) {
            throw OpeningQuestion("Which app should I use for this repeat?") { app ->
                requireNotNull(simple(action, app, ::finish)) { "Include the app and action in the description." }
            }
        }
        simple(action, namedApp) { plan, from -> finish(plan, if (prefixLoop) 0 else from) }?.let { return it }
        val plan = try {
            single(action)
        } catch (question: OpeningQuestion) {
            // A request for an app, title or other detail must not discard the schedule.
            throw OpeningQuestion(question.question, question.repeatCount) { reply ->
                fromPlan(question.answer(reply), action, prefixLoop, ::finish)
            }
        } catch (missing: MissingSearchQuery) {
            throw OpeningQuestion(missing.message ?: "What should I search for?") { reply ->
                fromPlan(RecorderRequest(missing.app, emptyList(), true, missing.intent, query = reply), action, prefixLoop, ::finish)
            }
        }
        return fromPlan(plan, action, prefixLoop, ::finish)
    }

    private fun fromPlan(
        plan: RecorderRequest, action: String, prefixLoop: Boolean, finish: (RecorderRequest, Int) -> RecorderRequest
    ): RecorderRequest {
        val playback = plan.intent in setOf("play", "select") && plan.resultRule == ResultRule.ANY
        val steps = when {
            plan.steps.isNotEmpty() -> plan.steps
            playback && !plan.query.isNullOrBlank() -> {
                require(Regex("""(?i)\b(?:play|watch|put on|choose|pick|select|open)\b""").containsMatchIn(masked(action))) {
                    "Do you want to open a result? Include that action in your request."
                }
                listOf(GuideStep(GuideAction.QUERY, plan.query), GuideStep(GuideAction.PICK_RESULT))
            }
            plan.intent == "search" && !plan.query.isNullOrBlank() -> {
                require(Regex("""(?i)\b(?:search(?: for)?|look up|find|query)\b""").containsMatchIn(masked(action)) &&
                    !Regex("""(?i)\bsearch (?:icon|button|tab|bar|field|box)\b""").containsMatchIn(masked(action))) {
                    "Which control should I tap? For a search, include the exact query."
                }
                listOf(GuideStep(GuideAction.QUERY, plan.query))
            }
            plan.intent == "navigation" -> plan.targets.map { GuideStep(GuideAction.TAP, it) }
            else -> emptyList()
        }
        require(steps.isNotEmpty()) { "Which action should repeat in ${plan.app}? Name a control or describe a gesture." }
        val request = plan.copy(steps = steps, targets = emptyList(), intent = "plan", query = null)
        if (steps.size == 1 || prefixLoop || playback && plan.steps.isEmpty()) return finish(request, 0)
        val options = steps.mapIndexed { i, step -> "${i + 1}. ${step.description.take(45)}" }.joinToString("\n")
        throw OpeningQuestion("Which step should start the repeat? Enter its number. All steps after it will repeat too.\n$options") {
            val start = numberText(it).toIntOrNull()
            require(start != null && start in 1..steps.size) { "Enter a step number from 1 to ${steps.size}." }
            finish(request, start - 1)
        }
    }

    /** Resolve common complete clauses without guessing a control, an app or an arbitrary direction. */
    private fun simple(
        text: String, namedApp: String?, finish: (RecorderRequest, Int) -> RecorderRequest
    ): RecorderRequest? {
        val clauses = mutableListOf<String>()
        var start = 0
        for (split in separate.findAll(masked(text))) {
            clauses += text.substring(start, split.range.first).trim()
            start = split.range.last + 1
        }
        clauses += text.substring(start).trim()
        var app = namedApp
        val steps = mutableListOf<GuideStep>()
        fun tap(label: String) = GuideStep(GuideAction.TAP, label)
        fun complete(actions: List<GuideStep> = steps) = finish(
            RecorderRequest(requireNotNull(app), emptyList(), true, "plan", steps = actions.toList())
                .checkedPlan().checkInstructions(text), actions.lastIndex
        )
        for ((index, part) in clauses.withIndex()) {
            if (part.isEmpty()) continue
            val clause = part.replaceFirst(Regex("""(?i)^(?:then |and )"""), "")
            if (index == 0 && feeds.matches(clause)) {
                val shorts = clause.contains("shorts", true)
                app = if (shorts) "YouTube" else "Instagram"
                steps += tap(if (shorts) "Shorts" else "Reels")
                continue
            }
            val name = Regex.escape(app ?: return null)
            val cmd = clause.replaceFirst(Regex("""(?i)^(?:open|launch|in|on) (?:the )?$name(?: app)?(?:\s+|$)"""), "")
                .replace(Regex("""(?i)\s+(?:in|on) (?:the )?$name(?: app)?$"""), "").trim()
            if (cmd.isEmpty() && index == 0) {
                if (clauses.size == 1 && Regex("""(?i)^(?:open|launch) """).containsMatchIn(clause))
                    return complete(listOf(GuideStep(GuideAction.OPEN_APP, app)))
                continue
            }
            if (index == clauses.lastIndex && Regex("""(?i)(?:tap|click|press)(?: (?:it|that|this|there))?""").matches(cmd)) {
                throw OpeningQuestion("Which control should I tap in $app? Enter its label.") {
                    complete(steps + tap(it))
                }
            }
            val feed = steps.lastOrNull()?.value?.lowercase() in setOf("shorts", "reels")
            val gesture = direction.matchEntire(cmd)
            val label = Regex("""(?i)(?:tap|click|press|tapping|clicking|pressing|go to)(?: on)? (?:the )?(.+)""").matchEntire(cmd)
            val control = Regex("""(?i)(?:use|hit|select|find|open|tap|click|press) (?:the )?(.+?) (?:icon|button|tab)""").matchEntire(cmd)
            val literal = Regex("""(?i)(?:type|enter) ["“‘'](.+)["”’']""").matchEntire(cmd)
            val step = when {
                gesture != null -> {
                    val value = gesture.groupValues[1].lowercase().ifEmpty { if (feed) "up" else "" }
                    if (value.isBlank()) {
                        if (index != clauses.lastIndex) return null
                        throw OpeningQuestion("Which way should I swipe in $app? Enter up, down, left or right.") {
                            val reply = it.lowercase().removePrefix("swipe ")
                            require(reply in setOf("up", "down", "left", "right")) { "Enter up, down, left or right." }
                            complete(steps + GuideStep(GuideAction.SWIPE, reply))
                        }
                    }
                    GuideStep(GuideAction.SWIPE, value)
                }
                feed && next.matches(cmd) -> GuideStep(GuideAction.SWIPE, "up")
                control != null -> tap(control.groupValues[1])
                label != null -> tap(label.groupValues[1].trim(' ', '"', '“', '”', '‘', '’', '\''))
                literal != null -> GuideStep(GuideAction.INPUT_TEXT, literal.groupValues[1])
                cmd.equals("read clipboard", true) -> GuideStep(GuideAction.READ_CLIPBOARD)
                cmd.equals("paste", true) || cmd.equals("paste clipboard", true) -> GuideStep(GuideAction.INPUT_CLIPBOARD)
                else -> return null
            }
            steps += step
        }
        if (steps.isEmpty()) return null
        return complete()
    }

    private fun schedule(
        request: RecorderRequest, from: Int, timed: Boolean, period: Int?, requested: Int?
    ): RecorderRequest {
        val steps = request.steps
        require(steps.none { it.action == GuideAction.REPEAT } && steps.drop(from).any { it.action != GuideAction.WAIT }) {
            "What action should I repeat after the wait? Name a control or describe a gesture."
        }
        if (timed && period == null) {
            throw OpeningQuestion("How many seconds should I wait before each action?") {
                val value = it.lowercase().removeSuffix(" seconds").removeSuffix(" second").trim()
                val seconds = numberText(value).toIntOrNull()
                require(seconds != null && seconds in 1..3600) { "Enter a whole number from 1 to 3600." }
                schedule(request, from, true, seconds, requested)
            }
        }
        if (requested == null) {
            val action = if (from == steps.lastIndex) steps[from].description.take(80) else "Repeat from step ${from + 1}"
            val whenText = period?.let { if (it == 1) " every second" else " every $it seconds" }.orEmpty()
            throw OpeningQuestion("$action$whenText. How many times?", repeatCount = true) {
                val limit = requireNotNull(count(it)) { "Enter a positive number or choose Until stopped." }
                schedule(request, from, timed, period, limit)
            }
        }
        val loop = buildList {
            addAll(steps.take(from))
            if (requested != 1) add(GuideStep(GuideAction.REPEAT, amount = requested))
            if (period != null) add(GuideStep(GuideAction.WAIT, amount = period))
            addAll(steps.drop(from))
        }
        return request.copy(steps = loop).checkedPlan()
    }
}

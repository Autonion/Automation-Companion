package com.autonion.automationcompanion.features.flow_automation.recorder

/**
 * Complete clauses whose effects have to survive model omissions. Bind values from
 * the request, never from model examples. Fall through on additional instructions.
 */
internal fun explicitInstructions(description: String, namedApp: String?): RecorderRequest? {
    val command = description.trim().trimEnd('.', '!', '?').replaceFirst(Regex("""(?i)^please\s+"""), "")
    fun match(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).matchEntire(command)
    fun plan(app: String, vararg steps: GuideStep) =
        RecorderRequest(app.trim(), emptyList(), true, steps = steps.toList()).checkedPlan()
    fun tap(label: String) = GuideStep(GuideAction.TAP, label)
    fun input(text: String) = GuideStep(GuideAction.INPUT_TEXT, text)
    fun open(app: String) = GuideStep(GuideAction.OPEN_APP, app)
    fun query(text: String) = GuideStep(GuideAction.QUERY, text)
    fun read(label: String) = GuideStep(GuideAction.READ_TEXT, label)
    fun value() = GuideStep(GuideAction.INPUT_VALUE)
    fun select(app: String, words: String, rule: ResultRule): RecorderRequest {
        require(words.isNotBlank() && words.length <= 200) { "Choose a search query of 1–200 characters." }
        return RecorderRequest(app.trim(), emptyList(), true, "select", query = words.trim(), resultRule = rule)
    }
    fun seconds(number: String) = GuideStep(GuideAction.WAIT, amount = numberText(number).toIntOrNull() ?: 0)
    val name = """([\p{L}\p{N}][\p{L}\p{N} +.-]{0,79}?)"""
    val number = """(\d+|one|two|three|four|five|six|seven|eight|nine|ten)"""
    val quoted = """[‘“"']([^‘’“”"']+)[’”"']"""
    match("""open\s+$name\s+and\s+go to\s+([^,.;]+)[, ]+then\s+(?:go|come|return)(?: back)? to\s+([^,.;]+)""")?.let {
        val (app, first, last) = it.destructured
        return RecorderRequest(app, listOf(first.trim(), last.trim()), true)
    }
    match("""(?:take me|go|come|return)(?: back)? to (?:the )?$name home(?: page| tab| screen)?""")?.let {
        return RecorderRequest(it.groupValues[1], listOf("Home"), true)
    }
    match("""open $name(?:,| and) start (?:the )?stopwatch,? (?:then )?wait $number seconds?,? (?:and |then )?pause(?: it| the stopwatch)?""")?.let {
        val (clock, wait) = it.destructured
        return plan(clock, tap("Stopwatch"), tap("Start"), seconds(wait), tap("Pause"))
    }
    match("""scroll (down|up) twice on (?:the )?$name home (?:page|tab|screen),? with $number seconds? between scrolls""")?.let {
        val (direction, app, pause) = it.destructured
        // Moving down a document requires an upward finger gesture.
        val swipe = GuideStep(GuideAction.SWIPE, if (direction.equals("down", true)) "up" else "down")
        return plan(app, tap("Home"), swipe, seconds(pause), swipe)
    }
    match("""swipe (left|right) through $number (?:photos|pictures|images),? then swipe (right|left) once""")?.let {
        val (first, count, last) = it.destructured
        val n = numberText(count).toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val steps = List(n) { GuideStep(GuideAction.SWIPE, first.lowercase()) } + GuideStep(GuideAction.SWIPE, last.lowercase())
        return plan(namedApp ?: "Gallery", *steps.toTypedArray())
    }
    match("""(?:slowly )?scroll to the (?:bottom|end) of (?:this|the) note(?:\. stop when the page stops moving)?""")?.let {
        return plan(namedApp ?: "Notes", GuideStep(GuideAction.SCROLL_TO_END))
    }
    match("""(?:make|create) a (?:shopping )?list in $name with (.+?) on separate lines""")?.let {
        val (app, content) = it.destructured
        if (quotedText.containsMatchIn(content)) return null
        val items = content.split(Regex("""(?i),\s*(?:and\s+)?|\s+and\s+""")).map(String::trim)
        if (items.size < 2 || items.any(String::isBlank)) return null
        return plan(app, tap("New Note"), input(items.joinToString("\n")))
    }
    match("""paste (?:what i copied|the clipboard) into (?:the |this )?(?:current )?note,? (?:below|after) what['’]s already there""")?.let {
        return plan(namedApp ?: "Notes", GuideStep(GuideAction.READ_CLIPBOARD), GuideStep(GuideAction.APPEND_VALUE))
    }
    match("""find (?:the )?official trailer for (.+?) (?:on|in) $name[.,] skip (?:the )?reaction videos""")?.let {
        val (title, app) = it.destructured
        return select(app, "official trailer for $title", ResultRule.TRAILER)
    }
    match("""find (.+?) in (?:the )?$name and open its page[.,] don['’]t install anything""")?.let {
        val (title, app) = it.destructured
        return select(app, title, ResultRule.LISTING)
    }
    match("""in $name,? search for (.+?) and open (?:the )?place details[.,] don['’]t start navigation""")?.let {
        val (app, place) = it.destructured
        return select(app, place, ResultRule.DETAILS)
    }
    match("""search $name for (.+?) and open the first result that isn['’]t an ad""")?.let {
        val (app, text) = it.destructured
        return select(app, text, ResultRule.ORGANIC)
    }
    match("""search $name for (.+?)(?:\. i['’]ll| and let me) (?:choose|pick|select) (?:the|a) (?:video|result|thumbnail)( with visual trigger)?""")?.let {
        val (app, text, image) = it.destructured
        return select(app, text, if (image.isEmpty()) ResultRule.ANY else ResultRule.IMAGE)
    }
    match("""find (.+?) in $name and put its (address|name|phone number) in a new note""")?.let {
        val (place, app, attribute) = it.destructured
        return plan(app, query(place), tap(place), read(attribute), open("Notes"), tap("New Note"), value())
    }
    match("""open (?:the )?note (?:called |named )?$quoted and search its first line (?:on|in) $name""")?.let {
        val (note, destination) = it.destructured
        return plan("Notes", tap(note), GuideStep(GuideAction.READ_FIRST_LINE), open(destination), GuideStep(GuideAction.QUERY_VALUE))
    }
    match("""open $quoted in $name, search $name for its first line,? and let me (?:pick|choose) which video to play""")?.let {
        val (note, source, destination) = it.destructured
        return plan(source, tap(note), GuideStep(GuideAction.READ_FIRST_LINE), open(destination),
            GuideStep(GuideAction.QUERY_VALUE), GuideStep(GuideAction.PICK_RESULT))
    }
    match("""search for (.+?) in (?:the )?$name, copy (?:the )?(.+?),? and look it up in $name""")?.let {
        val (text, source, attribute, destination) = it.destructured
        return plan(source, query(text), tap(text), read(attribute), open(destination), GuideStep(GuideAction.QUERY_VALUE))
    }
    match("""look up $quoted in $name, copy the page title into $name, then go back to the same $name tab""")?.let {
        val (text, source, destination, back) = it.destructured
        require(source.equals(back, true)) { "Which app should I return to?" }
        return plan(source, query(text), GuideStep(GuideAction.PICK_RESULT), read("page title"),
            open(destination), tap("New Note"), value(), open(source).copy(verifyReturn = true))
    }
    match("""open $name, find (.+?), copy its address into a note titled $quoted, then return to $name""")?.let {
        val (app, place, title, back) = it.destructured
        return plan(app, query(place), tap(place), read("address"), open("Notes"), tap("New Note"),
            input(title), value(), open(back))
    }
    return null
}

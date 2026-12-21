package com.autonion.automationcompanion.features.flow_automation.recorder

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** A short answer belongs to the current question. It is never submitted as a new command. */
internal class OpeningQuestion(
    val question: String,
    val repeatCount: Boolean = false,
    private val resolve: (String) -> RecorderRequest
) : IllegalArgumentException(question) {
    fun answer(text: String): RecorderRequest {
        val value = text.trim()
        require(value.length in 1..160) { "Enter an answer of 1–160 characters." }
        val request = resolve(value)
        require((request.query?.length ?: 0) <= 200) { "Shorten the search to 200 characters." }
        return request
    }
}

/** Resolve high-confidence requests before inference. Keep uncertain choices with the user. */
internal object RecorderOpenings {
    private val reminder = Regex("""(?i)(?:please )?(?:can you |could you )?remind me (?:to |about )?(.+?) in (\d+|[a-z]+)(?: (seconds?|minutes?|hours?|days?))?""")
    private val timeUnit = Regex("""(?i)(second|minute|hour|day)s?(?:[, ]+(?:(?:in|using|with|on) )?(.+))?""")
    private val history = Regex("""\b(?:what (?:i|we) (?:last )?(?:listened to|played|watched)|(?:the |that )?(?:song|track|video|playlist|one) (?:i|we) (?:played|watched|listened to)|(?:my |our )?last (?:song|track|video|playlist))\b""")
    // The app at the start owns this search, even if the query mentions a second installed app.
    private val appSearch = Regex(
        """(?i)(?:please )?(?:(?:in|on) )?(gmail|(?:google )?maps),? (?:find|search(?: for)?|look up|show me) (.+)""")
    private val directionsOff = Regex("""(?i)[, ]+(?:no directions|without (?:directions|navigating)|don['’]t (?:navigate|start navigation))$""")
    private val extraStep = Regex(
        """(?i)[,;!]|[.]\s+|\b(?:and|then|after|before|if|unless|otherwise|clipboard|copy|paste|send|open|read|delete|download|select|tap|choose|navigate|directions|play|reply|forward|mark|archive)\b""")
    private val excludeAds = Regex(
        """[, ]+(?:and |but )?(?:(?:leave out|skip|avoid|exclude|ignore|without) (?:the )?|no )(?:ads?|advertisements?|sponsored(?: stuff| results| links| items| listings| products)?)(?: please)?$""")

    fun review(description: String, namedApp: String?, today: LocalDate = LocalDate.now()): RecorderRequest? {
        val raw = description.trim().trimEnd('.', '!', '?')
        val text = raw.replace(quotedText, " literal ").lowercase().replace('’', '\'')
            .replace(Regex("""\s+"""), " ").removePrefix("please ")
        fun match(pattern: String) = Regex(pattern).matchEntire(text)
        fun has(pattern: String) = Regex("""\b(?:$pattern)\b""").containsMatchIn(text)
        fun ask(question: String, resolve: (String) -> RecorderRequest): Nothing =
            throw OpeningQuestion(question, resolve = resolve)
        fun open(app: String, vararg labels: String, note: String = "") =
            RecorderRequest(app, labels.toList(), true, reviewNote = note)
        fun search(app: String, words: String, intent: String = "search", rule: ResultRule = ResultRule.ANY, note: String = "") =
            RecorderRequest(app, emptyList(), true, intent, query = words, resultRule = rule, reviewNote = note)
        // Never interpret a quoted message, note or search term as a command.
        if (has("literal")) return null
        val clock = namedApp ?: "Clock"
        val maps = namedApp ?: "Maps"

        if (has("downloads?|files?|photos?|pictures?|videos?|screenshots?") &&
            has("clean ?up|tidy(?: up)?|delete|remove|purge|erase|clear|free up space") &&
            !has("search for|look up|type|message|write|send") && !has("tap|click|press")) {
            val folder = if (has("downloads?")) arrayOf("Downloads") else emptyArray()
            ask("Which files should count, and how old should they be? I’ll open the location for review first.") { scope ->
                require(!Regex("""(?i)^(?:yes|ok|sure|them|it)$""").matches(scope)) { "Describe the files to review." }
                val app = namedApp ?: if (folder.isEmpty() && has("photos?|pictures?|videos?|screenshots?")) "Gallery" else "Files"
                val selection = if (has("screenshots?") && !scope.contains("screenshot", ignoreCase = true))
                    "screenshots ($scope)" else scope
                open(app, *folder, note = "Review $selection manually. This only opens the location. No files will be selected or removed.")
            }
        }
        if (has("stopwatch") && !has("wait|pause|reset|repeat|lap|then") &&
            (has("ready|prepare|show|open|bring up|idle|leave it stopped") && !has("start|run") || text.hasProhibition("start")))
            return open(clock, "Stopwatch", note = "Leave the stopwatch stopped.")
        match("""(?:open clock[, ]+)?(?:set|start|make) (?:a |the )?timer (?:for )?(\d+|[a-z]+)(?: in clock)?""")?.let {
            val duration = numberText(it.groupValues[1]).toIntOrNull() ?: return@let
            require(duration > 0) { "How long should the timer run?" }
            ask("Do you mean $duration seconds, minutes or hours?") { unit ->
                val normalized = unit.lowercase().removePrefix("$duration ").removeSuffix("s")
                require(normalized in setOf("second", "minute", "hour")) { "Choose seconds, minutes or hours." }
                val unitName = if (duration == 1) normalized else normalized + "s"
                open(clock, "Timer", note = "Set $duration $unitName manually after opening Timer. Start is not included.")
            }
        }
        reminder.matchEntire(raw.replace(Regex("""\s+"""), " "))?.let { match ->
            val (subject, number, unit) = match.destructured
            val amount = numberText(number).toIntOrNull() ?: return@let
            require(amount > 0) { "How long from now should the reminder be?" }
            fun withUnit(value: String): RecorderRequest {
                val parts = timeUnit.matchEntire(value.removePrefix("$amount ").trim())
                    ?: error("Enter seconds, minutes, hours or days.")
                val duration = "$amount " + parts.groupValues[1].lowercase() + if (amount == 1) "" else "s"
                fun reviewIn(app: String): RecorderRequest {
                    require(!app.equals("yes", true) && !app.equals("no", true)) { "Enter the reminder app name." }
                    return open(app, note = "Set “$subject” for $duration from now manually. This flow only opens $app.")
                }
                val app = parts.groupValues[2].trim()
                if (app.isNotEmpty()) return reviewIn(app)
                ask("Which app should I open for “$subject” in $duration?", ::reviewIn)
            }
            if (unit.isNotEmpty()) return withUnit(unit)
            ask("Remind you to $subject in $amount seconds, minutes, hours or days?", ::withUnit)
        }
        if (has("calendar") && has("next (?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)")) {
            Regex("""next (\w+day) at (1[0-2]|[1-9])(:[0-5]\d)?$""").find(text)?.let {
                val day = DayOfWeek.values().firstOrNull { day -> day.name.equals(it.groupValues[1], true) } ?: return@let
                val date = today.with(TemporalAdjusters.next(day))
                val time = it.groupValues[2] + it.groupValues[3]
                ask("Is that $time AM or PM on $date?") { answer ->
                    val period = answer.uppercase().removePrefix(time).trim()
                    require(period == "AM" || period == "PM") { "Enter AM or PM." }
                    open(namedApp ?: "Calendar", note = "Review $date at $time $period. This opens Calendar only. Choose the event fields manually.")
                }
            }
        }
        if (match("""(?:open|show)(?: me)? (?:my |the )?notes""") != null)
            ask("Which notes app should I open?") { open(it) }
        if (match("""(?:(?:google )?maps[, ]+)?(?:take me|navigate|directions) (?:to )?home(?: in (?:google )?maps)?""") != null)
            ask("Which destination should I look up? You can enter a public place instead of an address.") {
                search(maps, it, "select", ResultRule.DETAILS)
            }
        match("""(?:google )?maps[, ]+(?:find |search for )?(.+ near .+ (?:road|rd|street|st))""")?.let { place ->
            ask("Which city should I use for ${place.groupValues[1]}?") { search(maps, "${place.groupValues[1]}, $it") }
        }
        appSearch.matchEntire(raw.replace(Regex("""\s+"""), " "))?.let { request ->
            val mail = request.groupValues[1].equals("gmail", ignoreCase = true)
            val words = request.groupValues[2]
            val terms = (if (mail) words else words.replace(directionsOff, "")).trim()
            if (terms.isNotEmpty() && !extraStep.containsMatchIn(terms) && !terms.equals("home", true)) {
                val query = terms.replaceFirst(Regex("""(?i)^(?:the|a|an) """), "")
                require(query.length in 1..200) { "Choose a search query of 1–200 characters." }
                return search(if (mail) "Gmail" else "Maps", query,
                    note = if (mail) "Stop at the search results without opening a message."
                        else "Show the results without starting directions.")
            }
        }
        if (match("""(?:open )?(?:insta|instagram)[, ]+(?:(?:open|go to) )?reels(?: (?:please|pls))?(?:[, ]+(?:no scrolling|don't scroll))?""") != null)
            return open("Instagram", "Reels")
        if (has("play store") && has("just (?:(?:want to|wanna) )?check|only (?:check|look)|orange cone") && !has("install|copy|then")) {
            ask("Which app listing should I find?" + if (has("orange cone")) " Did you mean VLC?" else "") {
                val title = if (has("orange cone") && it.lowercase() in setOf("yes","yeah","ok")) "VLC" else it
                require(!title.equals("no", true)) { "Enter the app name." }
                search(namedApp ?: "Play Store", title, "select", ResultRule.LISTING)
            }
        }
        match("""(?:whatsapp|chatsmock|telegram|messenger)[, ]+(.+)""")?.takeIf {
            !has("send|type|message|text|open|go to|then|tap|swipe|read|copy|paste")
        }?.let {
            val app = namedApp ?: raw.substringBefore(' ')
            val body = raw.substringAfter(' ').trim()
            if (has("save this|save it|save that")) ask("What text should I save as an unsent draft? You can choose the chat next.") { value ->
                RecorderRequest(app, emptyList(), true, "message", messageText = value)
            }
            if (' ' in body) ask("Which chat do you mean by “${body.substringBefore(' ')}”? I’ll keep this as a draft.") { who ->
                RecorderRequest(app, emptyList(), true, "message", messageText = body.substringAfter(' '), draftRecipient = who)
            }
        }
        match("""(?:yt|youtube) (?:pe|lo) (.+) (?:chala do|pettu)""")?.let {
            return search("YouTube", it.groupValues[1], "play")
        }
        match("""(?:youtub|yotube|youtbe) (.+?)(?: pls| plz| please)?""")?.let {
            val suggestion = it.groupValues[1].replace(Regex("""\bpeice\b"""), "piece")
            ask("Did you mean YouTube and “$suggestion”? Say yes or enter the corrected search.") { value ->
                require(!value.equals("no", true)) { "Enter the words to search for, or edit the app above." }
                search("YouTube", if (value.equals("yes", true)) suggestion else value)
            }
        }
        if (has("play|put on|watch|listen to|find") && history.containsMatchIn(text) && !has("then|send|type|write")) {
            val app = namedApp ?: when {
                has("spotify") -> "Spotify"
                has("youtube|yt") -> "YouTube"
                else -> null
            }
            ask("Which title or playlist did you mean? I can’t see your listening or viewing history.") { title ->
                fun lookup(name: String) = search(name, title, if (has("find") && !has("play|put on|watch")) "search" else "play")
                if (app != null) lookup(app) else ask("Which app should I use for “$title”?", ::lookup)
            }
        }
        if (has("play|put on|watch") && has("that one|the one|last video|yesterday's video") && has("yesterday|last time|earlier"))
            ask("Which video or song did you mean? Enter a title or search phrase.") { search(namedApp ?: "YouTube", it, "play") }
        match("""(?:can (?:u|you) |could you |please )?put on (.+)""")?.takeIf { namedApp == null && !has("on youtube|spotify|then|literal") }?.let {
            val title = raw.takeLast(it.groupValues[1].length)
            ask("Which app and version of “$title” should I use? For example, YouTube, the song.") { answer ->
                val app = answer.substringBefore(',').substringBefore(" for ").trim()
                val version = answer.substringAfter(',', answer.substringAfter(" for ", "")).trim().removePrefix("the ")
                require(app.isNotBlank() && version.isNotBlank()) { "Include an app and a version, such as Spotify, song." }
                search(app, "$title $version", "play")
            }
        }
        if (has("usual|my regular|my usual") && has("spotify|playlist|music|play"))
            ask("Which playlist or song should I look up?") { search(namedApp ?: "Spotify", it, "play") }
        match("""(?:find|search for) (.+?) on spotify[, ]+(?:actually )?(?:just )?(?:show|list) (?:the |their )?albums""")?.let {
            return search("Spotify", it.groupValues[1] + " albums", note = "Review the album results without playing anything.")
        }
        if (has("swiggy|zomato") && has("usual|again|reorder"))
            ask("Which restaurant and dish should I look for?") { search(namedApp ?: "Swiggy", it, note = "Stop at the listings.") }
        if (has("swiggy|zomato") && has("veg|vegetarian") && has("around|under|budget"))
            ask("Which area or cuisine should I use?") { search(namedApp ?: "Swiggy",
                text.removePrefix("swiggy ").removePrefix("zomato ").removePrefix("something ") + " " + it,
                note = "Review the vegetarian options and price before choosing.") }
        if (has("charger") && has("my phone|my mobile") && !has("usb|lightning|type c"))
            ask("Which phone or connector and price limit should I use?") { search(namedApp ?: "Amazon", "charger $it") }
        if (has("amazon|chrome") && !has("then|buy|order|add to cart|tap|click|message|send|write|type") &&
            excludeAds.containsMatchIn(text)) {
            val app = if (has("chrome")) "Chrome" else "Amazon"
            val query = text.replace(excludeAds, "")
                .replaceFirst(Regex("""^(?:(?:on |in )?(?:amazon|chrome)[, ]+)?(?:find |search for |look up )?(?:an? )?"""), "")
                .replace(Regex("""\s+(?:on|in|using) (?:amazon|chrome)\b"""), "").trim()
            require(query.isNotEmpty()) { "What should I search for without ads?" }
            return search(namedApp ?: app, query, "select", ResultRule.ORGANIC,
                "Check the price and other limits on the results page.")
        }
        return null
    }
}

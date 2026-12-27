package com.autonion.automationcompanion.features.omni_chatbot.companion

/**
 * Maps natural-language user queries to known feature IDs.
 *
 * When the user asks something like "how do I use the flow builder?",
 * this class extracts a feature ID (e.g. "flow_builder") so the
 * companion can start the corresponding walkthrough.
 */
object FeatureMatcher {
    // The help index, generated answer and walkthrough must agree on the product name.
    // Keep these aliases specific. "Recording" by itself is ambiguous.
    private val assistedRecording = Regex(
        """(?i)\b(?:(?:assistant|assistance|assisted|ai[- ]assisted|trace)[\s-]+record(?:ing|er)|record(?:ing)?\s+with\s+(?:the\s+)?(?:assistant|assistance))\b"""
    )

    fun canonicalHelpText(text: String) = assistedRecording.replace(text, "Record with assistance")

    private val helpPrefix = Regex(
        """^(?:please )?(?:(?:can|could|would) you )?(?:(?:show|tell|help) me |explain )?(?:how (?:do i |can i |to )|where (?:do|can) i )?"""
    )
    private val wifi = Regex("""\bwi[\s-]?fi\b""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    // Remove conversational framing only for full FAQ alias matches. Keep any qualifiers
    // (e.g. "without a model") so a general how-to cannot swallow a specific question.
    internal fun helpKey(text: String): String {
        val words = canonicalHelpText(text).lowercase().replace(separators, " ").trim()
        // "Record with Trace" is also the visible button. Preserve it in instructions.
        return words.replace(wifi, "wifi").replace("record with trace", "record with assistance")
            .replaceFirst(helpPrefix, "").removeSuffix(" please")
    }

    private val basicAssistanceQuestion = Regex(
        """(?i)(?:how (?:do i|can i|to) (?:use|start)|how does) (?:the )?record with assistance(?: work)?[.?!]*"""
    )

    fun helpQuestion(text: String): String {
        val question = canonicalHelpText(text)
        return if (basicAssistanceQuestion.matches(question.trim())) "How do I use Record with assistance?" else question
    }

    private val noAnswer = Regex(
        """^(?:sorry |i m sorry |unfortunately )?(?:(?:i |we )(?:don t|do not) have (?:any )?(?:specific )?information\b|(?:i |we )(?:can t|cannot|couldn t|could not) find\b|(?:there is |there s )?no (?:specific |relevant )?(?:information|answer|results?)\b)"""
    )

    internal fun isMissingAnswer(answer: String): Boolean {
        val words = answer.lowercase().replace(separators, " ").trim()
        return noAnswer.containsMatchIn(words) ||
            "i don t have specific information about that in my knowledge base" in words
    }

    fun walkthroughFor(question: String, modelSuggestion: String?): String? {
        if (isExcludedFromWalkthrough(question)) return null
        return matchFeature(question) ?: modelSuggestion?.let { WalkthroughRegistry.getScript(it.lowercase())?.featureId }
    }

    /**
     * Keywords/phrases mapped to feature IDs.
     * The first match wins. Match specific recording requests before the broader Flow Builder name.
     */
    private val featureKeywords: Map<String, List<String>> = mapOf(
        "semantic_automation" to listOf(
            "semantic", "semantic automation", "semantic ai",
            "smart automation", "ai automation", "record with assistance", "record with trace", "assisted recording", "show me on screen", "trace orb"
        ),
        "flow_builder" to listOf(
            "flow builder", "flow automation", "create flow", "node editor",
            "flow editor", "automation flow", "build a flow", "build flow"
        ),
        "gesture_recording" to listOf(
            "gesture", "gesture recording", "record gesture", "gesture playback",
            "gesture replay", "tap recording", "swipe recording", "record actions"
        ),
        "cross_device" to listOf(
            "cross device", "cross-device", "desktop agent", "desktop automation",
            "hardware remote", "remote control", "control my desktop", "send to desktop",
            "connect desktop", "autonion desktop", "cross device sync",
            "cross device automation"
        ),
        "visual_trigger" to listOf(
            "visual trigger", "image trigger", "vision trigger",
            "image match", "template match", "visual automation",
            "image-based trigger", "image checker"
        ),
        "screen_ml" to listOf(
            "ui recognition", "screen ml", "screen context ai", "screen context",
            "screen understanding", "screenml", "screen context al"
        ),
        "system_context" to listOf(
            "system context", "context automation", "battery automation",
            "wifi automation", "location automation", "time of day",
            "app-specific", "app specific automation"
        ),
        "debugger" to listOf(
            "debugger", "debug", "automation logs", "automation debugger",
            "log viewer", "debug logs"
        )
    )

    /**
     * Queries containing these keywords should NEVER trigger a walkthrough,
     * because no walkthrough exists for these topics. This prevents the LLM
     * from hallucinating an unrelated walkthrough tag (e.g. flow_builder)
     * when the user asks about browser extensions or installation.
     */
    private val excludedKeywords = listOf(
        "extension", "browser extension", "autonion extension",
        "install extension", "download extension", "android extension",
        "chrome extension", "kiwi", "lemur"
    )

    /**
     * Phrases that signal a "how-to" / walkthrough intent.
     * If the query contains one of these AND matches a feature, we trigger
     * a walkthrough instead of a plain text answer.
     */
    private val walkthroughTriggers = listOf(
        "how do i use", "how to use", "how does", "how do i",
        "show me", "guide me", "teach me", "walk me through",
        "explain how to", "help me with", "take me to",
        "open", "navigate to", "go to", "show me how",
        "what is", "how can i"
    )

    /**
     * Attempts to match the user query to a feature ID.
     *
     * @return The feature ID (e.g. "flow_builder") if a match is found,
     *         or null if the query doesn't map to any known feature.
     */
    fun matchFeature(query: String): String? {
        val lower = canonicalHelpText(query).lowercase().trim()

        // Exclude topics that have no walkthrough — prevents LLM fallback from
        // hallucinating an unrelated walkthrough tag for these subjects.
        if (excludedKeywords.any { lower.contains(it) }) {
            return null
        }

        for ((featureId, keywords) in featureKeywords) {
            if (keywords.any { lower.contains(it) }) {
                return featureId
            }
        }
        return null
    }

    /**
     * Returns true if the query looks like a walkthrough/how-to request
     * (as opposed to an action command like "turn on wifi").
     */
    fun isWalkthroughQuery(query: String): Boolean {
        val lower = query.lowercase().trim()
        return walkthroughTriggers.any { lower.contains(it) }
    }

    /**
     * Returns true if the query is about a topic that should NEVER show a
     * walkthrough button (e.g. browser extensions, installation guides).
     */
    fun isExcludedFromWalkthrough(query: String): Boolean {
        val lower = query.lowercase().trim()
        return excludedKeywords.any { lower.contains(it) }
    }
}

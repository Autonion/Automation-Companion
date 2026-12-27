package com.autonion.automationcompanion.features.flow_automation.recorder

/** Check actions on controls, keeping quoted messages and search queries separate. */
internal object RecorderScope {
    private val bulk = Regex("""\b(?:select|check|mark|choose|delete|remove|erase|clear|trash|move|clean up) (?:all|everything)\b""")
    private val destructive = Regex("""\b(?:delete|remove|erase|wipe|clear (?:all|data|storage)|empty (?:trash|bin)|move to (?:trash|bin)|clean ?up|free up space|uninstall)\b""")
    private val effects = setOf("start", "start stopwatch", "start timer", "start navigation", "install",
        "submit", "send", "buy", "buy now", "pay", "place order", "publish")
    private val prohibited = Regex("""\b(?:don't|do not|never|without|except|avoid|skip|not|no) (?:ever )?(?:select|check|mark|choose|delet|remov|eras|wip|clear|trash|mov|clean|uninstall|empty|free)\w*""")
    private fun words(s: String) = s.lowercase().replace('’', '\'').replace(Regex("""[^\p{L}\p{N}']+"""), " ").trim()
    fun sensitive(label: String): Boolean {
        val value = words(label)
        return bulk.containsMatchIn(value) || destructive.containsMatchIn(value)
    }

    // The on-screen shortcut is for navigation only. Keep consequential actions on
    // the explicit review button, even when a model gives them a benign hint.
    private val explicitOnly = Regex("""\b(send|submit|confirm|allow|grant|accept|approve|post|share|publish|reply|call|dial|save|pay|buy|purchase|order|subscribe|install|uninstall|remove|delete|clear|erase|transfer|start|stop|sign|log|upload|download|checkout|book|cancel|join|follow|like|dislike|block|report|reset)\b""")
    fun allowsDirectTap(label: String): Boolean =
        label.isNotBlank() && !sensitive(label) && !explicitOnly.containsMatchIn(words(label))

    fun controls(targets: List<String>, steps: List<GuideStep>) =
        targets + steps.filter { it.action == GuideAction.TAP || it.action == GuideAction.IMAGE }.map { it.value }

    fun check(prompt: String, controls: List<String>) {
        val instructions = words(prompt.replace(quotedText, " literal "))
        val namedTaps = quotedText.findAll(prompt).filter { match ->
            Regex("""(?i)\b(?:tap|click|press)(?: on)?\s*$""").containsMatchIn(prompt.take(match.range.first))
        }.mapNotNull { it.literalText()?.let(::words) }.toSet()
        for (label in controls) {
            val name = words(label)
            if (sensitive(name)) {
                require(!prohibited.containsMatchIn(instructions) && !instructions.hasProhibition("tap|click|press") &&
                    (name in namedTaps || Regex("""\b(?:tap|click|press) (?:on )?(?:the )?${Regex.escape(name)}\b""")
                        .containsMatchIn(instructions))) {
                    "I won’t add “$label” automatically. Which items should be affected? Review the selection first, then explicitly name the control to record."
                }
            }
            if (name in effects) {
                val verb = name.substringBefore(' ')
                require(!instructions.hasProhibition("tap|click|press|$verb") &&
                    (name in namedTaps || Regex("""\b$verb\b""").containsMatchIn(instructions))) { "Should I include “$label”? Please request this action explicitly." }
            }
        }
    }

    fun maySuggest(wanted: String, actual: String): Boolean {
        val control = words(actual)
        return when {
            sensitive(actual) -> words(wanted) == control
            control in effects -> Regex("""\b${control.substringBefore(' ')}\b""").containsMatchIn(words(wanted))
            else -> true
        }
    }
}

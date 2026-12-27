package com.autonion.automationcompanion.features.omni_chatbot

private val createFlow = Regex(
    """^(?:please\s+)?(?:create|record|build|make)\s+(?:an?\s+)?(?:automation\s+)?flow\b""",
    RegexOption.IGNORE_CASE
)

/** Commands that can open the editor directly, even with no model installed or connected. */
internal fun recorderCommand(input: String): String? {
    val prompt = input.trim()
    return when {
        prompt.equals("/android", ignoreCase = true) -> ""
        prompt.startsWith("/android ", ignoreCase = true) -> prompt.substringAfter(' ').trim()
        createFlow.containsMatchIn(prompt) -> prompt
        else -> null
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

internal class PrivateRecorderInput : IllegalArgumentException(
    "I kept this request on your phone. Leave out contact and message details, use Show me on screen, or choose a local assistant."
)

/** Extra protection for text users type themselves. Screen data never relies on these heuristics. */
internal object CloudRecorderPrivacy {
    private val addressOrHandle = Regex("""@[\p{L}\p{N}_]""")
    private val phone = Regex("""(?:\p{Nd}[\s\p{Zs}().-]*){6}\p{Nd}""")
    private val communication = Regex(
        """\b(?:send|sms|whatsapp|telegram|messenger|chatsmock|contacts?|recipients?|conversations?|chats?|""" +
            """gmail|e-?mails?|mail (?:from|to|then|and)|inbox|messages?|dms?|call|dial|reply to|forward to)\b""" +
            """|(?:^|\b(?:and|then|please|to)\s+)(?:text|tell)\s+""",
        RegexOption.IGNORE_CASE
    )

    fun checkWords(words: String) {
        val input = java.text.Normalizer.normalize(words, java.text.Normalizer.Form.NFKC)
        if (addressOrHandle.containsMatchIn(input) || phone.containsMatchIn(input) ||
            communication.containsMatchIn(input)) throw PrivateRecorderInput()
    }
}

package com.autonion.automationcompanion.automation.actions.models

/** Preserve the existing semicolon storage format for system slots and desktop rules. */
internal object SmsRecipients {
    private val formatting = Regex("""[\s().\u00a0-]""")
    private val phone = Regex("""\+?[0-9]+""")

    fun number(value: String): String? =
        value.replace(formatting, "").takeIf { phone.matches(it) }

    fun encode(input: String): String? {
        val entries = input.split(';', '\n', ',').filter { it.isNotBlank() }
        if (entries.isEmpty()) return null
        return entries.map { number(it) ?: return null }.distinct().joinToString(";")
    }

    fun append(input: String, selected: String): String {
        val next = number(selected) ?: return input
        if (input.split(';', '\n', ',').any { number(it) == next }) return input
        return listOf(input.trimEnd(' ', ';', ',', '\n'), next).filter { it.isNotBlank() }.joinToString(";")
    }
}

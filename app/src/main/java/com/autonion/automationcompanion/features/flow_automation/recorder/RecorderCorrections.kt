package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import java.security.MessageDigest

/** Remember only an explicitly taught control's structural attributes on this device. */
internal object RecorderCorrections {
    private fun prefs(context: Context, pkg: String) = context.getSharedPreferences("recorder_controls_$pkg", Context.MODE_PRIVATE)
    private fun key(target: String) = MessageDigest.getInstance("SHA-256")
        .digest(target.trim().lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun signature(s: RecordedSelector) = key(listOf(
        s.role, s.resourceId, s.parentId, s.title.takeIf { s.resourceId.isNullOrBlank() }
    ).joinToString("\n"))
    fun remember(context: Context, target: String, selector: RecordedSelector) {
        if (!selector.identifiable) return
        val slot = key(target)
        prefs(context, selector.packageName).edit()
            .putString(slot, signature(selector))
            .putString("$slot.name", key("${selector.role}\n${selector.title}"))
            .putString("$slot.idName", key("${selector.role}\n${selector.resourceId}\n${selector.title}"))
            .apply()
    }
    fun match(context: Context, pkg: String, target: String, controls: List<RecorderControl>): RecorderControl? {
        val prefs = prefs(context, pkg)
        val slot = key(target)
        val saved = prefs.getString(slot, null) ?: return null
        val name = prefs.getString("$slot.name", null)
        val sameApp = controls.filter { it.selector.packageName == pkg }
        if (name == null) return sameApp.singleOrNull { signature(it.selector) == saved }
        val named = sameApp.filter { key("${it.selector.role}\n${it.selector.title}") == name }
        val idName = prefs.getString("$slot.idName", null)
        val sameId = named.filter { key("${it.selector.role}\n${it.selector.resourceId}\n${it.selector.title}") == idName }
        val choices = sameId.ifEmpty { named }
        return choices.singleOrNull() ?: choices.singleOrNull { signature(it.selector) == saved }
    }
    fun has(context: Context, pkg: String) = prefs(context, pkg).all.isNotEmpty()
    fun clear(context: Context, pkg: String) = prefs(context, pkg).edit().clear().apply()
}

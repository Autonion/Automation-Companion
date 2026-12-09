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
        if (selector.identifiable) prefs(context, selector.packageName).edit().putString(key(target), signature(selector)).apply()
    }
    fun match(context: Context, pkg: String, target: String, controls: List<RecorderControl>): RecorderControl? {
        val saved = prefs(context, pkg).getString(key(target), null) ?: return null
        return controls.singleOrNull { signature(it.selector) == saved }
    }
    fun has(context: Context, pkg: String) = prefs(context, pkg).all.isNotEmpty()
    fun clear(context: Context, pkg: String) = prefs(context, pkg).edit().clear().apply()
}

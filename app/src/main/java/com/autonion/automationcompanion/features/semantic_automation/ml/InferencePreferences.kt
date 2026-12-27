package com.autonion.automationcompanion.features.semantic_automation.ml

import android.content.Context
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode

/** The recorder and chat share this selection without starting a legacy automation engine. */
internal class InferencePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("inference_prefs", Context.MODE_PRIVATE)

    var mode: InferenceMode
        get() {
            val value = prefs.getString("mode", null)
            return InferenceMode.entries.firstOrNull { it.name == value } ?: InferenceMode.SERVER_LLM
        }
        set(value) { prefs.edit().putString("mode", value.name).apply() }
}

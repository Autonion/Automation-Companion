package com.autonion.automationcompanion.features.flow_automation.recorder

import android.os.Build

/** Keep the recorder, entry points and replay on the same platform contract. */
internal object AssistedRecording {
    fun supportedOn(api: Int) = api >= Build.VERSION_CODES.R
    fun usesDisplayCapture(api: Int) = api in Build.VERSION_CODES.R until 34
    val supported get() = supportedOn(Build.VERSION.SDK_INT)
    val displayCapture get() = usesDisplayCapture(Build.VERSION.SDK_INT)
}

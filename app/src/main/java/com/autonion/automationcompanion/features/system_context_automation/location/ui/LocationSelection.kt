package com.autonion.automationcompanion.features.system_context_automation.location.ui

import android.net.Uri

internal object LocationSelection {
    const val MAP_HOST = "geo-radius-picker.vercel.app"

    fun valid(lat: String, lng: String): Boolean =
        lat.toDoubleOrNull()?.let { it in -90.0..90.0 } == true &&
            lng.toDoubleOrNull()?.let { it in -180.0..180.0 } == true

    // Coordinates and radius travel only on the return link from the picker.
    fun mapUri(): Uri = Uri.parse("https://$MAP_HOST/")
}

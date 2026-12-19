package com.autonion.automationcompanion.features.system_context_automation.location.ui

import android.net.Uri

internal object LocationSelection {
    const val MAP_HOST = "geo-radius-picker.vercel.app"

    fun valid(lat: String, lng: String): Boolean =
        lat.toDoubleOrNull()?.let { it in -90.0..90.0 } == true &&
            lng.toDoubleOrNull()?.let { it in -180.0..180.0 } == true

    // Send only the reviewed fields. An empty editor opens a map without a position.
    fun mapUri(lat: String, lng: String, radius: Int): Uri {
        val builder = Uri.Builder().scheme("https").authority(MAP_HOST).path("/")
        if (valid(lat, lng)) {
            builder.appendQueryParameter("lat", lat.trim())
            builder.appendQueryParameter("lng", lng.trim())
        }
        return builder.appendQueryParameter("radius", radius.toString()).build()
    }
}

package com.autonion.automationcompanion.features.semantic_automation.ml

import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object OllamaEndpoint {
    fun isAgent(endpoint: String) = endpoint.toHttpUrlOrNull()?.host?.endsWith(".autonion.invalid") == true

    fun allowedManual(endpoint: String, debug: Boolean = false): Boolean {
        val url = endpoint.toHttpUrlOrNull() ?: return false
        return url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
            !isAgent(endpoint) && (url.isHttps || (debug && url.host == "127.0.0.1"))
    }

    // Classify explicit LAN destinations without doing DNS lookups as the user types.
    fun isManualLan(endpoint: String): Boolean {
        if (!allowedManual(endpoint)) return false
        val host = endpoint.toHttpUrlOrNull()?.host?.trimEnd('.') ?: return false
        if (':' in host) {
            val prefix = host.substringBefore(':').toIntOrNull(16) ?: return false
            return prefix in 0xfc00..0xfdff || prefix in 0xfe80..0xfebf
        }
        return DesktopLan.validAddress(host, allowLinkLocal = true) ||
            host.endsWith(".local") || host.endsWith(".home.arpa")
    }

    fun destination(endpoint: String): String {
        val url = endpoint.toHttpUrlOrNull() ?: return "On device"
        if (!isAgent(endpoint)) return url.host + if (url.port == 443) "" else ":${url.port}"
        val peer = AgentTransport.sessions.value.values.firstOrNull { it.url == endpoint }?.device
        val label = peer?.name ?: "Offline Agent"
        return "$label · ${url.host.take(8).uppercase()}"
    }

    fun manualInput(endpoint: String) = endpoint.takeIf { allowedManual(it) }.orEmpty()
}

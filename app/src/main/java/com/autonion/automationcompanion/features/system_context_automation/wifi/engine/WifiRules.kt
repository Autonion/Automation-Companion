package com.autonion.automationcompanion.features.system_context_automation.wifi.engine

import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState
import kotlinx.serialization.json.Json

private val wifiJson = Json { ignoreUnknownKeys = true }

internal fun Slot.wifiRule(): WiFi? = triggerConfigJson?.let {
    try {
        wifiJson.decodeFromString<WiFi>(it)
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal val WiFi.needsNetworkName: Boolean get() = !optionalSsid.isNullOrBlank()

internal data class WifiChange(
    val state: ConnectionState,
    val name: String?,
    val anyWifiChanged: Boolean
) {
    fun matches(rule: WiFi): Boolean = state == rule.connectionState &&
        if (rule.needsNetworkName) name == rule.optionalSsid else anyWifiChanged
}

/** Use the identity of the lost network. The current network may already be its replacement. */
internal class WifiConnections<K> {
    private val active = mutableMapOf<K, String?>()

    private fun name(key: K, read: ((K) -> String?)?): String? =
        read?.invoke(key)?.removeSurrounding("\"")?.takeUnless {
            it.isBlank() || it == "<unknown ssid>" || it == "0x"
        }

    fun refresh(read: ((K) -> String?)?) {
        for (key in active.keys) {
            if (read == null || active[key] == null) active[key] = name(key, read)
        }
    }

    fun update(key: K, connected: Boolean, read: ((K) -> String?)?): WifiChange? {
        if (read == null) refresh(null)
        if (connected == active.containsKey(key)) return null
        return if (connected) {
            val first = active.isEmpty()
            val ssid = name(key, read)
            active[key] = ssid
            WifiChange(ConnectionState.CONNECTED, ssid, first)
        } else {
            val prior = active.remove(key)
            WifiChange(ConnectionState.DISCONNECTED, prior, active.isEmpty())
        }
    }
}

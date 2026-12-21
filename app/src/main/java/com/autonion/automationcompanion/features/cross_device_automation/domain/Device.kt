package com.autonion.automationcompanion.features.cross_device_automation.domain

import java.util.UUID

enum class DeviceRole {
    CONTROLLER,
    WORK_DEVICE,
    MEDIA_DEVICE,
    UNKNOWN
}

enum class DeviceStatus {
    ONLINE,
    // Only an existing authenticated session may outlive an expired mDNS record.
    UNADVERTISED,
    OFFLINE,
    UNKNOWN
}

enum class ConnectionState { DISCONNECTED, CONNECTING, AUTHENTICATING, PAIRING, CONNECTED, RECONNECTING }

data class Device(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val role: DeviceRole = DeviceRole.UNKNOWN,
    val ipAddress: String,
    val port: Int,
    val status: DeviceStatus = DeviceStatus.UNKNOWN,
    val lastSeen: Long = System.currentTimeMillis(),
    val capabilities: List<String> = emptyList(),
    val isSelected: Boolean = false,
    val isServiceOnly: Boolean = false,
    val agentId: String? = null,
    val tlsFingerprint: String? = null,
    val isPaired: Boolean = false,
    val isPairingRequired: Boolean = false,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val manualAddress: Boolean = false,
    // Available only from a current system discovery callback. Never persist this grant.
    @Transient val discoveredNetwork: android.net.Network? = null
) {
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
}

package com.autonion.automationcompanion.features.cross_device_automation.data

import android.util.Log
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceRepository
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class InMemoryDeviceRepository : DeviceRepository {
    private val _devices = MutableStateFlow<List<Device>>(emptyList())

    override fun getAllDevices(): Flow<List<Device>> = _devices.asStateFlow()

    override fun getSelectedDevices(): Flow<List<Device>> =
        _devices.map { list -> list.filter { it.isSelected } }

    override suspend fun getDeviceById(id: String): Device? {
        return _devices.value.find { it.id == id }
    }

    private fun Device.modeForDiscovery(existing: Device): Boolean =
        if (existing.isConnected && existing.ipAddress == ipAddress && existing.port == port &&
            existing.tlsFingerprint == tlsFingerprint) existing.isServiceOnly else isServiceOnly

    override suspend fun addOrUpdateDevice(device: Device) {
        _devices.update { currentList ->
            val existingIndex = currentList.indexOfFirst { it.id == device.id ||
                (device.agentId != null && it.agentId == device.agentId) }
            if (existingIndex >= 0) {
                val existing = currentList[existingIndex]
                val mutableList = currentList.toMutableList()
                // Keep selection and pairing, but take the whole new endpoint (role, port and
                // certificate) together when the Windows helper hands off to the signed-in Agent.
                mutableList[existingIndex] = device.copy(
                    id = existing.id,
                    connectionState = existing.connectionState,
                    isServiceOnly = device.modeForDiscovery(existing),
                    role = existing.role,
                    isSelected = existing.isSelected,
                    agentId = device.agentId ?: existing.agentId,
                    isPaired = existing.isPaired,
                    isPairingRequired = existing.isPairingRequired
                )
                mutableList
            } else {
                // Deduplicate by IP:port — same network address but different id
                val ipPortIndex = currentList.indexOfFirst {
                    it.ipAddress == device.ipAddress && it.port == device.port && it.ipAddress.isNotEmpty() &&
                        (it.agentId == null || it.agentId == device.agentId)
                }
                if (ipPortIndex >= 0) {
                    val existing = currentList[ipPortIndex]
                    val mutableList = currentList.toMutableList()
                    Log.d("InMemoryDeviceRepo", "Merging device by IP:port (old id=${existing.id}, new id=${device.id})")
                    mutableList[ipPortIndex] = device.copy(
                        id = existing.id,
                        connectionState = existing.connectionState,
                        isServiceOnly = device.modeForDiscovery(existing),
                        role = existing.role,
                        isSelected = existing.isSelected,
                        agentId = device.agentId ?: existing.agentId,
                        isPaired = existing.isPaired,
                        isPairingRequired = existing.isPairingRequired
                    )
                    mutableList
                } else {
                    // Auto-select if this is the first and only device
                    val updatedDevice = if (currentList.isEmpty()) {
                        device.copy(isSelected = true)
                    } else {
                        device
                    }
                    currentList + updatedDevice
                }
            }
        }
    }

    override suspend fun updateDevice(device: Device) {
        _devices.update { currentList ->
            currentList.map { if (it.id == device.id) device else it }
        }
    }

    override suspend fun mutateDevice(id: String, transform: (Device) -> Device) {
        _devices.update { devices -> devices.map { if (it.id == id) transform(it) else it } }
    }

    override suspend fun removeDevice(id: String) {
        _devices.update { currentList ->
            currentList.filterNot { it.id == id }
        }
    }

    override suspend fun toggleDeviceSelection(id: String) {
        _devices.update { currentList ->
            currentList.map { device ->
                if (device.id == id) {
                    device.copy(isSelected = !device.isSelected)
                } else {
                    device
                }
            }
        }
    }

    override suspend fun deselectAllDevices() {
        _devices.update { currentList ->
            currentList.map { it.copy(isSelected = false) }
        }
    }

    override suspend fun markAllDevicesOffline() {
        _devices.update { currentList ->
            currentList.map { it.copy(status = DeviceStatus.OFFLINE, discoveredNetwork = null) }
        }
    }

    override suspend fun clearAllDevices() {
        _devices.value = emptyList()
    }
}

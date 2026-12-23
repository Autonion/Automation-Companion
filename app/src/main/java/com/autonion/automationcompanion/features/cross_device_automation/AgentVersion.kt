package com.autonion.automationcompanion.features.cross_device_automation

import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager.Companion.MIN_REQUIRED_AGENT_VERSION
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager.Companion.compareVersions

/** Compatibility comes from the binaries. Pages can only recommend a newer stable release. */
internal class AgentVersion(val installed: String?, minimumAndroid: String?, ours: String) {
    val warning = when {
        installed == null || compareVersions(installed, MIN_REQUIRED_AGENT_VERSION) < 0 ->
            "Update Autonion Agent to $MIN_REQUIRED_AGENT_VERSION or later for full compatibility."
        minimumAndroid != null && compareVersions(ours, minimumAndroid) < 0 ->
            "Agent $installed requires Autonion $minimumAndroid or later. This phone has $ours."
        else -> null
    }

    fun available(latest: String?, dismissed: String?): Boolean =
        warning == null && installed != null && latest != null && latest != dismissed &&
            compareVersions(latest, installed) > 0
}

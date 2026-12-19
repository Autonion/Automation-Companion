package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import org.junit.Assert.*
import org.junit.Test

class RecorderConsentTest {
    private val first = RecorderModel(InferenceMode.CLOUD_API, "demo", "https://test.example")
    private val second = first.copy(endpoint = "https://other.example")

    @Test fun cancellingOrChangingDestinationNeverReusesAnApproval() {
        val gate = RecorderConsent()
        var calls = 0
        gate.request(false, first) { calls++ }
        val cancelled = requireNotNull(gate.pending)
        gate.decline()
        gate.allow(cancelled) { fail() }
        assertEquals(0, calls)
        gate.request(false, first) { calls++ }
        val accepted = requireNotNull(gate.pending)
        gate.allow(accepted) { fail() }
        gate.allow(accepted) { fail() }
        assertEquals(1, calls)
        gate.request(false, first) { calls++ }
        assertEquals(2, calls)
        gate.request(false, second) { calls++ }
        assertEquals(second, gate.pending?.remote)
        gate.decline()
        assertEquals(2, calls)
    }

    @Test fun disconnectedServiceOpensSettingsWithoutPerformingAnAction() {
        val gate = RecorderConsent()
        var settings = 0
        gate.request(true, first) { fail("Recording started without access") }
        val access = requireNotNull(gate.pending)
        assertTrue(access.accessibility)
        gate.allow(access) { settings++ }
        assertNull(gate.pending)
        assertEquals(1, settings)
    }
}

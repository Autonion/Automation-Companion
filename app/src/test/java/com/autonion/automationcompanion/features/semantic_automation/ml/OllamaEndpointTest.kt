package com.autonion.automationcompanion.features.semantic_automation.ml

import org.junit.Assert.*
import org.junit.Test

class OllamaEndpointTest {
    @Test fun directLanPermissionIsLimitedToStandaloneLocalServers() {
        listOf("https://192.168.1.2:8443", "https://10.1.1.1", "https://172.28.1.2/ollama",
            "https://169.254.2.2", "https://[fd11::a]", "https://[fe80::1]",
            "https://pc.local.", "https://llm.home.arpa").forEach { assertTrue(it, OllamaEndpoint.isManualLan(it)) }
        listOf("https://127.0.0.1", "https://[::1]", "https://localhost", "https://1.1.1.1",
            "https://[2001:db8::1]", "https://server.example", "https://agent.autonion.invalid/ollama",
            "https://pc.local.example", "https://169.254.example", "http://10.0.0.1", "invalid")
            .forEach { assertFalse(it, OllamaEndpoint.isManualLan(it)) }
    }

    @Test fun manualServersRequireHttpsAndNoCredentials() {
        assertTrue(OllamaEndpoint.allowedManual("https://my.host:443/ollama"))
        listOf("http://10.0.0.1:11434", "http://127.0.0.1:11434", "https://user:secret@my.host",
            "https://my.host/?token=abc", "https://my.host/#foo", "https://x.autonion.invalid/ollama",
            "file:///abc").forEach { assertFalse(it, OllamaEndpoint.allowedManual(it)) }
        assertTrue(OllamaEndpoint.allowedManual("http://127.0.0.1:11434", true))
        assertFalse(OllamaEndpoint.allowedManual("http://192.168.1.100:11434", true))
    }
}

package com.autonion.automationcompanion.features.semantic_automation.security

import org.junit.Assert.*
import org.junit.Test

class CloudTransportTest {
    @Test fun releaseOnlyAcceptsHttps() {
        assertTrue(CloudTransport.allowed("https://api.example.com/v1/chat/completions", false))
        for (endpoint in listOf(
            "http://api.example.com", "http://127.0.0.1:1234", "http://192.168.1.2:8080",
            "https://user:secret@example.com", "https://example.com/#fragment", "file:///tmp/test", ""
        )) assertFalse(endpoint, CloudTransport.allowed(endpoint, false))
    }

    @Test fun debugExceptionIsLimitedToTheTestLoopback() {
        assertTrue(CloudTransport.allowed("http://127.0.0.1:11434/v1/chat/completions", true))
        assertFalse(CloudTransport.allowed("http://127.0.0.1.example.com", true))
        assertFalse(CloudTransport.allowed("http://127.0.0.1@other.example", true))
        assertFalse(CloudTransport.allowed("http://10.0.2.2:11434", true))
    }
}

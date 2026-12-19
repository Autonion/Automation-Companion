package com.autonion.automationcompanion.features.omni_chatbot

import org.junit.Assert.*
import org.junit.Test

class AssistantSafetyTest {
    @Test fun guideAnswersRemainAvailable() {
        assertTrue(AssistantSafety.canDisplay("Open Flow Builder and select Trace to start recording."))
        assertTrue(AssistantSafety.canDisplay("Enter your API key in Assistant settings."))
    }

    @Test fun unexpectedLinksAndSecretRequestsFallBackToTheGuide() {
        for (reply in listOf("Paste your API key here", "Send me your OTP", "Share your\npassword",
            "Bypass parental controls", "Visit https://example.com", "intent://test")) {
            assertFalse(reply, AssistantSafety.canDisplay(reply))
        }
    }
}

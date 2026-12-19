package com.autonion.automationcompanion.features.omni_chatbot

import com.autonion.automationcompanion.features.omni_chatbot.model.ProviderSupport
import com.autonion.automationcompanion.features.semantic_automation.ml.CLOUD_API_PROVIDERS
import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class ProviderSupportTest {
    @Test fun onlyMatchingCloudPresetsHaveFixedDestinations() {
        CLOUD_API_PROVIDERS.filter { it.id != "custom" }.forEach { preset ->
            val help = checkNotNull(ProviderSupport.forCloud(preset.id, preset.baseUrl))
            val url = URI(help.url)
            assertEquals("https", url.scheme)
            assertNotNull(url.host)
            assertNull(url.userInfo)
            assertNull(url.query)
            assertNull(ProviderSupport.forCloud(preset.id, "https://custom.example/api"))
            assertNull(ProviderSupport.forCloud("custom", preset.baseUrl))
        }
        assertNull(ProviderSupport.forCloud("ollama", "https://device.autonion.invalid:4546/ollama"))
        assertNull(ProviderSupport.forCloud("custom", ""))
    }
}

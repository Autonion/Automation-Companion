package com.autonion.automationcompanion.features.omni_chatbot.model

import com.autonion.automationcompanion.features.semantic_automation.ml.CLOUD_API_PROVIDERS

/** Fixed external destinations for known cloud APIs. No prompts, answers or keys in the link. */
enum class ProviderSupport(val id: String, val label: String, val url: String) {
    OPENAI("openai", "OpenAI support", "https://help.openai.com/en/articles/6614161-how-can-i-contact-support"),
    GEMINI("gemini", "Google AI Studio feedback", "https://aistudio.google.com/"),
    GROQ("groq", "Contact Groq", "https://groq.com/contact"),
    DEEPSEEK("deepseek", "DeepSeek platform", "https://platform.deepseek.com/"),
    MISTRAL("mistral", "Mistral support", "https://help.mistral.ai/"),
    TOGETHER("together", "Together AI support", "https://support.together.ai/"),
    OPENROUTER("openrouter", "OpenRouter support", "https://openrouter.ai/support"),
    OLLAMA_CLOUD("ollama", "Ollama Cloud support", "https://ollama.com/support");

    companion object {
        fun forCloud(providerId: String, endpoint: String): ProviderSupport? {
            if (CLOUD_API_PROVIDERS.none { it.id == providerId && it.baseUrl == endpoint }) return null
            return entries.firstOrNull { it.id == providerId }
        }
    }
}

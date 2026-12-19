package com.autonion.automationcompanion.features.semantic_automation.ml

import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionIntent
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionType
import com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import com.autonion.automationcompanion.features.semantic_automation.security.CloudTransport
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Known cloud API providers with pre-configured endpoints.
 * All use the OpenAI-compatible /v1/chat/completions format.
 */
data class CloudApiProvider(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val description: String
)

val CLOUD_API_PROVIDERS = listOf(
    CloudApiProvider(
        id = "openai",
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1-nano", "o4-mini"),
        description = "Most popular. GPT-4o-mini is fast & cheap."
    ),
    CloudApiProvider(
        id = "gemini",
        displayName = "Google Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        defaultModel = "gemini-2.0-flash",
        suggestedModels = listOf("gemini-2.0-flash", "gemini-2.5-flash-preview-04-17", "gemini-2.5-pro-preview-03-25"),
        description = "Google's Gemini via OpenAI-compatible endpoint."
    ),
    CloudApiProvider(
        id = "groq",
        displayName = "Groq",
        baseUrl = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile",
        suggestedModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "gemma2-9b-it", "mixtral-8x7b-32768"),
        description = "Ultra-fast inference. Free tier available."
    ),
    CloudApiProvider(
        id = "deepseek",
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com/chat/completions",
        defaultModel = "deepseek-chat",
        suggestedModels = listOf("deepseek-chat", "deepseek-reasoner"),
        description = "High-quality reasoning at very low cost."
    ),
    CloudApiProvider(
        id = "mistral",
        displayName = "Mistral AI",
        baseUrl = "https://api.mistral.ai/v1/chat/completions",
        defaultModel = "mistral-small-latest",
        suggestedModels = listOf("mistral-small-latest", "mistral-medium-latest", "mistral-large-latest"),
        description = "European AI lab. Strong multilingual support."
    ),
    CloudApiProvider(
        id = "together",
        displayName = "Together AI",
        baseUrl = "https://api.together.xyz/v1/chat/completions",
        defaultModel = "meta-llama/Llama-3.3-70B-Instruct-Turbo",
        suggestedModels = listOf("meta-llama/Llama-3.3-70B-Instruct-Turbo", "Qwen/Qwen2.5-72B-Instruct-Turbo", "google/gemma-2-27b-it"),
        description = "Run open-source models in the cloud."
    ),
    CloudApiProvider(
        id = "openrouter",
        displayName = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "google/gemini-2.0-flash-exp:free",
        suggestedModels = listOf("google/gemini-2.0-flash-exp:free", "meta-llama/llama-3.3-70b-instruct:free", "openai/gpt-4o-mini"),
        description = "Aggregator — access any model with one key."
    ),
    CloudApiProvider(
        id = "ollama",
        displayName = "Ollama Cloud",
        baseUrl = "https://ollama.com/v1/chat/completions",
        defaultModel = "",
        suggestedModels = emptyList(),
        description = "Ollama Cloud — your personal cloud LLM. Choose Load models after entering your key."
    ),
    CloudApiProvider(
        id = "custom",
        displayName = "Custom Endpoint",
        baseUrl = "",
        defaultModel = "",
        suggestedModels = emptyList(),
        description = "Any OpenAI-compatible API endpoint."
    )
)

/**
 * Connection status for the Cloud API.
 */
enum class CloudApiConnectionStatus {
    DISCONNECTED,
    CONFIGURED, // Saved locally, no request result yet in this process.
    CONNECTING,
    CONNECTED,
    ERROR
}

/** Per-request metadata only. A failed call never exposes the provider's response body. */
enum class CloudChatIssue {
    CREDIT, RATE_LIMIT, AUTH, TIMEOUT, EMPTY, MALFORMED, BUSY, UNAVAILABLE;

    fun description(): String = when (this) {
        CREDIT -> "The provider requires more credits. Check your balance or switch providers."
        RATE_LIMIT -> "The provider’s request limit was reached. Try again later."
        AUTH -> "The provider denied access. Check your API key and model access."
        TIMEOUT -> "The cloud request timed out. Try again."
        EMPTY -> "The provider returned an empty answer. Try again."
        MALFORMED -> "The provider returned an unreadable answer. Try again."
        BUSY -> "The cloud provider is temporarily unavailable (503). Try again later."
        UNAVAILABLE -> "The cloud request failed. Check your connection and try again."
    }

    companion object {
        fun fromStatus(code: Int) = when (code) {
            402 -> CREDIT
            429 -> RATE_LIMIT
            401, 403 -> AUTH
            408, 504 -> TIMEOUT
            503 -> BUSY
            else -> UNAVAILABLE
        }
    }
}

// ─── Engine ──────────────────────────────────────────────────

/**
 * Cloud API LLM Engine — OpenAI-compatible REST API client.
 *
 * Supports any provider that implements the OpenAI /v1/chat/completions format:
 * OpenAI, Google Gemini, Groq, DeepSeek, Mistral, Together AI, OpenRouter,
 * and any custom OpenAI-compatible endpoint.
 *
 * API keys are stored using EncryptedSharedPreferences (AES-256-GCM).
 */
class CloudApiLLMEngine internal constructor(
    private val context: Context,
    private val configuration: () -> SecurePrefsHelper.Configuration,
    private val httpClient: OkHttpClient
) : GenerativeUIEngine {

    private constructor(context: Context) : this(
        context,
        { SecurePrefsHelper.configuration(context) },
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(CloudTransport)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    )

    companion object {
        private const val TAG = "CloudApiLLM"

        @Volatile
        private var instance: CloudApiLLMEngine? = null

        fun getInstance(context: Context): CloudApiLLMEngine {
            return instance ?: synchronized(this) {
                instance ?: CloudApiLLMEngine(context.applicationContext).also { instance = it }
            }
        }
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // ── State ────────────────────────────────────────────────

    private fun idleStatus() = if (isConfigured) CloudApiConnectionStatus.CONFIGURED
        else CloudApiConnectionStatus.DISCONNECTED

    private val _connectionStatus = MutableStateFlow(idleStatus())
    val connectionStatus: StateFlow<CloudApiConnectionStatus> = _connectionStatus.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _selectedProvider by lazy {
        val provider = SecurePrefsHelper.getProviderId(context)
        val url = baseUrl
        MutableStateFlow(CLOUD_API_PROVIDERS.firstOrNull { it.id == provider && it.baseUrl == url }
            ?: CLOUD_API_PROVIDERS.first { it.id == "custom" })
    }
    val selectedProvider: StateFlow<CloudApiProvider> by lazy { _selectedProvider.asStateFlow() }

    // ── Configuration ────────────────────────────────────────

    val apiKey: String get() = configuration().apiKey
    val baseUrl: String get() = configuration().baseUrl
    val modelName: String get() = configuration().modelName

    val isConfigured: Boolean get() = configuration().let {
        it.apiKey.isNotBlank() && CloudTransport.allowed(it.baseUrl) && it.modelName.isNotBlank()
    }

    /** Save one complete configuration. Selecting a provider in a form never moves a key. */
    suspend fun saveAndConnect(provider: CloudApiProvider, url: String, model: String, key: String) =
        withContext(Dispatchers.IO) {
            val destination = provider.baseUrl.ifBlank { url.trim() }
            val error = when {
                !CloudTransport.allowed(destination) -> CloudTransport.REQUIRE_HTTPS
                key.isBlank() || model.isBlank() -> "Enter an API key and a model."
                !SecurePrefsHelper.saveConfiguration(context, provider.id, destination, model.trim(), key.trim()) ->
                    "Secure storage is unavailable. Unlock the device and try again. No request was sent."
                else -> null
            }
            if (error != null) {
                _errorMessage.value = error
                _connectionStatus.value = CloudApiConnectionStatus.ERROR
                return@withContext
            }
            _selectedProvider.value = provider
            initialize()
        }

    // ── Connection Test ──────────────────────────────────────

    override suspend fun initialize() = withContext(Dispatchers.IO) {
        val config = configuration()
        val baseUrl = config.baseUrl
        val apiKey = config.apiKey
        val modelName = config.modelName
        if (baseUrl.isBlank() || apiKey.isBlank() || modelName.isBlank() || !CloudTransport.allowed(baseUrl)) {
            _connectionStatus.value = CloudApiConnectionStatus.DISCONNECTED
            _errorMessage.value = when {
                !SecurePrefsHelper.available(context) -> "Secure storage unavailable. Unlock the device and retry."
                baseUrl.isNotBlank() && !CloudTransport.allowed(baseUrl) -> CloudTransport.REQUIRE_HTTPS
                else -> "API key, URL, or model not configured"
            }
            return@withContext
        }

        _connectionStatus.value = CloudApiConnectionStatus.CONNECTING
        _errorMessage.value = null

        try {
            // Send a minimal test request
            val testBody = JSONObject().apply {
                put("model", modelName)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", "Hi")
                    })
                })
                put("max_tokens", 5)
                put("temperature", 0.0)
            }

            val request = Request.Builder()
                .url(baseUrl)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(testBody.toString().toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { response ->
                recordResult(config, if (response.isSuccessful) null else httpFailure(response.code))
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            recordResult(config, exceptionIssue(e).description())
            Log.e(TAG, "Connection test failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Fetches available models dynamically using the standard OpenAI /v1/models endpoint.
     */
    suspend fun getAvailableModels(
        currentApiKey: String,
        currentBaseUrl: String
    ): List<String>? = withContext(Dispatchers.IO) {
        if (!CloudTransport.allowed(currentBaseUrl)) return@withContext null

        try {
            val modelsUrl = currentBaseUrl.replace("/chat/completions", "/models")
            val requestBuilder = Request.Builder().url(modelsUrl).get()
            if (currentApiKey.isNotBlank()) {
                requestBuilder.addHeader("Authorization", "Bearer $currentApiKey")
            }
            val request = requestBuilder.build()

            val response = httpClient.newCall(request).execute()
            val responseBody = response.body?.string() ?: ""

            if (response.isSuccessful) {
                val json = JSONObject(responseBody)
                val data = json.optJSONArray("data") ?: return@withContext emptyList()
                val models = mutableListOf<String>()
                for (i in 0 until data.length()) {
                    val modelObj = data.optJSONObject(i)
                    val id = modelObj?.optString("id")
                    if (!id.isNullOrBlank()) {
                        models.add(id)
                    }
                }
                Log.d(TAG, "Fetched ${models.size} models dynamically")
                return@withContext models
            } else {
                Log.e(TAG, "Failed to fetch models: HTTP ${response.code}")
                return@withContext null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching models", e)
            return@withContext null
        }
    }

    // ── Action Prediction (OpenAI format) ────────────────────

    override suspend fun predictNextAction(prompt: String): ActionIntent? {
        return predictNextAction(systemPrompt = "", userPrompt = prompt)
    }

    override suspend fun predictNextAction(
        systemPrompt: String,
        userPrompt: String
    ): ActionIntent? = withContext(Dispatchers.IO) {
        val content = sendChatRequest(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            jsonMode = true,
            maxTokens = 512,
            temperature = 0.1
        ) ?: return@withContext null

        parseStructuredResponse(content)
    }

    // ── Chat Methods (mirroring LocalServerLLMEngine) ────────

    /**
     * Chat with structured JSON schema.
     * OpenAI-compatible providers support response_format for JSON mode.
     */
    suspend fun chatWithSchema(
        systemPrompt: String,
        userPrompt: String,
        jsonSchema: Map<String, Any>
    ): String? = withContext(Dispatchers.IO) {
        sendChatRequest(
            systemPrompt = "$systemPrompt\n\nYou MUST respond with ONLY valid JSON matching the required schema. No markdown, no extra text.",
            userPrompt = userPrompt,
            jsonMode = true,
            maxTokens = 512,
            temperature = 0.1
        )
    }

    /**
     * Simple JSON chat — returns raw JSON string.
     */
    suspend fun chatSimpleJson(
        systemPrompt: String,
        userPrompt: String,
        destination: String = baseUrl,
        selectedModel: String = modelName,
        maxTokens: Int = 512,
        onIssue: ((CloudChatIssue, String?) -> Unit)? = null
    ): String? = withContext(Dispatchers.IO) {
        sendChatRequest(
            onIssue = onIssue,
            systemPrompt = "$systemPrompt\n\nReturn only valid JSON. Do not return markdown or comments outside the JSON object.",
            userPrompt = userPrompt,
            jsonMode = true,
            maxTokens = maxTokens,
            temperature = 0.1,
            destination = destination,
            selectedModel = selectedModel
        )
    }

    /**
     * Q&A chat — returns plain text answer. Used by Omni-Chat.
     */
    suspend fun chatForQA(
        systemPrompt: String,
        userPrompt: String
    ): String? = withContext(Dispatchers.IO) {
        sendChatRequest(
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            jsonMode = false,
            maxTokens = 1024,
            temperature = 0.3
        )
    }

    /**
     * Multi-turn Q&A chat — accepts a pre-assembled list of messages.
     * Used by Omni-Chat to preserve conversation history context.
     *
     * Each entry in [messages] should be a Map with "role" and "content" keys.
     */
    suspend fun chatForQAWithHistory(
        messages: List<Map<String, String>>,
        expectedUrl: String? = null,
        expectedModel: String? = null,
        onIssue: ((CloudChatIssue) -> Unit)? = null
    ): String? = withContext(Dispatchers.IO) {
        val config = configuration()
        if ((expectedUrl != null && expectedUrl != config.baseUrl) ||
            (expectedModel != null && expectedModel != config.modelName)) return@withContext null
        val baseUrl = config.baseUrl
        val apiKey = config.apiKey
        val modelName = config.modelName
        if (!CloudTransport.allowed(baseUrl) || apiKey.isBlank() || modelName.isBlank()) {
            Log.w(TAG, "Cloud API not configured")
            return@withContext null
        }

        val body = JSONObject().apply {
            put("model", modelName)
            put("messages", JSONArray().apply {
                messages.forEach { msg ->
                    put(JSONObject().apply {
                        put("role", msg["role"] ?: "user")
                        put("content", msg["content"] ?: "")
                    })
                }
            })
            put("max_tokens", 1024)
            put("temperature", 0.3)
        }
        executeChat(config, body) { issue, _ -> onIssue?.invoke(issue) }
    }

    // A response from a previous model, key or host must not relabel the active provider.
    private fun recordResult(sent: SecurePrefsHelper.Configuration, error: String?) {
        val current = configuration()
        if (current.baseUrl != sent.baseUrl || current.modelName != sent.modelName || current.apiKey != sent.apiKey) return
        _errorMessage.value = error
        _connectionStatus.value = if (error == null) CloudApiConnectionStatus.CONNECTED else CloudApiConnectionStatus.ERROR
    }

    private fun httpFailure(code: Int): String = when (code) {
        404 -> "The provider couldn’t find that endpoint or model (404). Check your settings."
        in 500..599 -> if (code == 504 || code == 503) CloudChatIssue.fromStatus(code).description()
            else "The cloud provider returned HTTP $code. Try again later."
        else -> CloudChatIssue.fromStatus(code).description()
    }

    private fun exceptionIssue(e: Exception) = when (e) {
        is java.net.SocketTimeoutException -> CloudChatIssue.TIMEOUT
        is org.json.JSONException -> CloudChatIssue.MALFORMED
        else -> CloudChatIssue.UNAVAILABLE
    }

    override fun close() {
        _connectionStatus.value = idleStatus()
        _errorMessage.value = null
        Log.d(TAG, "CloudApiLLMEngine closed")
    }

    // ── Core HTTP ────────────────────────────────────────────

    private suspend fun sendChatRequest(
        systemPrompt: String,
        userPrompt: String,
        jsonMode: Boolean,
        maxTokens: Int,
        temperature: Double,
        onIssue: ((CloudChatIssue, String?) -> Unit)? = null,
        destination: String = baseUrl,
        selectedModel: String = modelName
    ): String? = withContext(Dispatchers.IO) {
        val config = configuration()
        val key = config.apiKey
        if (key.isBlank() || !CloudTransport.allowed(destination) || selectedModel.isBlank() ||
            config.baseUrl != destination || config.modelName != selectedModel) {
            Log.w(TAG, "Cloud API not configured")
            return@withContext null
        }

        val messagesArray = JSONArray()
        if (systemPrompt.isNotBlank()) {
            messagesArray.put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
        }
        messagesArray.put(JSONObject().apply {
            put("role", "user")
            put("content", userPrompt)
        })

        val body = JSONObject().apply {
            put("model", selectedModel)
            put("messages", messagesArray)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            if (jsonMode) {
                put("response_format", JSONObject().apply {
                    put("type", "json_object")
                })
            }
        }
        executeChat(config, body, onIssue)
    }

    private fun executeChat(
        config: SecurePrefsHelper.Configuration,
        body: JSONObject,
        onIssue: ((CloudChatIssue, String?) -> Unit)?
    ): String? {
        fun fail(issue: CloudChatIssue, retryAfter: String? = null, message: String = issue.description()): String? {
            recordResult(config, message)
            onIssue?.invoke(issue, retryAfter)
            return null
        }

        return try {
            val startTime = System.currentTimeMillis()
            val request = Request.Builder()
                .url(config.baseUrl)
                .addHeader("Authorization", "Bearer ${config.apiKey}")
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "Cloud API error: HTTP ${response.code}")
                    return fail(CloudChatIssue.fromStatus(response.code), response.header("Retry-After"),
                        httpFailure(response.code))
                }
                val json = JSONObject(response.body?.string().orEmpty())
                val content = json.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content", "")?.trim().orEmpty()
                if (content.isBlank() || content == "null") return fail(CloudChatIssue.EMPTY)

                val usage = json.optJSONObject("usage")
                val elapsed = System.currentTimeMillis() - startTime
                Log.d(TAG, "Chat response in ${elapsed}ms (prompt=${usage?.optInt("prompt_tokens", 0)}, completion=${usage?.optInt("completion_tokens", 0)})")
                recordResult(config, null)
                content
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Cloud API request failed: ${e.javaClass.simpleName}")
            fail(exceptionIssue(e))
        }
    }

    // ── Response Parsing ─────────────────────────────────────

    private fun parseStructuredResponse(raw: String): ActionIntent? {
        return try {
            var jsonString = raw.trim()

            // Extract JSON object if wrapped in markdown or extra text
            val objStart = jsonString.indexOf('{')
            val objEnd = jsonString.lastIndexOf('}')

            if (objStart == -1 || objEnd <= objStart) {
                Log.w(TAG, "No JSON object in response")
                return null
            }

            val json = JSONObject(jsonString.substring(objStart, objEnd + 1))

            val actionStr = json.optString("action", "").uppercase().trim()
            val elementIndex = json.optInt("element_index", -1)
            val textToType = json.optString("text_to_type", null)

            if (actionStr.isBlank()) {
                Log.w(TAG, "Empty action in response")
                return null
            }

            val actionType = when (actionStr) {
                "CLICK" -> ActionType.CLICK
                "INPUT_TEXT" -> ActionType.INPUT_TEXT
                "SCROLL_DOWN" -> ActionType.SCROLL_DOWN
                "SCROLL_UP" -> ActionType.SCROLL_UP
                "FINISH" -> ActionType.FINISH
                else -> {
                    Log.w(TAG, "Unrecognized action")
                    return null
                }
            }

            if (actionType in listOf(ActionType.CLICK, ActionType.INPUT_TEXT) && elementIndex < 0) {
                Log.w(TAG, "Invalid element_index ($elementIndex)")
                return null
            }

            ActionIntent(
                type = actionType,
                targetId = if (elementIndex >= 0) "slm_element_$elementIndex" else null,
                targetPoint = null,
                inputText = if (!textToType.isNullOrBlank() && textToType != "null") textToType else null,
                description = "CloudAPI: $actionStr on element[$elementIndex]"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse cloud response (${e.javaClass.simpleName})")
            null
        }
    }
}

package com.autonion.automationcompanion.features.semantic_automation.ml

import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionIntent
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionType
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import com.autonion.automationcompanion.BuildConfig
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Url
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Connection status for the Local Server LLM.
 */
enum class ServerConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

// ─── Retrofit API ────────────────────────────────────────────

private interface OllamaApi {

    /** Lists all locally available models. */
    @GET("api/tags")
    suspend fun listModels(): OllamaTagsResponse

    /** Chat-style completion with structured output. */
    @POST
    suspend fun chat(@Body request: OllamaChatRequest, @Url url: String = "api/chat"): OllamaChatResponse
}

data class OllamaTagsResponse(
    @field:SerializedName("models")
    val models: List<OllamaModel> = emptyList()
)

data class OllamaModel(
    @field:SerializedName("name")
    val name: String = "",
    @field:SerializedName("size")
    val size: Long = 0,
    @field:SerializedName("digest")
    val digest: String = "",
    @field:SerializedName("modified_at")
    val modified_at: String = ""
)

/**
 * Chat API request body.
 * Uses `format` for Ollama's structured output (JSON schema enforcement)
 * and `options` for temperature control.
 */
data class OllamaChatRequest(
    @field:SerializedName("model")
    val model: String,
    @field:SerializedName("messages")
    val messages: List<OllamaChatMessage>,
    @field:SerializedName("stream")
    val stream: Boolean = false,
    @field:SerializedName("format")
    val format: Any? = null,
    @field:SerializedName("options")
    val options: Map<String, Any>? = null,
    @field:SerializedName("think")
    val think: Boolean? = null  // Qwen3: set to false to disable <think> reasoning
)

data class OllamaChatMessage(
    @field:SerializedName("role")
    val role: String,    // "system", "user", or "assistant"
    @field:SerializedName("content")
    val content: String
)

data class OllamaChatResponse(
    @field:SerializedName("model")
    val model: String = "",
    @field:SerializedName("message")
    val message: OllamaChatMessage = OllamaChatMessage("assistant", ""),
    @field:SerializedName("done")
    val done: Boolean = false,
    @field:SerializedName("total_duration")
    val total_duration: Long = 0,
    @field:SerializedName("eval_count")
    val eval_count: Int = 0
)

// ─── Engine ──────────────────────────────────────────────────

class LocalServerLLMEngine private constructor(
    private val context: Context
) : GenerativeUIEngine {

    companion object {
        private const val TAG = "LocalServerLLM"
        private const val PREFS_NAME = "local_server_llm_prefs"
        private const val PREF_SERVER_URL = "server_url"
        private const val PREF_SERVER_AGENT = "server_agent_id"
        private const val PREF_SERVER_PIN = "server_agent_fingerprint"
        private const val PREF_SELECTED_MODEL = "selected_model"

        @Volatile
        private var instance: LocalServerLLMEngine? = null

        fun getInstance(context: Context): LocalServerLLMEngine {
            return instance ?: synchronized(this) {
                instance ?: LocalServerLLMEngine(context.applicationContext).also { instance = it }
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile private var api: OllamaApi? = null
    private var selectedModel: String? = prefs.getString(PREF_SELECTED_MODEL, null)

    private val _connectionStatus = MutableStateFlow(ServerConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ServerConnectionStatus> = _connectionStatus.asStateFlow()

    private val _availableModels = MutableStateFlow<List<String>>(emptyList())
    val availableModels: StateFlow<List<String>> = _availableModels.asStateFlow()

    private val _serverUrl = MutableStateFlow(prefs.getString(PREF_SERVER_URL, null) ?: "")
    val serverUrl: StateFlow<String> = _serverUrl.asStateFlow()

    private val _selectedModelName = MutableStateFlow(selectedModel ?: "")
    val selectedModelName: StateFlow<String> = _selectedModelName.asStateFlow()

    val hasAllowedEndpoint: Boolean get() = OllamaEndpoint.isAgent(serverUrl.value) ||
        OllamaEndpoint.allowedManual(serverUrl.value, BuildConfig.DEBUG)

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .build()
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private fun access(url: String) = AgentTransport.sessions.value.values.firstOrNull { it.url == url.trimEnd('/') }

    init {
        scope.launch {
            combine(serverUrl, AgentTransport.sessions) { url, sessions ->
                val exact = sessions.values.firstOrNull { it.url == url }
                val saved = prefs.getString(PREF_SERVER_AGENT, null)
                val pin = prefs.getString(PREF_SERVER_PIN, null)
                val sameAgent = if (saved != null && pin != null && OllamaEndpoint.isAgent(url)) {
                    sessions.values.singleOrNull {
                        it.device.agentId == saved && it.device.tlsFingerprint == pin
                    }
                } else null
                url to (exact ?: sameAgent)
            }.distinctUntilChanged().collectLatest { (url, session) ->
                if (url != serverUrl.value || !OllamaEndpoint.isAgent(url)) return@collectLatest
                if (session == null) close()
                else if (session.url != url) {
                    // Keep the model and identity when the verified Agent's listening port changes.
                    synchronized(this@LocalServerLLMEngine) {
                        if (serverUrl.value == url && access(session.url) === session) setServerUrl(session.url)
                    }
                } else if (_connectionStatus.value != ServerConnectionStatus.CONNECTING) initialize()
            }
        }
    }

    private fun server(endpoint: String): OllamaApi {
        val remote = if (OllamaEndpoint.isAgent(endpoint)) {
            requireNotNull(access(endpoint)) { "Reconnect the paired Agent and enable local model sharing" }.client
        } else {
            require(OllamaEndpoint.allowedManual(endpoint, BuildConfig.DEBUG)) { "Use HTTPS for Ollama" }
            client
        }
        return Retrofit.Builder().baseUrl(endpoint.trimEnd('/') + "/").client(remote)
            .addConverterFactory(GsonConverterFactory.create()).build().create(OllamaApi::class.java)
    }

    /** Read only the model list. Never discover another server or select a replacement model. */
    internal suspend fun checkModel(endpoint: String, name: String): Boolean = withContext(Dispatchers.IO) {
        val session = access(endpoint)
        fun stillSelected() = endpoint == serverUrl.value && name == selectedModelName.value &&
            session === access(endpoint)
        if (!stillSelected() || endpoint.isBlank() || name.isBlank()) return@withContext false
        val live = try {
            kotlinx.coroutines.withTimeoutOrNull(3500L) {
                val remote = server(endpoint)
                remote to remote.listModels().models.map { it.name }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) { null }
        if (!stillSelected()) return@withContext false
        api = live?.first
        _availableModels.value = live?.second.orEmpty()
        _connectionStatus.value = if (live == null) ServerConnectionStatus.DISCONNECTED else ServerConnectionStatus.CONNECTED
        name in _availableModels.value
    }

    // ── Public API ───────────────────────────────────────────

    /**
     * Sets the server URL and persists it. Call [initialize] after this to connect.
     */
    @Synchronized
    fun setServerUrl(url: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val peer = access(cleanUrl)?.device
        if (cleanUrl.isNotEmpty() && !OllamaEndpoint.allowedManual(cleanUrl, BuildConfig.DEBUG) && peer == null) return
        prefs.edit().putString(PREF_SERVER_URL, cleanUrl)
            .putString(PREF_SERVER_AGENT, peer?.agentId)
            .putString(PREF_SERVER_PIN, peer?.tlsFingerprint).apply()
        api = null // Force re-creation on next initialize
        _availableModels.value = emptyList()
        _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
        _serverUrl.value = cleanUrl
    }

    /**
     * Selects which Ollama model to use for generation.
     */
    fun setModel(modelName: String) {
        selectedModel = modelName
        _selectedModelName.value = modelName
        prefs.edit().putString(PREF_SELECTED_MODEL, modelName).apply()
        Log.d(TAG, "Selected model: $modelName")
    }

    /** Reconnect only to the destination explicitly chosen by the user. */
    fun autoConnectIfNeeded() {
        if (connectionStatus.value == ServerConnectionStatus.DISCONNECTED && serverUrl.value.isNotBlank())
            scope.launch { initialize() }
    }

    /**
     * Attempts to connect to the Ollama server and fetch available models.
     */
    override suspend fun initialize() = withContext(Dispatchers.IO) {
        val url = _serverUrl.value.trim().trimEnd('/')
        val session = access(url)
        fun current() = url == serverUrl.value.trimEnd('/') && session === access(url)
        if (url.isBlank()) {
            _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            Log.w(TAG, "No server URL configured")
            return@withContext
        }
        if (!hasAllowedEndpoint || (OllamaEndpoint.isAgent(url) && session == null) ||
            (OllamaEndpoint.isManualLan(url) && !DesktopLan.canUseAddress(context))) {
            close()
            return@withContext
        }

        _connectionStatus.value = ServerConnectionStatus.CONNECTING
        Log.d(TAG, "Connecting to Ollama at $url")

        try {
            val remote = server(url)
            val tagsResponse = remote.listModels()
            if (!current()) return@withContext
            api = remote
            val modelNames = tagsResponse.models.map { it.name }
            _availableModels.value = modelNames

            _connectionStatus.value = ServerConnectionStatus.CONNECTED
            Log.d(TAG, "Connected to Ollama (${modelNames.size} models)")

            // Auto-select first model if none was previously selected
            if (selectedModel.isNullOrBlank() && modelNames.isNotEmpty()) {
                setModel(modelNames.first())
            }
        } catch (e: Exception) {
            if (!current()) return@withContext
            _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            _availableModels.value = emptyList()
            api = null
            Log.w(TAG, "Ollama connection unavailable (${e.javaClass.simpleName})")
        }
    }

    /**
     * Refreshes the model list without full re-initialization.
     */
    suspend fun refreshModels() = withContext(Dispatchers.IO) {
        try {
            val connected = api ?: return@withContext
            val tagsResponse = connected.listModels()
            if (api === connected) _availableModels.value = tagsResponse.models.map { it.name }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to refresh model list", e)
        }
    }

    /**
     * Legacy single-prompt prediction (backward compat).
     * Wraps the prompt in a user message with structured output.
     */
    override suspend fun predictNextAction(prompt: String): ActionIntent? {
        return predictNextAction(
            systemPrompt = "",
            userPrompt = prompt
        )
    }

    /**
     * Chat-style prediction with structured JSON output.
     *
     * Uses Ollama's /api/chat endpoint with:
     *  - Role-based messages (system + user)
     *  - `format` parameter for JSON schema enforcement (structured output)
     *  - `temperature: 0.1` for deterministic behavior
     *
     * The model is physically constrained to output valid JSON matching our schema.
     * No more parsing failures or reasoning text mixed into the response.
     */
    override suspend fun predictNextAction(
        systemPrompt: String,
        userPrompt: String
    ): ActionIntent? = withContext(Dispatchers.IO) {
        val currentApi = api
        val model = selectedModel

        if (currentApi == null || model.isNullOrBlank() || model !in _availableModels.value) {
            Log.w(TAG, "Server not connected or no model selected")
            return@withContext null
        }

        try {
            val startTime = System.currentTimeMillis()

            // Build messages
            val messages = mutableListOf<OllamaChatMessage>()
            if (systemPrompt.isNotBlank()) {
                messages.add(OllamaChatMessage(role = "system", content = systemPrompt))
            }
            messages.add(OllamaChatMessage(role = "user", content = userPrompt))

            // Attempt 1: With structured JSON output (format schema)
            // num_ctx: 2048 keeps VRAM usage low for 6GB GPUs (default 4096 causes CUDA OOM)
            val inferenceOptions = mapOf(
                "temperature" to 0.1,
                "num_ctx" to 2048
            )

            var response = currentApi.chat(
                OllamaChatRequest(
                    model = model,
                    messages = messages,
                    stream = false,
                    format = UIPromptFormatter.getOutputJsonSchema(),
                    options = inferenceOptions,
                    think = false
                )
            )

            var elapsed = System.currentTimeMillis() - startTime
            var content = response.message.content.trim()
            Log.d(TAG, "Server response in ${elapsed}ms (${response.eval_count} tokens)")

            // Fallback: If structured output returned empty, retry without format constraint
            if (content.isBlank()) {
                Log.w(TAG, "Structured output was empty, retrying without format constraint")
                val retryStart = System.currentTimeMillis()
                response = currentApi.chat(
                    OllamaChatRequest(
                        model = model,
                        messages = messages,
                        stream = false,
                        format = "json", // Basic JSON output mode
                        options = inferenceOptions,
                        think = false
                    )
                )
                elapsed = System.currentTimeMillis() - retryStart
                content = response.message.content.trim()
                Log.d(TAG, "Fallback response in ${elapsed}ms")
            }

            parseStructuredResponse(content)
        } catch (e: retrofit2.HttpException) {
            Log.e(TAG, "Server inference failed with HTTP ${e.code()}")
            // Only disconnect on 404 (model not found) or 5xx (server crash)
            // Don't disconnect on transient errors — server is still alive
            if (e.code() == 404 || e.code() >= 500) {
                _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            }
            null
        } catch (e: java.net.ConnectException) {
            Log.e(TAG, "Server unreachable", e)
            _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            null
        } catch (e: java.net.UnknownHostException) {
            Log.e(TAG, "Server host not found", e)
            _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            null
        } catch (e: Exception) {
            // Timeouts, parse errors, etc. — server is likely still alive
            Log.e(TAG, "Server inference failed (transient): ${e.javaClass.simpleName}", e)
            null
        }
    }

    /**
     * Generic chat method that returns raw JSON string for any schema.
     * Allows callers (like GoalParser) to use their own output schemas
     * without coupling to ActionIntent parsing.
     *
     * @param systemPrompt Role-based system instructions
     * @param userPrompt The user's input
     * @param jsonSchema Ollama structured output schema to constrain the response
     * @return Raw JSON string from the model, or null on failure
     */
    suspend fun chatWithSchema(
        systemPrompt: String,
        userPrompt: String,
        jsonSchema: Map<String, Any>
    ): String? = withContext(Dispatchers.IO) {
        val currentApi = api
        val model = selectedModel

        if (currentApi == null || model.isNullOrBlank() || model !in _availableModels.value) {
            Log.w(TAG, "chatWithSchema: Server not connected or no model selected")
            return@withContext null
        }

        try {
            val messages = mutableListOf<OllamaChatMessage>()
            if (systemPrompt.isNotBlank()) {
                messages.add(OllamaChatMessage(role = "system", content = systemPrompt))
            }
            messages.add(OllamaChatMessage(role = "user", content = userPrompt))

            var response = currentApi.chat(
                OllamaChatRequest(
                    model = model,
                    messages = messages,
                    stream = false,
                    format = jsonSchema,
                    options = mapOf("temperature" to 0.1, "num_ctx" to 2048),
                    think = false
                )
            )

            var content = response.message.content.trim()
            Log.d(TAG, "chatWithSchema response (${response.eval_count} tokens)")

            // Fallback: If structured output returned empty, retry with simpler "json" constraint
            if (content.isBlank()) {
                Log.w(TAG, "chatWithSchema: Structured output was empty, retrying with 'json' constraint")
                val fallbackMessages = messages.toMutableList()
                fallbackMessages.add(0, OllamaChatMessage(role = "system", content = "Return only valid JSON. Do not return markdown or comments outside the JSON object."))
                
                response = currentApi.chat(
                    OllamaChatRequest(
                        model = model,
                        messages = fallbackMessages,
                        stream = false,
                        format = "json",
                        options = mapOf("temperature" to 0.1, "num_ctx" to 2048),
                        think = false
                    )
                )
                content = response.message.content.trim()
                Log.d(TAG, "chatWithSchema Fallback response (${response.eval_count} tokens)")
            }

            if (content.isBlank()) null else content
        } catch (e: Exception) {
            Log.e(TAG, "chatWithSchema failed: ${e.javaClass.simpleName}", e)
            if (e is java.net.ConnectException || e is java.net.UnknownHostException) {
                _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            }
            null
        }
    }

    /**
     * Simple JSON chat that uses Ollama's basic `format: "json"` mode.
     *
     * Unlike [chatWithSchema] which enforces a strict JSON schema (and can cause
     * Ollama's constrained decoding to loop infinitely on null values), this method
     * lets the model output any valid JSON, relying on the system prompt to guide
     * the structure. Ideal for goal parsing where the model may need to omit fields.
     */
    suspend fun chatSimpleJson(
        systemPrompt: String,
        userPrompt: String,
        expectedServer: String? = null,
        expectedModel: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val currentApi = api
        val model = selectedModel

        if (currentApi == null || model.isNullOrBlank() || model !in _availableModels.value ||
            (expectedServer != null && expectedServer != serverUrl.value) ||
            (expectedModel != null && expectedModel != model)) {
            Log.w(TAG, "chatSimpleJson: Server not connected or no model selected")
            return@withContext null
        }

        try {
            val messages = mutableListOf<OllamaChatMessage>()
            if (systemPrompt.isNotBlank()) {
                messages.add(OllamaChatMessage(role = "system", content = systemPrompt))
            }
            messages.add(OllamaChatMessage(role = "user", content = userPrompt))

            val response = currentApi.chat(
                OllamaChatRequest(
                    model = model,
                    messages = messages,
                    stream = false,
                    format = "json",
                    options = mapOf("temperature" to 0.1, "num_ctx" to 2048),
                    think = false
                ),
                // Bind screen data to the server named in the recorder disclosure even during a reconnect.
                url = expectedServer?.let { "${it.trimEnd('/')}/api/chat" } ?: "api/chat"
            )

            var content = response.message.content.trim()
            // Strip <think> tags from thinking-enabled models (Qwen3, etc.)
            if (content.contains("</think>")) {
                content = content.substringAfter("</think>").trim()
            }
            Log.d(TAG, "chatSimpleJson completed (${response.eval_count} tokens)")

            if (content.isBlank()) null else content
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "chatSimpleJson failed: ${e.javaClass.simpleName}")
            if (e is java.net.ConnectException || e is java.net.UnknownHostException) {
                _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            }
            null
        }
    }

    /**
     * Q&A-optimized chat: plain text answer, larger context window, no JSON schema.
     *
     * Unlike chatWithSchema (designed for action prediction with 2048 tokens),
     * this uses 4096 tokens and returns a free-form text answer — ideal for
     * RAG-based Q&A where the response doesn't need to be structured JSON.
     *
     * @param systemPrompt Role instructions + knowledge context
     * @param userPrompt The user's question
     * @return Plain text answer, or null on failure
     */
    suspend fun chatForQA(systemPrompt: String, userPrompt: String): String? = chatWithHistory(listOf(
        OllamaChatMessage("system", systemPrompt), OllamaChatMessage("user", userPrompt)
    ))

    suspend fun chatWithHistory(
        messages: List<OllamaChatMessage>,
        expectedServer: String? = null,
        expectedModel: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val currentApi = api
        val model = selectedModel
        if ((expectedServer != null && expectedServer != serverUrl.value) ||
            (expectedModel != null && expectedModel != model)) return@withContext null

        if (currentApi == null || model.isNullOrBlank() || model !in _availableModels.value) {
            Log.w(TAG, "chatForQA: Server not connected or no model selected")
            return@withContext null
        }

        try {
            val response = currentApi.chat(
                OllamaChatRequest(
                    model = model,
                    messages = messages,
                    stream = false,
                    format = null, // No schema — plain text answer
                    think = false, // Disable Qwen3 thinking mode for Q&A
                    options = mapOf(
                        "temperature" to 0.3,
                        "num_ctx" to 8192,
                        "num_predict" to 1024   // Reserve tokens for answer generation
                    )
                )
            )

            var content = response.message.content.trim()
            // Qwen-style models wrap reasoning in <think>…</think> tags;
            // strip them to get the actual user-facing answer.
            if (content.contains("</think>")) {
                content = content.substringAfter("</think>").trim()
            } else if (content.startsWith("<think>")) {
                // Model is still "thinking" with no answer produced
                content = ""
            }
            Log.d(TAG, "chatForQA response (${response.eval_count} tokens, ${content.length} chars)")

            if (content.isBlank()) null else content
        } catch (e: Exception) {
            Log.e(TAG, "chatForQA failed: ${e.javaClass.simpleName}", e)
            if (e is java.net.ConnectException || e is java.net.UnknownHostException) {
                _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
            }
            null
        }
    }

    override fun close() {
        api = null
        _connectionStatus.value = ServerConnectionStatus.DISCONNECTED
        _availableModels.value = emptyList()
        Log.d(TAG, "LocalServerLLMEngine closed")
    }

    // ── Response Parsing ─────────────────────────────────────

    /**
     * Parses the structured JSON response from Ollama's constrained output.
     *
     * With the `format` parameter, Ollama guarantees the response is valid JSON
     * matching our schema. We still wrap in try-catch for safety, but the heavy
     * markdown-stripping / repair logic from v1 is no longer needed.
     */
    private fun parseStructuredResponse(raw: String): ActionIntent? {
        return try {
            var jsonString = raw.trim()
            
            // Strip <think> tags from thinking-enabled models (Qwen3, etc.)
            // Must happen BEFORE JSON extraction since think blocks often contain {braces}
            if (jsonString.contains("</think>")) {
                jsonString = jsonString.substringAfter("</think>").trim()
            }
            
            // With structured output, the response should already be pure JSON.
            // But as a safety net, try to extract JSON object if there's extra text.
            val objStart = jsonString.indexOf('{')
            val objEnd = jsonString.lastIndexOf('}')
            
            if (objStart == -1 || objEnd <= objStart) {
                Log.w(TAG, "No JSON object found in response")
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
                    Log.w(TAG, "Unknown action in response")
                    return null // With structured output + enum, this shouldn't happen
                }
            }

            // Validate element_index: CLICK and INPUT_TEXT need a real element
            if (actionType in listOf(ActionType.CLICK, ActionType.INPUT_TEXT) && elementIndex < 0) {
                Log.w(TAG, "Invalid element_index ($elementIndex) for $actionStr")
                return null
            }

            ActionIntent(
                type = actionType,
                targetId = if (elementIndex >= 0) "slm_element_$elementIndex" else null,
                targetPoint = null,
                inputText = if (!textToType.isNullOrBlank() && textToType != "null") textToType else null,
                description = "ServerLLM: $actionStr on element[$elementIndex]"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse structured response: ${e.javaClass.simpleName}")
            null
        }
    }
}

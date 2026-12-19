package com.autonion.automationcompanion.features.omni_chatbot

import com.autonion.automationcompanion.features.semantic_automation.ml.PredictorCache
import kotlinx.coroutines.flow.collectLatest
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import com.autonion.automationcompanion.features.omni_chatbot.companion.FeatureMatcher
import com.autonion.automationcompanion.features.omni_chatbot.companion.WalkthroughRegistry
import com.autonion.automationcompanion.features.omni_chatbot.companion.WalkthroughScript
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autonion.automationcompanion.features.agent_core.models.AgentRequest
import com.autonion.automationcompanion.features.agent_core.models.AgentRequestContext
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.PromptResponse
import com.autonion.automationcompanion.features.cross_device_automation.domain.ResponseStatus
import com.autonion.automationcompanion.features.nlu.IntentClassifier
import com.autonion.automationcompanion.features.nlu.IntentResult
import com.autonion.automationcompanion.features.nlu.IntentType
import com.autonion.automationcompanion.features.omni_chatbot.knowledge.FAQRepository
import com.autonion.automationcompanion.features.omni_chatbot.knowledge.KnowledgeStore
import com.autonion.automationcompanion.features.omni_chatbot.knowledge.RAGPromptBuilder
import com.autonion.automationcompanion.features.omni_chatbot.model.*
import com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiConnectionStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.UUID
import dev.langchain4j.memory.ChatMemory
import dev.langchain4j.memory.chat.MessageWindowChatMemory
import com.autonion.automationcompanion.features.semantic_automation.ml.OllamaChatMessage
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.data.message.AiMessage
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.omni_chatbot.data.db.OmniChatSessionEntity
import com.autonion.automationcompanion.features.omni_chatbot.data.db.OmniChatMessageEntity
import com.autonion.automationcompanion.features.semantic_automation.ml.ModelStorageManager
import com.autonion.automationcompanion.features.semantic_automation.ml.InferencePreferences
import com.autonion.automationcompanion.features.semantic_automation.consent.CloudApiConsentManager
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode

/**
 * ViewModel for the Omni-Chatbot.
 *
 * Routes user prompts through the NLU IntentClassifier and dispatches
 * them to the appropriate engine. Manages chat history, scheduled tasks,
 * and two-way communication with the Desktop agent.
 */
class OmniChatbotViewModel(
    private val context: Context,
    private val intentClassifier: IntentClassifier,
    private val crossDeviceManager: CrossDeviceAutomationManager
) : ViewModel() {

    companion object {
        private const val TAG = "OmniChatbot"
    }

    private val omniChatDao = AppDatabase.get(context).omniChatDao()

    // ─── LLM Engines (exposed for in-chat settings) ──────────
    private val llmEngine = LocalServerLLMEngine.getInstance(context)
    private val cloudApiEngine = CloudApiLLMEngine.getInstance(context)
    private val modelStorageManager = ModelStorageManager(context)
    private val inferencePreferences = InferencePreferences(context)

    val llmConnectionStatus = llmEngine.connectionStatus
    val llmServerUrl = llmEngine.serverUrl
    val llmSelectedModel = llmEngine.selectedModelName
    val llmAvailableModels = llmEngine.availableModels

    // Inference mode: LOCAL_SLM vs SERVER_LLM
    private val _inferenceMode = MutableStateFlow(inferencePreferences.mode)
    val inferenceMode: StateFlow<com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode> = _inferenceMode.asStateFlow()

    private val _showSettings = MutableStateFlow(false)
    val showSettings: StateFlow<Boolean> = _showSettings.asStateFlow()
    private val _requestCloudConsent = MutableStateFlow(false)
    val requestCloudConsent = _requestCloudConsent.asStateFlow()

    private val _showHistory = MutableStateFlow(false)
    val showHistory: StateFlow<Boolean> = _showHistory.asStateFlow()

    val cloudConnectionStatus = cloudApiEngine.connectionStatus
    val cloudSelectedProvider = cloudApiEngine.selectedProvider
    val cloudApiKey: String get() = cloudApiEngine.apiKey
    val cloudBaseUrl: String get() = cloudApiEngine.baseUrl
    val cloudModelName: String get() = cloudApiEngine.modelName

    val slmLoadState = PredictorCache.slmState
    val selectedSlmPath = modelStorageManager.activeModelPathFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, modelStorageManager.getActiveModelPath())

    val isAIReady: StateFlow<Boolean> = combine(
        combine(llmConnectionStatus, llmAvailableModels, llmSelectedModel) { status, models, selected ->
            status == ServerConnectionStatus.CONNECTED && selected in models
        },
        cloudConnectionStatus,
        inferenceMode,
        slmLoadState,
        selectedSlmPath
    ) { serverReady, cloudStatus, mode, slmState, selectedPath ->
        when (mode) {
            com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.SERVER_LLM ->
                serverReady
            com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.CLOUD_API ->
                cloudStatus == CloudApiConnectionStatus.CONNECTED
            com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.LOCAL_SLM -> {
                slmState.isReadyFor(selectedPath)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // A saved, consented cloud configuration may be used on the first question after restart.
    // Keep the verified connection indicator separate. Opening chat must not spend API credits.
    val canAskAssistant = combine(isAIReady, inferenceMode, cloudConnectionStatus) { ready, mode, status ->
        if (mode == InferenceMode.CLOUD_API) {
            CloudApiConsentManager.hasConsent(context) && cloudApiEngine.isConfigured &&
                status != CloudApiConnectionStatus.CONNECTING
        } else ready
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // ─── State ──────────────────────────────────────────────
    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    private val _messages = MutableStateFlow<List<OmniChatMessage>>(emptyList())
    val messages: StateFlow<List<OmniChatMessage>> = _messages.asStateFlow()

    private val _isExpanded = MutableStateFlow(false)
    val isExpanded: StateFlow<Boolean> = _isExpanded.asStateFlow()

    private val _currentRoute = MutableStateFlow<String?>("home")
    val currentRoute: StateFlow<String?> = _currentRoute.asStateFlow()

    private val _chatSessionId = MutableStateFlow(UUID.randomUUID().toString())
    val chatSessionId: StateFlow<String> = _chatSessionId.asStateFlow()

    private val _chatHistorySessions = MutableStateFlow<List<OmniChatSessionEntity>>(emptyList())
    val chatHistorySessions: StateFlow<List<OmniChatSessionEntity>> = _chatHistorySessions.asStateFlow()

    /** Active scheduled task jobs, keyed by task ID */
    private val scheduledJobs = mutableMapOf<String, Job>()

    /** Track completed transactions to prevent duplicate completion messages */
    private val completedTransactions = mutableSetOf<String>()

    /** Track transaction IDs initiated by Omni-Chat to avoid persisting cross-device responses */
    private val sentTransactionIds = mutableSetOf<String>()

    // ─── RAG + FAQ (initialized synchronously, loaded asynchronously) ─────
    private val faqRepository = FAQRepository()
    private val knowledgeStore = KnowledgeStore(intentClassifier.embedder)

    private val ragPromptBuilder = RAGPromptBuilder()

    // ─── Langchain4j Chat Memory ────────────────────────────
    private val chatMemory: ChatMemory = MessageWindowChatMemory.withMaxMessages(20)


    // ─── FAQ Browser State ──────────────────────────────────
    private val _showFAQBrowser = MutableStateFlow(false)
    val showFAQBrowser: StateFlow<Boolean> = _showFAQBrowser.asStateFlow()

    private val _faqList = MutableStateFlow<List<FAQRepository.FAQ>>(emptyList())
    val faqList: StateFlow<List<FAQRepository.FAQ>> = _faqList.asStateFlow()

    // ─── Companion Walkthrough State ──────────────────────────
    private val _activeWalkthrough = MutableStateFlow<WalkthroughScript?>(null)
    val activeWalkthrough: StateFlow<WalkthroughScript?> = _activeWalkthrough.asStateFlow()

    private val _currentStepIndex = MutableStateFlow(0)
    val currentStepIndex: StateFlow<Int> = _currentStepIndex.asStateFlow()

    private val _navigationEvent = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val navigationEvent: SharedFlow<String> = _navigationEvent

    // ─── Init: Wire up Desktop response flow ────────────────
    init {
        viewModelScope.launch {
            combine(inferenceMode, selectedSlmPath) { mode, path -> mode to path }
                .collectLatest { (mode, path) ->
                    if (mode == com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.LOCAL_SLM && path != null) {
                        PredictorCache.getSLMEngine(context, modelStorageManager)
                    }
                }
        }
        viewModelScope.launch {
            faqRepository.loadFAQs(context)
            _faqList.value = faqRepository.getAllFAQs()
            
            knowledgeStore.loadFromAssets(context)
        }

        viewModelScope.launch {
            omniChatDao.getSessionsByModule("omni").collect { sessions ->
                _chatHistorySessions.value = sessions
            }
        }

        viewModelScope.launch {
            try {
                crossDeviceManager.networkingManager.responseFlow.collect { response ->
                    Log.d(TAG, "Desktop response received: ${response.status}")
                    onDesktopResponse(response)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Error collecting desktop responses", e)
            }
        }

        // Track successful connection of any AI engine to complete onboarding checklist row
        viewModelScope.launch {
            isAIReady.collect { ready ->
                if (ready) {
                    Log.d(TAG, "AI connection status verified as ready. Updating onboarding preferences.")
                    com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
                        .getInstance(context)
                        .hasConnectedAI = true
                }
            }
        }
    }

    // ─── Input Handling ─────────────────────────────────────

    fun onInputChanged(text: String) {
        _inputText.value = text
    }

    fun toggleExpanded() {
        _isExpanded.value = !_isExpanded.value
    }

    fun collapse() {
        _isExpanded.value = false
        _showSettings.value = false
    }

    fun clearChat() {
        chatMemory.clear()
        _messages.value = emptyList()
        _chatSessionId.value = UUID.randomUUID().toString()
        _showHistory.value = false
    }

    fun toggleHistory() {
        _showHistory.value = !_showHistory.value
        if (_showHistory.value) _showSettings.value = false
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            omniChatDao.deleteSession(sessionId)
        }
    }

    fun loadChatSession(sessionId: String) {
        viewModelScope.launch {
            val dbMessages = omniChatDao.getMessagesForSession(sessionId)
            _chatSessionId.value = sessionId
            val mappedMessages = dbMessages.map { entity ->
                OmniChatMessage(
                    id = entity.messageId,
                    text = entity.text,
                    isUser = entity.isUser,
                    mode = ResponseMode.valueOf(entity.mode),
                    timestamp = entity.timestamp,
                    actionWidget = if (!entity.isUser && entity.mode == ResponseMode.CLOUD_AI.name) {
                        val providerId = entity.actionWidgetJson?.let { json ->
                            runCatching { org.json.JSONObject(json).getString("providerHelp") }.getOrNull()
                        }
                        ProviderSupport.entries.firstOrNull { it.id == providerId }?.let { ActionWidget.ProviderHelp(it) }
                    } else null,
                    suggestedWalkthroughId = entity.suggestedWalkthroughId
                )
            }.reversed() // Reverse to match the UI's newest-first order
            
            _messages.value = mappedMessages
            
            // Rebuild memory
            chatMemory.clear()
            mappedMessages.reversed().forEach { msg ->
                if (msg.isUser) chatMemory.add(UserMessage(msg.text))
                else chatMemory.add(AiMessage(msg.text))
            }
        }
    }

    fun expand() {
        refreshInferenceMode()
        _isExpanded.value = true
        if (_inferenceMode.value == com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.SERVER_LLM) {
            llmEngine.autoConnectIfNeeded()
        }
    }

    fun updateRoute(route: String?) {
        _currentRoute.value = route
    }

    fun toggleSettings() {
        _showSettings.value = !_showSettings.value
        if (_showSettings.value) _showFAQBrowser.value = false
    }

    /**
     * Opens the settings panel pre-set to a specific inference mode.
     * Used by the smart welcome message in OmniChatbotSheet.
     */
    fun openSettingsWithMode(mode: com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode) {
        setInferenceMode(mode)
        _showSettings.value = true
        _showFAQBrowser.value = false
    }

    fun toggleFAQBrowser() {
        _showFAQBrowser.value = !_showFAQBrowser.value
        if (_showFAQBrowser.value) _showSettings.value = false
    }

    fun onFAQSelected(faq: FAQRepository.FAQ) {
        _showFAQBrowser.value = false
        addMessage(OmniChatMessage(text = faq.question, isUser = true))
        handleQAndA(faq.question, faq)
    }

    // ─── LLM Connection Management ──────────────────────────

    /**
     * Connect to a verified Agent or a trusted HTTPS server.
     * Called from the in-chat settings panel.
     */
    fun connectToServer(ipOrUrl: String) {
        llmEngine.setServerUrl(ipOrUrl)
        viewModelScope.launch {
            llmEngine.initialize()
        }
    }

    /**
     * Select which Ollama model to use for generation.
     */
    fun selectModel(modelName: String) {
        llmEngine.setModel(modelName)
    }

    /**
     * Switch inference mode between on-device SLM and server LLM.
     */
    fun setInferenceMode(mode: InferenceMode) {
        // Includes the welcome and Home shortcuts as well as the settings chips.
        _requestCloudConsent.value = mode == InferenceMode.CLOUD_API && !CloudApiConsentManager.hasConsent(context)
        if (_requestCloudConsent.value) return
        inferencePreferences.mode = mode
        _inferenceMode.value = mode
        if (mode == InferenceMode.SERVER_LLM) llmEngine.autoConnectIfNeeded()
    }

    fun finishCloudConsent(accepted: Boolean) {
        _requestCloudConsent.value = false
        if (!accepted) return
        CloudApiConsentManager.setConsent(context, true)
        setInferenceMode(InferenceMode.CLOUD_API)
    }

    fun refreshInferenceMode() {
        _inferenceMode.value = inferencePreferences.mode
    }

    // ─── Cloud API Configuration (from Omni-Chat) ───────────

    fun saveAndConnectCloudApi(
        provider: com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiProvider,
        apiKey: String, baseUrl: String, modelName: String
    ) {
        viewModelScope.launch { cloudApiEngine.saveAndConnect(provider, baseUrl, modelName, apiKey) }
    }

    // ─── Main Entry Point ───────────────────────────────────

    fun processPrompt(text: String? = null) {
        val prompt = (text ?: _inputText.value).trim()
        if (prompt.isBlank()) return

        _inputText.value = ""

        // Add user message
        addMessage(OmniChatMessage(text = prompt, isUser = true))

        // Early walkthrough check removed - now handled via Q&A appending.

        viewModelScope.launch {
            try {
                // Determine explicit routing
                var resolvedPrompt = prompt
                var forcedIntent: IntentType? = null
                
                recorderCommand(prompt)?.let { command ->
                    openRecorder(command)
                    return@launch
                }
                faqRepository.findExactQuestionMatch(prompt)?.let { faq ->
                    handleQAndA(prompt, faq)
                    return@launch
                }
                if (prompt.startsWith("/desktop ", ignoreCase = true)) {
                    resolvedPrompt = prompt.substring(9).trim()
                    forcedIntent = IntentType.CROSS_DEVICE
                }
                val result = intentClassifier.classify(resolvedPrompt)
                val finalIntent = forcedIntent ?: result.intent
                
                Log.d(TAG, "Classified: ${result.intent} (${result.confidence}), Forced: $forcedIntent -> Final: $finalIntent")

                // Update result to hold the original rawPrompt and the final chosen intent
                val finalResult = result.copy(rawPrompt = resolvedPrompt, intent = finalIntent)

                when (finalResult.intent) {
                    IntentType.DIRECT_KEY_ACTION -> handleKeyAction(finalResult)
                    IntentType.DIRECT_TOGGLE, IntentType.DEVICE_AUTOMATION -> openRecorder(finalResult.rawPrompt)
                    IntentType.SCHEDULED_ACTION -> handleScheduledAction(finalResult)
                    IntentType.CROSS_DEVICE -> handleCrossDevice(finalResult)
                    IntentType.FAQ, IntentType.Q_AND_A -> handleQAndA(finalResult.rawPrompt)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Error processing prompt", e)
                addMessage(OmniChatMessage(
                    text = "Sorry, something went wrong: ${e.message}",
                    isUser = false,
                    mode = ResponseMode.SYSTEM
                ))
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  INTENT HANDLERS
    // ═══════════════════════════════════════════════════════════

    private fun handleKeyAction(result: IntentResult) {
        val keyLabel = result.entities.keyLabel
        val textToType = result.entities.textToType

        if (textToType != null) {
            // Text input mode — type literal text
            addMessage(OmniChatMessage(
                text = "✅ Typing: \"$textToType\"",
                isUser = false,
                mode = ResponseMode.DIRECT
            ))
            // Dispatch text input via AccessibilityService or cross-device
            dispatchTextInput(textToType)
        } else if (keyLabel != null) {
            val keyCode = intentClassifier.entityExtractor.keyNameMap[keyLabel]
            if (keyCode != null) {
                addMessage(OmniChatMessage(
                    text = "✅ Pressed: $keyLabel",
                    isUser = false,
                    mode = ResponseMode.DIRECT
                ))
                dispatchKeyPress(keyCode)
            } else {
                addMessage(OmniChatMessage(
                    text = "⚠️ Unknown key: $keyLabel",
                    isUser = false,
                    mode = ResponseMode.SYSTEM
                ))
            }
        } else {
            addMessage(OmniChatMessage(
                text = "⚠️ Couldn't determine which key to press.",
                isUser = false,
                mode = ResponseMode.SYSTEM
            ))
        }
    }

    private fun handleScheduledAction(result: IntentResult) {
        val interval = result.entities.interval
        val repeatCount = result.entities.repeatCount

        if (interval == null && repeatCount == null) {
            addMessage(OmniChatMessage(
                text = "⚠️ Couldn't determine the schedule. Try: \"click next every 1 minute\"",
                isUser = false,
                mode = ResponseMode.SYSTEM
            ))
            return
        }

        val taskId = UUID.randomUUID().toString()
        val intervalMs = interval?.inWholeMilliseconds ?: 60_000L // Default: 1 min
        val keyLabel = result.entities.keyLabel

        val description = buildString {
            append("⏱️ ")
            if (keyLabel != null) append("Pressing $keyLabel")
            else append("Executing action")
            if (interval != null) append(" every ${formatDuration(intervalMs)}")
            if (repeatCount != null) append(" ($repeatCount times)")
            else append(" (until stopped)")
        }

        addMessage(OmniChatMessage(
            text = description,
            isUser = false,
            mode = ResponseMode.SCHEDULED,
            actionWidget = ActionWidget.StopButton(taskId)
        ))

        // Start the scheduled job
        val targetDevice = result.entities.targetDevice

        val job = viewModelScope.launch {
            var count = 0
            while (isActive && (repeatCount == null || count < repeatCount)) {
                count++
                Log.d(TAG, "Scheduled task $taskId: iteration $count")

                if (targetDevice != null) {
                    // Send to desktop
                    val command = buildStructuredCommand(result)
                    crossDeviceManager.networkingManager.broadcast(command)
                } else if (keyLabel != null) {
                    // Execute locally
                    val keyCode = intentClassifier.entityExtractor.keyNameMap[keyLabel]
                    if (keyCode != null) dispatchKeyPress(keyCode)
                }

                delay(intervalMs)
            }

            // Completed — update message
            addMessage(OmniChatMessage(
                text = "✅ Scheduled task completed ($count iterations)",
                isUser = false,
                mode = ResponseMode.SCHEDULED
            ))
        }

        scheduledJobs[taskId] = job
    }

    fun stopScheduledTask(taskId: String) {
        if (taskId == "semantic_engine") {
            // Historical messages may still contain a stop widget.
            removeActionWidget(taskId)
            return
        }

        scheduledJobs[taskId]?.cancel()
        scheduledJobs.remove(taskId)
        addMessage(OmniChatMessage(
            text = "⏹️ Scheduled task stopped.",
            isUser = false,
            mode = ResponseMode.SCHEDULED
        ))
    }

    private fun handleCrossDevice(result: IntentResult) {
        if (!crossDeviceManager.networkingManager.hasActiveConnections()) {
            addMessage(OmniChatMessage(
                text = "⚠️ No Desktop Agent detected. Make sure the Autonion desktop app is running and connected to the same WiFi network.",
                isUser = false,
                mode = ResponseMode.SYSTEM
            ))
            return
        }

        val device = result.entities.targetDevice ?: "desktop"

        addMessage(OmniChatMessage(
            text = "🔗 Sending to $device...",
            isUser = false,
            mode = ResponseMode.DESKTOP,
            isStreaming = true
        ))

        // Prepare and broadcast command
        val command = buildStructuredCommand(result)
        crossDeviceManager.networkingManager.broadcast(command)
    }

    private fun handleQAndA(question: String, selectedFaq: FAQRepository.FAQ? = null) {
        val session = _chatSessionId.value
        val currentMode = _inferenceMode.value
        val endpoint = when (currentMode) {
            InferenceMode.SERVER_LLM -> llmServerUrl.value
            InferenceMode.CLOUD_API -> cloudBaseUrl
            InferenceMode.LOCAL_SLM -> ""
        }
        val model = when (currentMode) {
            InferenceMode.SERVER_LLM -> llmSelectedModel.value
            InferenceMode.CLOUD_API -> cloudModelName
            InferenceMode.LOCAL_SLM -> modelStorageManager.getActiveModelPath().orEmpty()
        }
        val support = if (currentMode == InferenceMode.CLOUD_API) {
            ProviderSupport.forCloud(cloudSelectedProvider.value.id, endpoint)
        } else null
        val pending = OmniChatMessage(
            text = "Checking Autonion help…", isUser = false, mode = ResponseMode.CHAT, isStreaming = true
        )
        addMessage(pending)

        // Complete the original bubble even if another question was asked in the meantime.
        fun finish(text: String, mode: ResponseMode, suggested: String? = null) {
            if (session != _chatSessionId.value || _messages.value.none { it.id == pending.id }) return
            val widget = if (mode == ResponseMode.CLOUD_AI && support != null) ActionWidget.ProviderHelp(support) else null
            updateLastBotMessage(text, mode, actionWidget = widget, replyId = pending.id,
                suggestedWalkthroughId = getWalkthroughFeatureForPrompt(question, suggested))
            recordChatTurn(question, text)
        }

        viewModelScope.launch {
            if (selectedFaq == null && !faqRepository.isLoaded) {
                kotlinx.coroutines.withTimeoutOrNull(1500) { _faqList.first { it.isNotEmpty() } }
            }
            if (session != _chatSessionId.value) return@launch
            val faq = selectedFaq ?: faqRepository.findExactQuestionMatch(question)
            // An exact FAQ is already a trusted source. No need to wait for the document index.
            val references = if (faq != null) {
                listOf(faq.answer)
            } else {
                if (!knowledgeStore.isLoaded) {
                    kotlinx.coroutines.withTimeoutOrNull(10_000) {
                        while (!knowledgeStore.isLoaded) delay(100)
                    }
                }
                if (!knowledgeStore.isLoaded) {
                    finish("Autonion help is still loading. Please try again.", ResponseMode.SYSTEM)
                    return@launch
                }
                if (session != _chatSessionId.value) return@launch
                knowledgeStore.search(buildKnowledgeSearchQuery(question), topK = 3).map { it.text }
            }
            if (references.isEmpty()) {
                finish("I couldn't find that in Autonion help. Try asking about a feature or an automation.", ResponseMode.KNOWLEDGE)
                return@launch
            }
            fun showReference(reason: String) {
                val excerpt = faq?.answer ?: cleanKnowledgeChunk(references.first().take(1000))
                finish("$excerpt\n\n$reason", if (faq != null) ResponseMode.FAQ else ResponseMode.KNOWLEDGE)
            }
            val available = currentMode == _inferenceMode.value && when (currentMode) {
                InferenceMode.CLOUD_API -> CloudApiConsentManager.hasConsent(context) && cloudApiEngine.isConfigured
                InferenceMode.SERVER_LLM -> llmConnectionStatus.value == ServerConnectionStatus.CONNECTED &&
                    model in llmAvailableModels.value && endpoint == llmServerUrl.value && model == llmSelectedModel.value
                InferenceMode.LOCAL_SLM -> model.isNotBlank() && model == modelStorageManager.getActiveModelPath()
            }
            if (!available) {
                showReference("The selected assistant is unavailable. Showing saved help.")
                return@launch
            }

            val contextText = if (faq != null) faq.answer.take(2500)
                else references.joinToString("\n---\n") { it.take(900) }.take(2500)

            // ── Stable system prompt — identity + rules only, NEVER changes ──
            val baseSystemPrompt = buildString {
                append("/no_think\n")
                append("You are Autonion, an AI assistant built into an Android automation app.\n\n")
                append("STRICT RULES:\n")
                append(AssistantSafety.instructions)
                append("1. Answer using the reference knowledge provided for the current question. Use prior chat only to resolve follow-up references like \"it\", \"that\", or \"same\".\n")
                append("2. Do NOT add factual details that are not supported by the reference knowledge or already-stated chat context.\n")
                append("3. If the reference knowledge and already-stated chat context do NOT contain information to answer the question, say exactly: \"I don't have specific information about that in my knowledge base.\"\n")
                append("4. Do NOT make up features, capabilities, or instructions that are not explicitly described in the knowledge.\n")
                append("5. Be concise and direct. Use bullet points where appropriate.\n")
                append("6. Do NOT use <think> tags or internal reasoning. Answer immediately.\n")
                append("7. If your answer is primarily about one of these features, append the tag on a new line at the very end of your response: [WALKTHROUGH:feature_id]\n")
                append("   Available features: flow_builder, gesture_recording, semantic_automation, cross_device, visual_trigger, screen_ml, system_context, debugger\n")
                append("   IMPORTANT: Do NOT append a WALKTHROUGH tag for browser extension, extension installation, or extension setup topics. Those have no walkthrough.\n")
                append("8. Do not generate URLs. For extension downloads, distinguish the desktop and Android extensions and direct users to the relevant entry in the FAQ Library.\n")
            }

            // ── Per-query knowledge — scoped to current question only ──
            val knowledgeContext = buildString {
                append("REFERENCE KNOWLEDGE FOR THE CURRENT QUESTION ONLY:\n")
                append("(Use this knowledge to answer the current question below. ")
                append("Do NOT apply it to previous conversation topics.)\n\n")
                append(contextText)
            }

            var rawAnswer: String? = null
            var cloudFailure: String? = null
            try {
                if (currentMode == com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode.LOCAL_SLM) {
                    withContext(Dispatchers.IO) {
                        val slm = com.autonion.automationcompanion.features.semantic_automation.ml.PredictorCache.getSLMEngine(context, modelStorageManager)
                        if (slm != null) {
                            val recentConversation = buildRecentConversationContext()
                            val slmPrompt = buildString {
                                append("You are Autonion, an AI assistant for Android automation.\n")
                                append(AssistantSafety.instructions)
                                append("Answer concisely using ONLY the reference knowledge for factual details.\n")
                                append("Use recent conversation only to resolve follow-up references like \"it\", \"that\", or \"same\".\n")
                                append("If the reference knowledge does not answer the current question, say exactly: \"I don't have specific information about that in my knowledge base.\"\n\n")
                                if (recentConversation.isNotBlank()) {
                                    append("Recent conversation:\n")
                                    append(recentConversation)
                                    append("\n\n")
                                }
                                append("Reference knowledge for the current question:\n")
                                append(contextText.take(1500))
                                append("\n\nCurrent question: ")
                                append(question)
                                append("\nAnswer:")
                            }
                            val response = slm.generateChatResponse(slmPrompt)
                            if (!response.isNullOrBlank()) {
                                var content = response.trim()
                                if (content.contains("</think>")) {
                                    content = content.substringAfter("</think>").trim()
                                } else if (content.startsWith("<think>")) {
                                    content = ""
                                }
                                if (content.isNotBlank()) {
                                    rawAnswer = content
                                }
                            }
                        }
                    }
                } else {
                    // Share transport and redirect protection with the recorder and connection test.
                    val messages = mutableListOf(mapOf("role" to "system", "content" to baseSystemPrompt))
                    for (turn in chatMemory.messages()) {
                        when (turn) {
                            is UserMessage -> messages.add(mapOf("role" to "user", "content" to turn.singleText()))
                            is AiMessage -> messages.add(mapOf("role" to "assistant", "content" to turn.text()))
                        }
                    }
                    messages.add(mapOf("role" to "user", "content" to buildRagUserPrompt(question, knowledgeContext)))
                    val generated = if (currentMode == InferenceMode.CLOUD_API) {
                        cloudApiEngine.chatForQAWithHistory(messages, endpoint, model) { issue ->
                            cloudFailure = issue.description()
                        }
                    } else llmEngine.chatWithHistory(messages.map {
                        OllamaChatMessage(it.getValue("role"), it.getValue("content"))
                    }, endpoint, model)
                    rawAnswer = generated?.let { answer ->
                        when {
                            "</think>" in answer -> answer.substringAfter("</think>").trim()
                            answer.trimStart().startsWith("<think>") -> null
                            else -> answer.trim()
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Q&A generation failed (${e.javaClass.simpleName})")
            }

            // Parse [WALKTHROUGH:feature_id] tag from the LLM response.
            val walkthroughTagRegex = Regex("""\[WALKTHROUGH:(\w+)]""")
            val bareTagRegex = Regex("""\[(flow_builder|gesture_recording|semantic_automation|cross_device|visual_trigger|screen_ml|system_context|debugger)]""")
            val tagMatch = rawAnswer?.let { walkthroughTagRegex.find(it) }
            val bareTagMatch = rawAnswer?.let { bareTagRegex.find(it) }
            val llmSuggestedFeature = tagMatch?.groupValues?.get(1)
                ?: bareTagMatch?.groupValues?.get(1)

            // Strip both tag formats from the displayed answer
            val answer = rawAnswer
                ?.let { walkthroughTagRegex.replace(it, "") }
                ?.let { bareTagRegex.replace(it, "") }
                ?.trim()

            if (!answer.isNullOrBlank() && AssistantSafety.canDisplay(answer)) {
                val mode = when (currentMode) {
                    InferenceMode.LOCAL_SLM -> ResponseMode.ON_DEVICE_AI
                    InferenceMode.SERVER_LLM -> ResponseMode.OLLAMA_AI
                    InferenceMode.CLOUD_API -> ResponseMode.CLOUD_AI
                }
                finish(answer, mode, llmSuggestedFeature)
            } else if (!answer.isNullOrBlank()) {
                showReference("The assistant’s reply failed the safety check. Showing saved help.")
            } else {
                showReference((cloudFailure ?: "The assistant didn’t return an answer.") + " Showing saved help.")
            }
        }
    }

    /**
     * Cleans up a raw knowledge chunk for display as a fallback answer.
     * Removes excessive markdown formatting, normalizes whitespace,
     * and truncates cleanly at sentence boundaries.
     */
    private fun cleanKnowledgeChunk(raw: String, maxLength: Int = 600): String {
        var text = raw.trim()
        // Remove markdown headers (## title)
        text = text.replace(Regex("^#{1,4}\\s+", RegexOption.MULTILINE), "")
        // Collapse multiple newlines into double newline
        text = text.replace(Regex("\n{3,}"), "\n\n")
        // Clean up bullet formatting: normalize "- " to "• "
        text = text.replace(Regex("^-\\s+", RegexOption.MULTILINE), "• ")
        // Remove stray markdown bold/italic artifacts leaving broken text
        text = text.replace(Regex("\\*{2,}"), "")

        if (text.length <= maxLength) return text

        // Truncate at last sentence boundary before maxLength
        val truncated = text.take(maxLength)
        val lastPeriod = truncated.lastIndexOf('.')
        val lastNewline = truncated.lastIndexOf('\n')
        val cutPoint = maxOf(lastPeriod, lastNewline)

        return if (cutPoint > maxLength / 2) {
            truncated.substring(0, cutPoint + 1).trim() + "\n\n…"
        } else {
            truncated.trim() + "…"
        }
    }

    private fun buildRagUserPrompt(question: String, knowledgeContext: String): String {
        return buildString {
            append(knowledgeContext)
            append("\n\nCURRENT QUESTION:\n")
            append(question.trim())
            append("\n\nAnswer directly using the reference knowledge.")
        }
    }

    private fun buildKnowledgeSearchQuery(question: String): String {
        if (!isContextualFollowUp(question)) return question

        val recentConversation = buildRecentConversationContext(
            maxMessages = 6,
            maxCharsPerMessage = 220
        )

        return if (recentConversation.isBlank()) {
            question
        } else {
            "$recentConversation\nCurrent question: $question"
        }
    }

    private fun isContextualFollowUp(question: String): Boolean {
        val lower = question.lowercase().trim()
        val tokens = lower
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val contextualTerms = setOf(
            "it", "its", "that", "this", "they", "them", "those", "these",
            "same", "above", "previous", "earlier", "also", "too"
        )

        return tokens.any { it in contextualTerms } ||
            lower.startsWith("what about") ||
            lower.startsWith("how about") ||
            lower.startsWith("and ") ||
            lower.startsWith("also ")
    }

    private fun buildRecentConversationContext(
        maxMessages: Int = 6,
        maxCharsPerMessage: Int = 280
    ): String {
        return chatMemory.messages()
            .takeLast(maxMessages)
            .mapNotNull { msg ->
                when (msg) {
                    is UserMessage -> {
                        val text = msg.singleText().trim()
                        if (text.isBlank()) null else "User: ${text.take(maxCharsPerMessage)}"
                    }
                    is AiMessage -> {
                        val text = msg.text().trim()
                        if (text.isBlank()) null else "Assistant: ${text.take(maxCharsPerMessage)}"
                    }
                    else -> null
                }
            }
            .joinToString("\n")
    }

    private fun getWalkthroughFeatureForPrompt(
        prompt: String,
        llmSuggestedFeature: String? = null
    ): String? {
        return if (FeatureMatcher.isExcludedFromWalkthrough(prompt)) {
            null
        } else {
            FeatureMatcher.matchFeature(prompt) ?: llmSuggestedFeature
        }
    }

    private fun recordChatTurn(userText: String, assistantText: String) {
        val cleanedUserText = userText.trim()
        val cleanedAssistantText = stripMarkdown(assistantText).trim()
        if (cleanedUserText.isBlank() || cleanedAssistantText.isBlank()) return

        chatMemory.add(UserMessage(cleanedUserText.take(800)))
        chatMemory.add(AiMessage(cleanedAssistantText.take(1200)))
    }

    // ═══════════════════════════════════════════════════════════
    //  TWO-WAY COMMUNICATION
    // ═══════════════════════════════════════════════════════════

    /**
     * Called when a response is received from the Desktop agent.
     * Updates the chat with the response message.
     */
    fun onDesktopResponse(response: PromptResponse) {
        val mode = ResponseMode.DESKTOP

        // Deduplicate terminal statuses (completed/failed) per transaction
        if (response.status == ResponseStatus.COMPLETED || response.status == ResponseStatus.FAILED) {
            if (completedTransactions.contains(response.transactionId)) {
                Log.d(TAG, "Skipping duplicate ${response.status} for txn=${response.transactionId}")
                return
            }
            completedTransactions.add(response.transactionId)
            // Cap at 50 to prevent memory leak
            if (completedTransactions.size > 50) {
                completedTransactions.remove(completedTransactions.first())
            }
        }

        val emoji = when (response.status) {
            ResponseStatus.STARTED -> "🔗"
            ResponseStatus.IN_PROGRESS -> "⏳"
            ResponseStatus.COMPLETED -> "✅"
            ResponseStatus.FAILED -> "❌"
            ResponseStatus.SCHEDULED -> "⏱️"
            ResponseStatus.CANCELLED -> "⏹️"
        }

        val text = when {
            response.status == ResponseStatus.FAILED && response.message.contains("browser", ignoreCase = true) -> {
                "❌ Browser automation failed.\n\n" +
                "🔧 Troubleshooting:\n" +
                "• Make sure the Autonion Extension is installed and enabled in your browser\n" +
                "• Ensure the browser is open and running\n" +
                "• Try refreshing the extension or restarting the browser"
            }
            response.status == ResponseStatus.FAILED && response.message.contains("extension", ignoreCase = true) -> {
                "❌ Could not connect to the browser extension.\n\n" +
                "🔧 Steps to fix:\n" +
                "• Open Chrome/Edge and check that the Autonion Extension is enabled\n" +
                "• Click the extension icon to verify it shows \"Connected\"\n" +
                "• Restart the browser if the issue persists"
            }
            response.status == ResponseStatus.FAILED -> "$emoji ${response.message}"
            else -> "$emoji ${response.message}"
        }

        // Only handle desktop responses that were initiated by Omni-Chat.
        // Cross-device responses are handled by the PromptViewModel — ignore here.
        val isOmniInitiated = sentTransactionIds.contains(response.transactionId)
        if (!isOmniInitiated) {
            return  // Not our transaction — don't show or persist
        }

        when (response.status) {
            ResponseStatus.IN_PROGRESS -> updateLastBotMessage(text, mode)
            else -> addMessage(OmniChatMessage(text = text, isUser = false, mode = mode))
        }

        // Clean up finished transactions
        if (response.status == ResponseStatus.COMPLETED || response.status == ResponseStatus.FAILED || response.status == ResponseStatus.CANCELLED) {
            sentTransactionIds.remove(response.transactionId)
        }
    }

    // ═══════════════════════════════════════════════════════════
    //  ACTION DISPATCHERS
    // ═══════════════════════════════════════════════════════════

    private fun dispatchKeyPress(keyCode: Int) {
        try {
            // Use the AccessibilityService to inject the key event
            val service = com.autonion.automationcompanion.AccessibilityRouter.getService()
            if (service != null) {
                val downEvent = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
                val upEvent = KeyEvent(KeyEvent.ACTION_UP, keyCode)
                // Note: dispatchKeyEvent might need to be called on the UI thread
                // or via the service's own mechanism
                service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                Log.d(TAG, "Dispatched key press: ${KeyEvent.keyCodeToString(keyCode)}")
            } else {
                Log.w(TAG, "AccessibilityService not available for key dispatch")
                // Fallback: send as cross-device command if desktop is connected
                if (crossDeviceManager.networkingManager.let { true }) {
                    val command = mapOf(
                        "type" to "key_press",
                        "keyCode" to keyCode,
                        "keyName" to KeyEvent.keyCodeToString(keyCode)
                    )
                    crossDeviceManager.networkingManager.broadcast(command)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Key dispatch failed", e)
        }
    }

    private fun dispatchTextInput(text: String) {
        try {
            val service = com.autonion.automationcompanion.AccessibilityRouter.getService()
            if (service != null) {
                // Find focused text field and set text
                val rootNode = service.rootInActiveWindow
                val focusedNode = rootNode?.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT)
                if (focusedNode != null) {
                    val arguments = android.os.Bundle()
                    arguments.putCharSequence(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        text
                    )
                    focusedNode.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
                    focusedNode.recycle()
                }
                rootNode?.recycle()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Text input failed", e)
        }
    }

    private fun openRecorder(command: String) {
        try {
            val intent = Intent(
                context,
                com.autonion.automationcompanion.features.semantic_automation.ui.SemanticAutomationActivity::class.java
            ).apply {
                putExtra("command", command)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            addMessage(OmniChatMessage(text = "Opened Flow Builder. Choose the app and confirm each tap to record it.",
                isUser = false, mode = ResponseMode.SYSTEM))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Failed to launch semantic automation", e)
            addMessage(OmniChatMessage(
                text = "❌ Failed to start automation: ${e.message}",
                isUser = false,
                mode = ResponseMode.SYSTEM
            ))
        }
    }

    private fun buildStructuredCommand(result: IntentResult): Any {
        val txnId = UUID.randomUUID().toString()
        sentTransactionIds.add(txnId) // Track so we persist responses for this transaction
        // Cap at 50 to prevent memory leak
        if (sentTransactionIds.size > 50) sentTransactionIds.remove(sentTransactionIds.first())

        // Add structured intent data so Desktop can skip LLM for simple actions
        if (result.intent == IntentType.DIRECT_KEY_ACTION) {
            return mapOf(
                "type" to "key_press",
                "transactionId" to txnId,
                "keyName" to result.entities.keyLabel,
                "keyCode" to result.entities.keyName
            )
        }

        if (result.intent == IntentType.SCHEDULED_ACTION) {
            return mapOf(
                "type" to "schedule",
                "transactionId" to txnId,
                "action" to mapOf(
                "keyName" to result.entities.keyLabel,
                "keyCode" to result.entities.keyName
                ),
                "intervalMs" to result.entities.interval?.inWholeMilliseconds,
                "repeatCount" to result.entities.repeatCount
            )
        }

        val contextSummary = chatMemory.messages().takeLast(6).joinToString("\n") { msg ->
            when (msg) {
                is SystemMessage -> "system: ${msg.text().take(240)}"
                is UserMessage -> "user: ${msg.singleText().take(240)}"
                is AiMessage -> "assistant: ${msg.text().take(240)}"
                else -> msg.toString().take(240)
            }
        }.ifBlank { null }

        // Build structured conversation history for richer cross-device context.
        // Desktop agent uses this to understand multi-turn references like
        // "type hello in it" (where "it" = the app opened in a prior turn).
        val conversationHistory = chatMemory.messages().takeLast(10).mapNotNull { msg ->
            when (msg) {
                is UserMessage -> mapOf("role" to "user", "content" to msg.singleText().take(500))
                is AiMessage -> mapOf("role" to "assistant", "content" to msg.text().take(500))
                else -> null
            }
        }

        return AgentRequest(
            transactionId = txnId,
            prompt = result.rawPrompt,
            timestamp = System.currentTimeMillis(),
            target = result.entities.targetDevice ?: "desktop",
            context = contextSummary,
            conversationHistory = conversationHistory,
            agentContext = AgentRequestContext(
                conversationSummary = contextSummary,
                preferredModelMode = "desktop_default",
                origin = "omni_chat"
            )
        )
    }

    // ═══════════════════════════════════════════════════════════
    //  MESSAGE MANAGEMENT
    // ═══════════════════════════════════════════════════════════

    private fun persistSessionAndMessage(message: OmniChatMessage) {
        viewModelScope.launch {
            val sessionId = _chatSessionId.value
            val currentMessages = _messages.value
            
            val sessionEntity = OmniChatSessionEntity(
                sessionId = sessionId,
                title = currentMessages.lastOrNull { it.isUser }?.text?.take(30) ?: "New Chat",
                timestamp = System.currentTimeMillis(),
                previewText = message.text.take(50)
            )
            omniChatDao.upsertSession(sessionEntity)
            
            val messageEntity = OmniChatMessageEntity(
                messageId = message.id,
                sessionId = sessionId,
                text = message.text,
                isUser = message.isUser,
                mode = message.mode.name,
                timestamp = message.timestamp,
                actionWidgetJson = (message.actionWidget as? ActionWidget.ProviderHelp)?.let {
                    org.json.JSONObject().put("providerHelp", it.provider.id).toString()
                },
                suggestedWalkthroughId = message.suggestedWalkthroughId
            )
            omniChatDao.insertMessage(messageEntity)
        }
    }

    private fun addMessage(message: OmniChatMessage) {
        val cleaned = if (!message.isUser) message.copy(text = stripMarkdown(message.text)) else message
        val current = _messages.value.toMutableList()
        current.add(0, cleaned) // Newest first (for reverseLayout)
        _messages.value = current
        persistSessionAndMessage(cleaned)
    }


    private fun updateLastBotMessage(
        text: String, 
        mode: ResponseMode, 
        streaming: Boolean = false,
        actionWidget: ActionWidget? = null,
        clearWidget: Boolean = false,
        suggestedWalkthroughId: String? = null,
        replyId: String? = null
    ) {
        val cleanedText = stripMarkdown(text)
        val current = _messages.value.toMutableList()
        val lastBotIdx = current.indexOfFirst { !it.isUser && (replyId == null || it.id == replyId) }
        if (replyId != null && lastBotIdx < 0) return
        if (lastBotIdx >= 0) {
            current[lastBotIdx] = current[lastBotIdx].copy(
                text = cleanedText,
                mode = mode,
                isStreaming = streaming,
                actionWidget = if (clearWidget) null else actionWidget ?: current[lastBotIdx].actionWidget,
                suggestedWalkthroughId = suggestedWalkthroughId ?: current[lastBotIdx].suggestedWalkthroughId
            )
            _messages.value = current
            persistSessionAndMessage(current[lastBotIdx])
        } else {
            val msg = OmniChatMessage(
                text = cleanedText, 
                isUser = false, 
                mode = mode, 
                isStreaming = streaming,
                actionWidget = actionWidget,
                suggestedWalkthroughId = suggestedWalkthroughId
            )
            addMessage(msg)
        }
    }

    /** Strip common markdown formatting so chat bubbles show clean plaintext. */
    private fun stripMarkdown(text: String): String {
        return text
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")   // **bold**
            .replace(Regex("__(.+?)__"), "$1")             // __bold__
            .replace(Regex("\\*(.+?)\\*"), "$1")           // *italic*
            .replace(Regex("_(.+?)_"), "$1")               // _italic_
            .replace(Regex("~~(.+?)~~"), "$1")             // ~~strikethrough~~
            .replace(Regex("^#{1,6}\\s+", RegexOption.MULTILINE), "") // # headings
            .replace(Regex("`(.+?)`"), "$1")               // `inline code`
    }

    private fun removeActionWidget(taskId: String) {
        val current = _messages.value.toMutableList()
        val idx = current.indexOfFirst { !it.isUser && (it.actionWidget as? ActionWidget.StopButton)?.taskId == taskId }
        if (idx >= 0) {
            current[idx] = current[idx].copy(actionWidget = null)
            _messages.value = current
        }
    }

    private fun formatDuration(ms: Long): String = when {
        ms < 60_000 -> "${ms / 1000}s"
        ms < 3_600_000 -> "${ms / 60_000}m"
        else -> "${ms / 3_600_000}h"
    }

    // ═══════════════════════════════════════════════════════════
    //  COMPANION WALKTHROUGH
    // ═══════════════════════════════════════════════════════════

    /** Tracks whether the current walkthrough was started from Omni-Chat UI */
    private var _walkthroughFromOmniChat = false

    /**
     * Start a guided walkthrough for the given feature.
     * Collapses the chat sheet and navigates to the feature's first screen.
     */
    fun startWalkthrough(featureId: String, fromOmniChat: Boolean = false) {
        val script = WalkthroughRegistry.getScript(featureId)
        if (script == null) {
            if (fromOmniChat) {
                addMessage(OmniChatMessage(
                    text = "Sorry, I don't have a guided walkthrough for that feature yet.",
                    isUser = false,
                    mode = ResponseMode.SYSTEM
                ))
            }
            return
        }

        _activeWalkthrough.value = script
        _currentStepIndex.value = 0
        _walkthroughFromOmniChat = fromOmniChat
        collapse() // Hide the chat sheet

        // Only add companion message if started from Omni-Chat,
        // not when triggered from a feature's own info button.
        if (fromOmniChat) {
            addMessage(OmniChatMessage(
                text = "\uD83E\uDDED Starting guided walkthrough: ${script.featureName}\n${script.description}",
                isUser = false,
                mode = ResponseMode.COMPANION
            ))
        }

        // Navigate to the first step's route — but only if we're not already there.
        // Without this check, pressing the walkthrough icon from inside the feature
        // re-pushes the same route, causing an abrupt slide-in animation.
        val firstStep = script.steps.firstOrNull()
        firstStep?.targetRoute?.let { route ->
            val current = _currentRoute.value
            if (current == null || !current.contains(route.substringAfterLast("/"))) {
                _navigationEvent.tryEmit(route)
            }
        }

        Log.d(TAG, "Walkthrough started: ${script.featureId} (${script.steps.size} steps)")
    }

    /** Advance to the next walkthrough step. */
    fun nextWalkthroughStep() {
        val script = _activeWalkthrough.value ?: return
        val nextIndex = _currentStepIndex.value + 1
        if (nextIndex >= script.steps.size) {
            // Reached the end
            dismissWalkthrough()
            return
        }
        _currentStepIndex.value = nextIndex

        // Navigate if the step has a target route and we're not already there
        script.steps[nextIndex].targetRoute?.let { route ->
            val current = _currentRoute.value
            if (current == null || !current.contains(route.substringAfterLast("/"))) {
                _navigationEvent.tryEmit(route)
            }
        }
    }

    /** Go back to the previous walkthrough step. */
    fun previousWalkthroughStep() {
        val currentIndex = _currentStepIndex.value
        if (currentIndex > 0) {
            _currentStepIndex.value = currentIndex - 1

            val script = _activeWalkthrough.value ?: return
            script.steps[currentIndex - 1].targetRoute?.let { route ->
                val current = _currentRoute.value
                if (current == null || !current.contains(route.substringAfterLast("/"))) {
                    _navigationEvent.tryEmit(route)
                }
            }
        }
    }

    /** Dismiss the active walkthrough and return to normal mode. */
    fun dismissWalkthrough() {
        val wasActive = _activeWalkthrough.value != null
        val wasFromOmniChat = _walkthroughFromOmniChat
        _activeWalkthrough.value = null
        _currentStepIndex.value = 0
        _walkthroughFromOmniChat = false

        if (wasActive && wasFromOmniChat) {
            addMessage(OmniChatMessage(
                text = "Walkthrough complete! Feel free to ask me anything else. \uD83D\uDE0A",
                isUser = false,
                mode = ResponseMode.COMPANION
            ))
            Log.d(TAG, "Walkthrough dismissed (from Omni-Chat)")
        } else if (wasActive) {
            Log.d(TAG, "Walkthrough dismissed (from feature)")
        }
    }

    override fun onCleared() {
        super.onCleared()
        // Cancel all scheduled tasks
        scheduledJobs.values.forEach { it.cancel() }
        scheduledJobs.clear()
    }
}

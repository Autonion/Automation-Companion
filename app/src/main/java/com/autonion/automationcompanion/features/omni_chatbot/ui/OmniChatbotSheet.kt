package com.autonion.automationcompanion.features.omni_chatbot.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import com.autonion.automationcompanion.features.semantic_automation.ml.OllamaEndpoint
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.autonion.automationcompanion.features.semantic_automation.ui.OllamaAgentPicker
import com.autonion.automationcompanion.features.semantic_automation.ui.OllamaLanNotice
import com.autonion.automationcompanion.features.semantic_automation.ui.rememberOllamaLanRequest
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import com.autonion.automationcompanion.ui.ROUTE_HOME
import com.autonion.automationcompanion.ui.AutomationRoutes
import com.autonion.automationcompanion.ui.separatingFold
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.window.layout.FoldingFeature
import com.autonion.automationcompanion.ui.components.HomeIcon
import com.autonion.automationcompanion.ui.components.AmbientMotionBox
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalUriHandler
import android.util.Patterns
import com.autonion.automationcompanion.features.omni_chatbot.OmniChatbotViewModel
import com.autonion.automationcompanion.features.omni_chatbot.recorderCommand
import com.autonion.automationcompanion.features.omni_chatbot.knowledge.FAQRepository
import com.autonion.automationcompanion.features.omni_chatbot.model.*
import com.autonion.automationcompanion.features.semantic_automation.ml.ServerConnectionStatus
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiConnectionStatus
import com.autonion.automationcompanion.features.semantic_automation.ml.CLOUD_API_PROVIDERS
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import com.autonion.automationcompanion.features.semantic_automation.ui.rememberModelSetupLauncher
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.semantic_automation.ui.CloudModelLookup
import com.autonion.automationcompanion.features.semantic_automation.ui.CloudApiDisclaimerDialog
import com.autonion.automationcompanion.ui.components.ChatHistoryPanel
import com.autonion.automationcompanion.ui.components.YouTubeTutorials
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Date

// ─── Colors ──────────────────────────────────────────────
private val AccentPurple = Color(0xFF7C4DFF)
private val AccentBlue = Color(0xFF448AFF)
private val AccentGreen = Color(0xFF48C9B0)
private val AccentRed = Color(0xFFFF6B6B)
private val AccentOrange = Color(0xFFFF9800)
private val CardGlass = Color(0xFF1A1D2E)
private val UserBubbleGrad = listOf(AccentPurple, AccentBlue)
private val SystemBubbleBg = Color(0xFF1E2030)

/**
 * CompositionLocal that provides the walkthrough trigger to any feature screen.
 * Consume it with: val startWalkthrough = LocalStartWalkthrough.current
 */
val LocalStartWalkthrough = compositionLocalOf<(String) -> Unit> { {} }

/**
 * Global Omni-Chatbot overlay.
 * Home opens the sheet from its pinned header. Avoid floating over other primary actions.
 *
 * @param viewModel The shared OmniChatbotViewModel
 * @param currentRoute The current navigation route (for contextual FAQs)
 * @param onNavigate Callback to trigger navigation (consumed from ViewModel events)
 * @param content The actual app content (NavHost)
 */
@Composable
fun OmniChatbotScaffold(
    viewModel: OmniChatbotViewModel,
    currentRoute: String?,
    onNavigate: (String) -> Unit = {},
    content: @Composable () -> Unit
) {
    val isExpanded by viewModel.isExpanded.collectAsState()
    val walkthrough by viewModel.activeWalkthrough.collectAsState()
    val stepIndex by viewModel.currentStepIndex.collectAsState()
    val isWalkthroughActive = walkthrough != null

    // Routes where the FAB should be hidden (they have their own bottom input bars / FABs)
    val hideFabRoutes = setOf(
        "feature/semantic_automation",
        "feature/cross_device_automation",
        "feature/flow_builder",
        "feature/gesture_recording_playback",
        "feature/screen_understanding_using_on_device_ml",
        "feature/visual_trigger",
        AutomationRoutes.SYSTEM_CONTEXT,
        AutomationRoutes.DEBUGGER,
        AutomationRoutes.SETTINGS,
        ROUTE_HOME,
        "onboarding"
    )
    val shouldHideFab = hideFabRoutes.any { currentRoute?.contains(it) == true }
    val shouldShowFab = !isExpanded && !isWalkthroughActive && !shouldHideFab

    // Observe navigation events from ViewModel (for walkthrough navigation)
    LaunchedEffect(Unit) {
        viewModel.navigationEvent.collect { route ->
            onNavigate(route)
        }
    }

    LaunchedEffect(currentRoute) {
        viewModel.updateRoute(currentRoute)
    }

    // Handle back button when the sheet is expanded
    BackHandler(enabled = isExpanded) {
        viewModel.collapse()
    }

    AmbientMotionBox(modifier = Modifier.fillMaxSize()) {
        // ── App Content (with walkthrough trigger available to all screens) ──
        CompositionLocalProvider(
            LocalStartWalkthrough provides { featureId -> viewModel.startWalkthrough(featureId, fromOmniChat = false) }
        ) {
            content()
        }

        // ── FAB (visible when chatbot is collapsed and not on blocked routes) ──
        AnimatedVisibility(
            visible = shouldShowFab,
            enter = scaleIn(spring(dampingRatio = 0.5f)) + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(16.dp)
        ) {
            IconButton({ viewModel.expand() }, Modifier.size(56.dp)) { ChatBadge(56.dp) }
        }

        // ── Bottom Sheet (visible when expanded) ──
        AnimatedVisibility(
            visible = isExpanded,
            enter = EnterTransition.None,
            exit = ExitTransition.None,
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            ChatOverlay(viewModel, onNavigate)
        }

        // ── Companion Floating Widget (visible during walkthroughs) ──
        if (isWalkthroughActive && !isExpanded) {
            walkthrough?.let { script ->
                CompanionFloatingBar(
                    walkthrough = script,
                    stepIndex = stepIndex,
                    onPrevious = { viewModel.previousWalkthroughStep() },
                    onNext = { viewModel.nextWalkthroughStep() },
                    onDismiss = { viewModel.dismissWalkthrough() }
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// Keep the sheet in a single pane, even when the hinge is off centre.
@Composable
private fun AnimatedVisibilityScope.ChatOverlay(viewModel: OmniChatbotViewModel, onNavigate: (String) -> Unit) {
    val hinge = separatingFold()
    val hidden by transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) tween(350) else tween(260) },
        label = "Omni-Chat slide"
    ) { if (it == EnterExitState.Visible) 0f else 1f }
    val threshold = with(LocalDensity.current) { 50.dp.toPx() }
    var dragY by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var rebound by remember { mutableStateOf<Job?>(null) }
    fun returnToRest() {
        rebound?.cancel()
        rebound = scope.launch {
            animate(dragY, 0f, animationSpec = tween(180, easing = LinearOutSlowInEasing)) { y, _ -> dragY = y }
        }
    }
    val headerDrag = Modifier.pointerInput(threshold) {
        detectVerticalDragGestures(
            onDragStart = { rebound?.cancel() },
            onVerticalDrag = { change, delta ->
                change.consume()
                dragY = (dragY + delta).coerceAtLeast(0f)
            },
            onDragEnd = { if (dragY > threshold) viewModel.collapse() else returnToRest() },
            onDragCancel = ::returnToRest
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize()
            .graphicsLayer { alpha = (1f - hidden) * (1f - dragY / size.height).coerceIn(0f, 1f) }
            .background(Color(0x55040A20))
            .clickable(remember { MutableInteractionSource() }, null) { viewModel.collapse() })
        val vertical = hinge?.orientation == FoldingFeature.Orientation.VERTICAL
        val horizontal = hinge?.orientation == FoldingFeature.Orientation.HORIZONTAL
        val density = LocalDensity.current
        val width = if (vertical) with(density) { hinge.bounds.left.toDp() } else maxWidth
        val height = if (horizontal) with(density) { hinge.bounds.top.toDp() } else maxHeight
        val imeHeight = with(density) { WindowInsets.ime.getBottom(density).toDp() }
        val keyboard = imeHeight > 0.dp
        val belowSheet = (maxHeight - height).coerceAtLeast(0.dp)
        val align = when {
            vertical -> androidx.compose.ui.AbsoluteAlignment.BottomLeft
            horizontal -> Alignment.TopCenter
            else -> Alignment.BottomCenter
        }
        Box(Modifier.align(align).width(width.coerceIn(1.dp, maxWidth))
            .height(height.coerceIn(1.dp, maxHeight))
            .consumeWindowInsets(PaddingValues(bottom = belowSheet))
            .imePadding().clipToBounds(), Alignment.BottomCenter) {
            val full = height < 680.dp || keyboard
            val visible = height - (imeHeight - belowSheet).coerceAtLeast(0.dp)
            Box(Modifier.widthIn(max = 540.dp).fillMaxWidth().fillMaxHeight(if (full) 1f else .88f)
                .graphicsLayer {
                    // Keep the release position and slide only the remaining distance.
                    val pulled = dragY.coerceAtMost(size.height)
                    translationY = pulled + (size.height - pulled) * hidden
                }
                .then(if (full) Modifier.statusBarsPadding() else Modifier)) {
                OmniChatSheet(viewModel, onNavigate, headerDrag, compact = full, editing = keyboard, short = visible < 240.dp)
            }
        }
    }
}

private enum class ChatPage { Messages, Models }

@Composable
private fun OmniChatSheet(
    viewModel: OmniChatbotViewModel, onNavigate: (String) -> Unit,
    headerDrag: Modifier, compact: Boolean, editing: Boolean, short: Boolean
) {
    var page by rememberSaveable { mutableStateOf(ChatPage.Messages) }
    var selectedTab by rememberSaveable { mutableIntStateOf(1) }
    val sheetBg = panels.sheet

    val messages by viewModel.messages.collectAsState()
    val inputText by viewModel.inputText.collectAsState()
    val showSettings by viewModel.showSettings.collectAsState()
    val listState = rememberLazyListState()

    // Auto-scroll to the newest message when list grows or streaming text updates
    LaunchedEffect(messages.size, messages.firstOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    val faqList by viewModel.faqList.collectAsState()

    val showHistory by viewModel.showHistory.collectAsState()
    val chatHistorySessions by viewModel.chatHistorySessions.collectAsState()
    val openFlow = {
        viewModel.collapse()
        onNavigate(AutomationRoutes.FLOW_BUILDER)
    }
    BackHandler {
        when {
            showSettings -> viewModel.toggleSettings()
            showHistory -> viewModel.toggleHistory()
            page == ChatPage.Models -> page = ChatPage.Messages
            else -> viewModel.collapse()
        }
    }

    val density = LocalDensity.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = sheetBg,
        tonalElevation = 8.dp,
        shadowElevation = 16.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(panels.soft.copy(.11f), Color.Transparent), endY = with(density) { 230.dp.toPx() }))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))) {
            // Make room for the composer when the keyboard fills a landscape window.
            if (!short || !editing) Box(Modifier.fillMaxWidth().then(headerDrag)) {
                ChatSheetHeader(
                    onClose = { viewModel.collapse() },
                    onSettingsClick = {
                        if (showHistory) viewModel.toggleHistory()
                        if (showSettings) viewModel.toggleSettings()
                        else page = if (page == ChatPage.Models) ChatPage.Messages else ChatPage.Models
                    },
                    onNewChatClick = {
                        if (showSettings) viewModel.toggleSettings()
                        page = ChatPage.Messages
                        selectedTab = 1
                        viewModel.clearChat()
                    },
                    onHistoryClick = {
                        selectedTab = 1
                        page = ChatPage.Messages
                        viewModel.toggleHistory()
                    }
                )
            }

            if (showSettings) {
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    LLMSettingsPanel(viewModel)
                }
                return@Column
            }
            if (page == ChatPage.Models) {
                AssistantPicker(
                    canAsk = viewModel.canAskAssistant.collectAsState().value,
                    onBack = { page = ChatPage.Messages },
                    onChoose = { viewModel.openSettingsWithMode(it) }
                )
                return@Column
            }
            val isAIReady by viewModel.canAskAssistant.collectAsState()
            val verified by viewModel.isAIReady.collectAsState()
            val slmLoadState by viewModel.slmLoadState.collectAsState()
            val currentInferenceMode by viewModel.inferenceMode.collectAsState()
            val serverModel by viewModel.llmSelectedModel.collectAsState()
            val model = when (currentInferenceMode) {
                InferenceMode.SERVER_LLM -> "Desktop · $serverModel"
                InferenceMode.CLOUD_API -> "Cloud · " + viewModel.cloudModelName
                InferenceMode.LOCAL_SLM -> "On device · Local SLM"
            }
            if (!editing) Box(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                PanelTabs(listOf("FAQ", "Chat"), selectedTab) { selectedTab = it }
            }

            // ── Tabbed Content ──
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        fadeIn(tween(250)) + slideInHorizontally(
                            tween(250),
                            initialOffsetX = { if (targetState > initialState) it / 4 else -it / 4 }
                        ) togetherWith fadeOut(tween(200))
                    },
                    label = "OmniTabContent",
                    modifier = Modifier.fillMaxSize()
                ) { tab ->
                    when (tab) {
                        0 -> {
                            // ── FAQ Tab ──
                            FAQBrowserUI(
                                faqList = faqList,
                                openFlow = openFlow,
                                isAIReady = isAIReady,
                                onFAQSelected = { faq ->
                                    if (isAIReady) {
                                        viewModel.onFAQSelected(faq)
                                        selectedTab = 1 // Switch to Chat only when LLM available
                                    }
                                    // Opening an FAQ only expands its local text. Asking the model is explicit.
                                }
                            )
                        }
                        1 -> {
                            // ── Chat Tab ──
                            Column(modifier = Modifier.fillMaxSize()) {
                                // ── Messages ──
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (messages.isEmpty() && editing) {
                                        TextButton(onClick = { page = ChatPage.Models }) {
                                            Text(when {
                                                verified -> model
                                                isAIReady -> "$model · Unverified"
                                                else -> "Connect an assistant"
                                            }, color = panels.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    } else if (messages.isEmpty()) {
                                        ChatWelcome(
                                            canAsk = isAIReady, verified = verified, model = model, compact = compact,
                                            status = if (currentInferenceMode == InferenceMode.LOCAL_SLM) slmLoadState.label else null,
                                            onModels = { page = ChatPage.Models },
                                            onBrowse = { selectedTab = 0 }, onFlow = openFlow,
                                            suggest = viewModel::onInputChanged
                                        )
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = 12.dp),
                                            state = listState,
                                            reverseLayout = true,
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            contentPadding = PaddingValues(vertical = 8.dp)
                                        ) {
                                            items(messages, key = { it.id }) { message ->
                                                ChatBubble(
                                                    message = message,
                                                    onStopTask = { taskId -> viewModel.stopScheduledTask(taskId) },
                                                    onStartWalkthrough = { featureId -> viewModel.startWalkthrough(featureId, fromOmniChat = true) }
                                                )
                                            }
                                        }
                                    }
                                }

                                // ── Input Bar ──
                                ChatInputBar(
                                    value = inputText,
                                    onValueChange = { viewModel.onInputChanged(it) },
                                    onSend = { viewModel.processPrompt() },
                                    isAIReady = isAIReady
                                )
                            }
                        }
                    }
                }

                // ── History Panel Overlay ──
                androidx.compose.animation.AnimatedVisibility(
                    visible = showHistory,
                    enter = fadeIn(tween(200)) + slideInHorizontally(tween(300)) { -it },
                    exit = fadeOut(tween(200)) + slideOutHorizontally(tween(250)) { -it }
                ) {
                    ChatHistoryPanel(
                        sessions = chatHistorySessions,
                        onSessionClick = { session ->
                            viewModel.loadChatSession(session.sessionId)
                            viewModel.toggleHistory()
                        },
                        onDeleteSession = { viewModel.deleteSession(it.sessionId) },
                        onClose = { viewModel.toggleHistory() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatSheetHeader(
    onClose: () -> Unit, onSettingsClick: () -> Unit, onNewChatClick: () -> Unit, onHistoryClick: () -> Unit
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.padding(vertical = 8.dp).size(46.dp, 4.dp).background(panels.muted.copy(.55f), CircleShape))
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Omni-Chat", Modifier.weight(1f), color = panels.ink, fontWeight = FontWeight.Bold,
                fontSize = 20.sp, lineHeight = 24.sp)
            IconButton(onNewChatClick) { Icon(Icons.Default.Add, "New chat", tint = panels.ink) }
            IconButton(onHistoryClick) { Icon(Icons.Default.History, "Chat history", tint = panels.ink) }
            IconButton(onSettingsClick) { Icon(Icons.Default.Tune, "Assistant settings", tint = panels.ink) }
            IconButton(onClose) { Icon(Icons.Default.KeyboardArrowDown, "Minimize Omni-Chat", tint = panels.ink) }
        }
    }
}

// ─── LLM Settings Panel ─────────────────────────────────

@Composable
internal fun CloudConnectionBanner(
    cloudStatus: CloudApiConnectionStatus,
    cloudError: String?,
    textColor: Color,
    isDark: Boolean
) {
    val cloudStatusConfig = when (cloudStatus) {
        CloudApiConnectionStatus.CONNECTED -> Triple(
            "Cloud API Connected", AccentGreen, Icons.Default.Cloud
        )
        CloudApiConnectionStatus.CONFIGURED -> Triple(
            "Cloud settings saved", AccentBlue, Icons.Default.Cloud
        )
        CloudApiConnectionStatus.CONNECTING -> Triple(
            "Connecting…", AccentOrange, Icons.Default.Wifi
        )
        CloudApiConnectionStatus.ERROR -> Triple(
            "Cloud request failed", AccentRed, Icons.Default.CloudOff
        )
        CloudApiConnectionStatus.DISCONNECTED -> Triple(
            "Not connected", AccentRed, Icons.Default.CloudOff
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cloudStatusConfig.second.copy(alpha = 0.12f))
            .then(
                if (!isDark) Modifier.border(BorderStroke(1.dp, Color.Black.copy(alpha = 0.06f)), RoundedCornerShape(12.dp))
                else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            cloudStatusConfig.third,
            contentDescription = null,
            tint = cloudStatusConfig.second,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                cloudStatusConfig.first,
                color = textColor,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
            Text(
                when (cloudStatus) {
                    CloudApiConnectionStatus.CONFIGURED -> "Your first request will check the connection."
                    CloudApiConnectionStatus.CONNECTED -> "Using your configured cloud provider."
                    CloudApiConnectionStatus.CONNECTING -> "Checking your saved model…"
                    CloudApiConnectionStatus.ERROR -> cloudError ?: "Try again."
                    CloudApiConnectionStatus.DISCONNECTED -> "Save your provider and model to connect."
                },
                color = textColor.copy(alpha = 0.5f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun LLMSettingsPanel(viewModel: OmniChatbotViewModel) {
    val openModelSetup = rememberModelSetupLauncher(viewModel::refreshInferenceMode)
    val isDark = isSystemInDarkTheme()
    val sheetBg = panels.sheet
    val panelBgStart = if (isDark) Color(0xFF151829) else Color(0xFFE2E7FA)
    val cardGlass = if (isDark) CardGlass else Color.White.copy(alpha = 0.75f)
    val textColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val textLabelColor = if (isDark) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.55f)

    val connectionStatus by viewModel.llmConnectionStatus.collectAsState()
    val serverUrl by viewModel.llmServerUrl.collectAsState()
    val selectedModel by viewModel.llmSelectedModel.collectAsState()
    val availableModels by viewModel.llmAvailableModels.collectAsState()
    val inferenceMode by viewModel.inferenceMode.collectAsState()

    var ipInput by remember(serverUrl) { mutableStateOf(OllamaEndpoint.manualInput(serverUrl)) }
    var showModelDropdown by remember { mutableStateOf(false) }

    val isSLM = inferenceMode == InferenceMode.LOCAL_SLM
    val isLLM = inferenceMode == InferenceMode.SERVER_LLM
    val isCloud = inferenceMode == InferenceMode.CLOUD_API

    val savedCloudStatus by viewModel.cloudConnectionStatus.collectAsState()
    var cloudSelectedProvider by remember { mutableStateOf(viewModel.cloudSelectedProvider.value) }
    var cloudApiKeyInput by remember(viewModel.cloudApiKey) { mutableStateOf(viewModel.cloudApiKey) }
    var cloudBaseUrlInput by remember(viewModel.cloudBaseUrl) { mutableStateOf(viewModel.cloudBaseUrl) }
    var cloudModelInput by remember(viewModel.cloudModelName) { mutableStateOf(viewModel.cloudModelName) }
    val cloudStatus = if (savedCloudStatus != CloudApiConnectionStatus.CONNECTING &&
        (cloudBaseUrlInput != viewModel.cloudBaseUrl || cloudModelInput != viewModel.cloudModelName ||
            cloudApiKeyInput != viewModel.cloudApiKey || cloudSelectedProvider != viewModel.cloudSelectedProvider.value)
    ) CloudApiConnectionStatus.DISCONNECTED else savedCloudStatus
    var showCloudProviderDropdown by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val showCloudConsentDialog by viewModel.requestCloudConsent.collectAsState()
    val cloudApiEngine = remember { CloudApiLLMEngine.getInstance(context) }
    var fetchedCloudModels by remember(cloudBaseUrlInput, cloudApiKeyInput) { mutableStateOf(emptyList<String>()) }
    val cloudError by cloudApiEngine.errorMessage.collectAsState()
    var showCloudModelDropdown by remember { mutableStateOf(false) }

    if (showCloudConsentDialog) {
        CloudApiDisclaimerDialog(
            onAccept = { viewModel.finishCloudConsent(true) },
            onDecline = { viewModel.finishCloudConsent(false) }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        panelBgStart,
                        sheetBg
                    )
                )
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ── Inference Mode Toggle ──
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("AI Engine", Modifier.weight(1f), color = textLabelColor, fontSize = 11.sp,
                fontWeight = FontWeight.Medium)
            TextButton(onClick = openModelSetup) { Text("Assistant settings") }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // SLM chip
            Surface(
                onClick = {
                    viewModel.setInferenceMode(InferenceMode.LOCAL_SLM)
                },
                color = if (isSLM) AccentPurple.copy(alpha = 0.25f) else cardGlass,
                shape = RoundedCornerShape(20.dp),
                border = if (isSLM) BorderStroke(1.dp, AccentPurple) else if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)) else null,
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.PhoneAndroid,
                        contentDescription = null,
                        tint = if (isSLM) AccentPurple else textColor.copy(alpha = 0.5f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "SLM",
                        color = if (isSLM) textColor else textColor.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontWeight = if (isSLM) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
            // LLM chip
            Surface(
                onClick = {
                    viewModel.setInferenceMode(InferenceMode.SERVER_LLM)
                },
                color = if (isLLM) AccentPurple.copy(alpha = 0.25f) else cardGlass,
                shape = RoundedCornerShape(20.dp),
                border = if (isLLM) BorderStroke(1.dp, AccentPurple) else if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)) else null,
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.Dns,
                        contentDescription = null,
                        tint = if (isLLM) AccentPurple else textColor.copy(alpha = 0.5f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Server",
                        color = if (isLLM) textColor else textColor.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontWeight = if (isLLM) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
            // Cloud API chip
            Surface(
                onClick = { viewModel.setInferenceMode(InferenceMode.CLOUD_API) },
                color = if (isCloud) AccentBlue.copy(alpha = 0.25f) else cardGlass,
                shape = RoundedCornerShape(20.dp),
                border = if (isCloud) BorderStroke(1.dp, AccentBlue) else if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)) else null,
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.Cloud,
                        contentDescription = null,
                        tint = if (isCloud) AccentBlue else textColor.copy(alpha = 0.5f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Cloud API",
                        color = if (isCloud) textColor else textColor.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        fontWeight = if (isCloud) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
            }
        }

        // ── SLM Mode Content ──
        AnimatedVisibility(
            visible = isSLM,
            enter = expandVertically(tween(200)) + fadeIn(),
            exit = shrinkVertically(tween(150)) + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AccentPurple.copy(alpha = 0.12f))
                        .then(
                            if (!isDark) Modifier.border(BorderStroke(1.dp, Color.Black.copy(alpha = 0.06f)), RoundedCornerShape(12.dp))
                            else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Memory,
                        contentDescription = null,
                        tint = AccentPurple,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val path by viewModel.selectedSlmPath.collectAsState()
                        val activeModelName = path?.let {
                            java.io.File(it).nameWithoutExtension.replace("_", " ").replace("-", " ")
                                .replaceFirstChar { first -> first.uppercase() }
                        } ?: "Not installed"
                        Text(
                            "On-Device AI ($activeModelName)",
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            "Runs locally on your phone. No server needed.",
                            color = textColor.copy(alpha = 0.5f),
                            fontSize = 11.sp
                        )
                    }
                }
                Text(
                    "Open Assistant settings to import or select an on-device model.",
                    color = textColor.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }

        // ── Server LLM Mode Content ──
        AnimatedVisibility(
            visible = isLLM,
            enter = expandVertically(tween(200)) + fadeIn(),
            exit = shrinkVertically(tween(150)) + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val agents by AgentTransport.sessions.collectAsState()
                val savedAgent = OllamaEndpoint.isAgent(serverUrl)
                val sharing = agents.values.any { it.url == serverUrl }
                val statusConfig = when (connectionStatus) {
                    ServerConnectionStatus.CONNECTED -> Triple(
                        "Connected", AccentGreen, Icons.Default.Cloud
                    )
                    ServerConnectionStatus.CONNECTING -> Triple(
                        "Connecting…", AccentOrange, Icons.Default.Wifi
                    )
                    ServerConnectionStatus.DISCONNECTED -> Triple(
                        when {
                            serverUrl.isBlank() -> "Choose an AI server"
                            savedAgent && !sharing -> "Agent sharing unavailable"
                            else -> "Ollama unavailable"
                        }, AccentRed, Icons.Default.CloudOff
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(statusConfig.second.copy(alpha = 0.12f))
                        .then(
                            if (!isDark) Modifier.border(BorderStroke(1.dp, Color.Black.copy(alpha = 0.06f)), RoundedCornerShape(12.dp))
                            else Modifier
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        statusConfig.third,
                        contentDescription = null,
                        tint = statusConfig.second,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            statusConfig.first,
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        if (connectionStatus == ServerConnectionStatus.CONNECTED) {
                            Text(
                                when {
                                    availableModels.isEmpty() -> "No models found. Install a model on your PC."
                                    selectedModel !in availableModels -> "Choose an available model."
                                    else -> "Model: $selectedModel"
                                },
                                color = textColor.copy(alpha = 0.6f),
                                fontSize = 11.sp
                            )
                        }
                        if (connectionStatus == ServerConnectionStatus.DISCONNECTED) {
                            Text(
                                when {
                                    serverUrl.isBlank() -> "Choose an Agent or HTTPS server"
                                    savedAgent && !sharing -> "Check Cross-Device and local AI sharing on your desktop."
                                    savedAgent -> "Check that Ollama is running on your PC, then refresh."
                                    else -> "Check the server address and retry."
                                },
                                color = textColor.copy(alpha = 0.5f),
                                fontSize = 11.sp
                            )
                        }
                    }

                    if (connectionStatus == ServerConnectionStatus.CONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = AccentOrange
                        )
                    }
                }

                OllamaAgentPicker(serverUrl, textColor, viewModel::connectToServer)
                val lan = rememberOllamaLanRequest(ipInput) { viewModel.connectToServer(ipInput) }
                if (lan != null) OllamaLanNotice(lan, textColor)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextField(
                        value = ipInput,
                        onValueChange = { ipInput = it },
                        placeholder = {
                            Text("https://…", color = textColor.copy(alpha = 0.3f))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (!isDark) Modifier.border(BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)), RoundedCornerShape(12.dp))
                                else Modifier
                            ),
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = cardGlass,
                            unfocusedContainerColor = cardGlass,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = AccentPurple,
                            focusedTextColor = textColor,
                            unfocusedTextColor = textColor
                        ),
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                        leadingIcon = {
                            Icon(
                                Icons.Default.Dns,
                                contentDescription = null,
                                tint = textColor.copy(alpha = 0.45f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )

                    Button(
                        onClick = lan?.request ?: { viewModel.connectToServer(ipInput) },
                        enabled = OllamaEndpoint.allowedManual(ipInput.trim()) && connectionStatus != ServerConnectionStatus.CONNECTING,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentPurple,
                            disabledContainerColor = AccentPurple.copy(alpha = 0.3f)
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(56.dp)
                    ) {
                        Text(
                            lan?.label ?: if (connectionStatus == ServerConnectionStatus.CONNECTED) "Reconnect" else "Connect",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Model Selector
                AnimatedVisibility(
                    visible = connectionStatus == ServerConnectionStatus.CONNECTED && availableModels.isNotEmpty(),
                    enter = expandVertically(tween(200)) + fadeIn(),
                    exit = shrinkVertically(tween(150)) + fadeOut()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "AI Model",
                            color = textLabelColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )

                        Box {
                            Surface(
                                onClick = { showModelDropdown = true },
                                color = cardGlass,
                                shape = RoundedCornerShape(12.dp),
                                border = if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Psychology,
                                        contentDescription = null,
                                        tint = AccentPurple,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = if (selectedModel in availableModels) selectedModel else "Select a model…",
                                        color = if (selectedModel in availableModels) textColor
                                                else textColor.copy(alpha = 0.4f),
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = textColor.copy(alpha = 0.45f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showModelDropdown,
                                onDismissRequest = { showModelDropdown = false },
                                modifier = Modifier.background(cardGlass)
                            ) {
                                availableModels.forEach { model ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (model == selectedModel) {
                                                    Icon(
                                                        Icons.Default.CheckCircle,
                                                        contentDescription = null,
                                                        tint = AccentGreen,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                }
                                                Text(
                                                    model,
                                                    color = textColor,
                                                    fontSize = 13.sp
                                                )
                                            }
                                        },
                                        onClick = {
                                            viewModel.selectModel(model)
                                            showModelDropdown = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Help hint
                if (connectionStatus == ServerConnectionStatus.DISCONNECTED) {
                    Text(
                        "Keep your PC and phone on the same Wi-Fi when using Autonion Agent.",
                        color = textColor.copy(alpha = 0.45f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        // ── Cloud API Mode Content ──
        AnimatedVisibility(
            visible = isCloud,
            enter = expandVertically(tween(200)) + fadeIn(),
            exit = shrinkVertically(tween(150)) + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CloudConnectionBanner(cloudStatus, cloudError, textColor, isDark)

                // Provider Dropdown
                Box {
                    Surface(
                        onClick = { showCloudProviderDropdown = true },
                        color = cardGlass,
                        shape = RoundedCornerShape(12.dp),
                        border = if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.08f)) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CloudQueue,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = cloudSelectedProvider.displayName,
                                color = textColor,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = textColor.copy(alpha = 0.4f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showCloudProviderDropdown,
                        onDismissRequest = { showCloudProviderDropdown = false },
                        modifier = Modifier.background(cardGlass)
                    ) {
                        CLOUD_API_PROVIDERS.forEach { provider ->
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (provider.id == cloudSelectedProvider.id) {
                                            Icon(
                                                Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = AccentGreen,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                        }
                                        Text(
                                            provider.displayName,
                                            color = textColor,
                                            fontSize = 13.sp
                                        )
                                    }
                                },
                                onClick = {
                                    if (cloudSelectedProvider != provider) {
                                        cloudApiKeyInput = ""
                                        cloudSelectedProvider = provider
                                        cloudBaseUrlInput = provider.baseUrl
                                        cloudModelInput = provider.defaultModel
                                    }
                                    showCloudProviderDropdown = false
                                }
                            )
                        }
                    }
                }

                // Custom Base URL input (only if 'custom')
                if (cloudSelectedProvider.id == "custom") {
                    OutlinedTextField(
                        value = cloudBaseUrlInput,
                        onValueChange = {
                            if (cloudBaseUrlInput != it) cloudApiKeyInput = ""
                            cloudBaseUrlInput = it
                        },
                        placeholder = { Text("Custom Base URL", color = textColor.copy(alpha = 0.3f), fontSize = 13.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = textColor.copy(alpha = 0.15f),
                            focusedTextColor = textColor,
                            unfocusedTextColor = textColor
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // API Key Input
                    var obscureKey by remember { mutableStateOf(true) }
                    OutlinedTextField(
                        value = cloudApiKeyInput,
                        onValueChange = { cloudApiKeyInput = it },
                        placeholder = { Text("API Key", color = textColor.copy(alpha = 0.3f), fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        visualTransformation = if (obscureKey) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        trailingIcon = {
                            IconButton(onClick = { obscureKey = !obscureKey }) {
                                Icon(
                                    if (obscureKey) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = null,
                                    tint = textColor.copy(alpha = 0.5f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = textColor.copy(alpha = 0.15f),
                            focusedTextColor = textColor,
                            unfocusedTextColor = textColor
                        )
                    )

                    // Model Name Input
                    if (fetchedCloudModels.isNotEmpty() || cloudSelectedProvider.suggestedModels.isNotEmpty()) {
                        val modelsToShow = if (fetchedCloudModels.isNotEmpty()) fetchedCloudModels else cloudSelectedProvider.suggestedModels
                        Box(modifier = Modifier.weight(0.6f)) {
                            Surface(
                                onClick = { showCloudModelDropdown = true },
                                color = Color.Transparent,
                                shape = RoundedCornerShape(4.dp),
                                border = BorderStroke(1.dp, textColor.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth().height(56.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = cloudModelInput.ifBlank { "Model" },
                                        color = if (cloudModelInput.isNotBlank()) textColor else textColor.copy(alpha = 0.3f),
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = null,
                                        tint = textColor.copy(alpha = 0.4f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showCloudModelDropdown,
                                onDismissRequest = { showCloudModelDropdown = false },
                                modifier = Modifier.background(cardGlass)
                            ) {
                                modelsToShow.forEach { model ->
                                    DropdownMenuItem(
                                        text = {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (model == cloudModelInput) {
                                                    Icon(
                                                        Icons.Default.CheckCircle,
                                                        contentDescription = null,
                                                        tint = AccentGreen,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                }
                                                Text(model, color = textColor, fontSize = 13.sp)
                                            }
                                        },
                                        onClick = {
                                            cloudModelInput = model
                                            showCloudModelDropdown = false
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = cloudModelInput,
                            onValueChange = { cloudModelInput = it },
                            placeholder = { Text("Model", color = textColor.copy(alpha = 0.3f), fontSize = 13.sp) },
                            modifier = Modifier.weight(0.6f),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = textColor.copy(alpha = 0.15f),
                                focusedTextColor = textColor,
                                unfocusedTextColor = textColor
                            )
                        )
                    }
                }

                CloudModelLookup(cloudBaseUrlInput, cloudApiKeyInput) { fetchedCloudModels = it }
                if (cloudStatus != CloudApiConnectionStatus.ERROR) {
                    cloudError?.let { Text(it, color = AccentRed, fontSize = 13.sp) }
                }
                Button(
                    onClick = { viewModel.saveAndConnectCloudApi(cloudSelectedProvider, cloudApiKeyInput, cloudBaseUrlInput, cloudModelInput) },
                    enabled = cloudApiKeyInput.isNotBlank() && cloudStatus != CloudApiConnectionStatus.CONNECTING,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentBlue,
                        disabledContainerColor = AccentBlue.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(
                        if (cloudStatus == CloudApiConnectionStatus.CONNECTED) "Save & Reconnect" else "Save & Connect",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatWelcome(
    canAsk: Boolean, verified: Boolean, model: String, status: String?, compact: Boolean,
    onModels: () -> Unit, onBrowse: () -> Unit, onFlow: () -> Unit, suggest: (String) -> Unit
) {
    val uri = LocalUriHandler.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tight = maxHeight < 320.dp
        val paired = tight && maxWidth >= 380.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = if (tight) 4.dp else 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (!tight) {
                Box(Modifier.fillMaxWidth().height(if (compact) 56.dp else 100.dp), Alignment.Center) {
                    ContourWave(Modifier.fillMaxSize())
                    Box(Modifier.size(100.dp).background(Brush.radialGradient(listOf(panels.violet.copy(.32f), Color.Transparent))))
                    HomeIcon(HomeGlyph.Chat, Modifier.size(if (compact) 46.dp else 74.dp))
                }
                Text(if (canAsk) "What can I help you do?" else "How can I help?", Modifier.padding(horizontal = 16.dp),
                    fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = panels.ink)
                if (!compact) Text(if (canAsk) "Ask about a feature or start a flow." else "Get help or build a flow without a model.",
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = panels.sub, fontSize = 14.sp,
                    textAlign = TextAlign.Center)
            }
            Column(Modifier.padding(horizontal = 18.dp).padding(top = if (tight) 0.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(if (tight) 4.dp else 8.dp)) {
                if (canAsk) {
                    val suggestions = listOf(HomeGlyph.Flow to "Help me build a morning routine",
                        HomeGlyph.Network to "What can I trigger with Wi-Fi?",
                        HomeGlyph.Debugger to "How do I troubleshoot a flow?")
                    suggestions.chunked(if (paired) 3 else 1).forEach { group ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(6.dp)) {
                            group.forEach { (glyph, question) ->
                                AppPanel(Modifier.weight(1f).fillMaxHeight()) {
                                    PanelRow(glyph.takeUnless { paired }, question, compact = tight, onClick = { suggest(question) })
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onModels),
                            verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.size(8.dp).background(if (verified) Color(0xFF41BF9A) else panels.muted, CircleShape))
                            Text(if (verified) model else "$model · Unverified", Modifier.weight(1f, false).padding(horizontal = 8.dp),
                                color = panels.ink, fontSize = 13.sp)
                            Icon(Icons.Default.ExpandMore, "Change assistant", tint = panels.soft)
                        }
                        IconButton({ uri.openUri(YouTubeTutorials.OMNI_CHAT) }) {
                            Icon(Icons.Default.PlayCircle, "Watch tutorial", tint = panels.soft)
                        }
                    }
                } else {
                    if (paired) {
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                            AppPanel(Modifier.weight(1f)) { PanelRow(HomeGlyph.Book, "Browse FAQs", onClick = onBrowse, compact = true) }
                            AppPanel(Modifier.weight(1f)) { PanelRow(HomeGlyph.Flow, "Open Flow Builder", onClick = onFlow, compact = true) }
                        }
                    } else AppPanel {
                        PanelRow(HomeGlyph.Book, "Browse FAQs", if (tight) null else "Find answers in the app", onBrowse)
                        PanelRow(HomeGlyph.Flow, "Open Flow Builder", if (tight) null else "Describe or show a task", onFlow, true)
                    }
                    if (!tight) Spacer(Modifier.height(4.dp))
                    PanelButton("Connect an assistant", onModels, Modifier.fillMaxWidth())
                    if (!compact || status != null) Text(status ?: "Choose a device, desktop or cloud model.", Modifier.fillMaxWidth(),
                        color = panels.sub, textAlign = TextAlign.Center, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun AssistantPicker(canAsk: Boolean, onBack: () -> Unit, onChoose: (InferenceMode) -> Unit) {
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PanelHeader("Connect an assistant", onBack) {
            IconButton({ uri.openUri(YouTubeTutorials.OMNI_CHAT) }) {
                Icon(Icons.Default.PlayCircle, "Watch tutorial", tint = panels.soft)
            }
        }
        Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Choose where your messages are processed. You can change this anytime.", color = panels.sub, fontSize = 15.sp)
            AppPanel { PanelRow(HomeGlyph.Device, "On this device", "Run a small language model on your phone. No desktop needed.",
                { onChoose(InferenceMode.LOCAL_SLM) }) }
            AppPanel { PanelRow(HomeGlyph.Devices, "Ollama on desktop", "Use a local model through your paired Autonion Agent.",
                { onChoose(InferenceMode.SERVER_LLM) }) }
            AppPanel { PanelRow(HomeGlyph.Cloud, "Cloud API", "Use an API key from your provider. Messages go to that provider.",
                { onChoose(InferenceMode.CLOUD_API) }) }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(if (canAsk) "Keep current assistant" else "Continue without a model", color = panels.soft)
            }
        }
    }
}

// ─── Chat Bubble ────────────────────────────────────────

@Composable
private fun ChatBubble(
    message: OmniChatMessage,
    onStopTask: (String) -> Unit,
    onStartWalkthrough: (String) -> Unit
) {
    val isUser = message.isUser
    val uriHandler = LocalUriHandler.current

    val isDark = isSystemInDarkTheme()
    val bubbleTextColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val systemBubbleBg = if (isDark) SystemBubbleBg else Color(0xFFE8ECF5)
    val timestampColor = if (isDark) Color.White.copy(alpha = 0.2f) else Color.Black.copy(alpha = 0.3f)
    val cardBorderColor = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)

    // Entrance animation
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 3 }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            // Mode badge (for bot messages)
            if (!isUser) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                ) {
                    Text(
                        text = message.mode.emoji,
                        fontSize = 10.sp
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = message.mode.label,
                        color = getModeColor(message.mode).copy(alpha = 0.7f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )

                    // Streaming indicator
                    if (message.isStreaming) {
                        Spacer(Modifier.width(6.dp))
                        val infiniteTransition = rememberInfiniteTransition(label = "dots")
                        val alpha by infiniteTransition.animateFloat(
                            initialValue = 0.3f,
                            targetValue = 1f,
                            animationSpec = infiniteRepeatable(
                                tween(600),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "dotsAlpha"
                        )
                        Text(
                            "●●●",
                            color = getModeColor(message.mode).copy(alpha = alpha),
                            fontSize = 8.sp,
                            letterSpacing = 2.sp
                        )
                    }
                }
            }

            // Bubble
            Box(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .clip(
                        RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        )
                    )
                    .background(
                        if (isUser) Brush.horizontalGradient(UserBubbleGrad)
                        else Brush.horizontalGradient(
                            listOf(systemBubbleBg, systemBubbleBg)
                        )
                    )
                    .then(
                        if (!isUser) Modifier.border(
                            1.dp,
                            cardBorderColor,
                            RoundedCornerShape(
                                topStart = 16.dp,
                                topEnd = 16.dp,
                                bottomStart = 4.dp,
                                bottomEnd = 16.dp
                            )
                        ) else Modifier
                    )
                    .then(
                        if (!isUser) Modifier.background(
                            Brush.verticalGradient(
                                listOf(
                                    getModeColor(message.mode).copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        ) else Modifier
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Column {
                    val annotatedText = buildAnnotatedString {
                        val generated = message.mode == ResponseMode.ON_DEVICE_AI ||
                            message.mode == ResponseMode.OLLAMA_AI || message.mode == ResponseMode.CLOUD_AI
                        val matcher = Patterns.WEB_URL.matcher(if (generated) "" else message.text)
                        var lastIndex = 0
                        while (matcher.find()) {
                            val start = matcher.start()
                            val end = matcher.end()
                            val url = matcher.group()
                            append(message.text.substring(lastIndex, start))
                            pushStringAnnotation(tag = "URL", annotation = url)
                            withStyle(style = SpanStyle(
                                color = AccentBlue, 
                                textDecoration = TextDecoration.Underline,
                                fontWeight = FontWeight.Bold
                            )) {
                                append(url)
                            }
                            pop()
                            lastIndex = end
                        }
                        append(message.text.substring(lastIndex))
                    }

                    ClickableText(
                        text = annotatedText,
                        style = androidx.compose.ui.text.TextStyle(
                            color = bubbleTextColor,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        ),
                        onClick = { offset ->
                            annotatedText.getStringAnnotations("URL", offset, offset)
                                .firstOrNull()?.let { annotation ->
                                     var uri = annotation.item
                                     if (!uri.startsWith("http://") && !uri.startsWith("https://")) {
                                         uri = "https://$uri"
                                     }
                                     try {
                                         uriHandler.openUri(uri)
                                     } catch (e: Exception) {
                                         // Ignore exception if URL is invalid
                                     }
                                }
                        }
                    )

                    // Action widget
                    message.actionWidget?.let { widget ->
                        Spacer(Modifier.height(8.dp))
                        when (widget) {
                            is ActionWidget.ProviderHelp -> {
                                val context = LocalContext.current
                                TextButton(
                                    onClick = {
                                        try {
                                            uriHandler.openUri(widget.provider.url)
                                        } catch (_: IllegalArgumentException) {
                                            android.widget.Toast.makeText(context, "Unable to open provider support.", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp)
                                ) {
                                    Text(widget.provider.label, fontSize = 12.sp)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.Default.OpenInNew, "Open external site", modifier = Modifier.size(16.dp))
                                }
                            }
                            is ActionWidget.StopButton -> {
                                Button(
                                    onClick = { onStopTask(widget.taskId) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = AccentRed.copy(alpha = 0.8f)
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Stop", fontSize = 12.sp)
                                }
                            }
                            is ActionWidget.Progress -> {
                                LinearProgressIndicator(
                                    progress = { widget.step.toFloat() / widget.total },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = AccentPurple,
                                    trackColor = if (isDark) Color.White.copy(alpha = 0.1f) else Color.Black.copy(alpha = 0.08f)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${widget.description} (${widget.step}/${widget.total})",
                                    color = bubbleTextColor.copy(alpha = 0.5f),
                                    fontSize = 11.sp
                                )
                            }
                            is ActionWidget.QuickReplies -> {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    widget.options.forEach { option ->
                                        OutlinedButton(
                                            onClick = { /* handle quick reply */ },
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(
                                                horizontal = 10.dp,
                                                vertical = 4.dp
                                            ),
                                            modifier = Modifier.height(28.dp)
                                        ) {
                                            Text(option, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Suggested Walkthrough Button
            message.suggestedWalkthroughId?.let { featureId ->
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { onStartWalkthrough(featureId) },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = AccentBlue
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AccentBlue.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.padding(start = 8.dp) // Align slightly with the bubble
                ) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Start Walkthrough",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Take a Walkthrough", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            // Timestamp
            Text(
                text = formatTime(message.timestamp),
                color = timestampColor,
                fontSize = 10.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

// ─── Input Bar ──────────────────────────────────────────

@Composable
private fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    isAIReady: Boolean
) {
    val isDark = isSystemInDarkTheme()
    val inputBarBg = panels.panel
    val cardGlass = if (isDark) CardGlass else Color.White.copy(alpha = 0.75f)
    val textColor = if (isDark) Color.White else Color(0xFF1A1C1E)
    val borderModifier = if (!isDark) Modifier.border(1.dp, Color.Black.copy(alpha = 0.06f), RoundedCornerShape(28.dp)) else Modifier
    val canSend = value.isNotBlank() && (isAIReady || recorderCommand(value) != null)

    val focusManager = LocalFocusManager.current
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .imePadding()
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = value.startsWith("/") && value.length < 8,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
            exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val commands = if (isAIReady) listOf("/android ", "/desktop ") else listOf("/android ")
                commands.forEach { cmd ->
                    Surface(
                        color = cardGlass,
                        shape = RoundedCornerShape(12.dp),
                        border = if (!isDark) BorderStroke(1.dp, Color.Black.copy(alpha = 0.06f)) else null,
                        onClick = { onValueChange(cmd) }
                    ) {
                        Text(
                            text = cmd.trim(),
                            color = AccentPurple,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        if (!isAIReady && value.isNotBlank() && !canSend) {
            Text("Start with /android or “Create a flow” to record without AI.",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = textColor)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(inputBarBg)
                .then(borderModifier)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isAIReady) {
                var commands by remember { mutableStateOf(false) }
                Box {
                    IconButton({ commands = true }) {
                        Icon(Icons.Default.Add, "Insert command", tint = panels.sub)
                    }
                    DropdownMenu(expanded = commands, onDismissRequest = { commands = false }) {
                        for (command in listOf("/android", "/desktop")) {
                            DropdownMenuItem(text = { Text(command) }, onClick = {
                                commands = false
                                onValueChange(command + " " + value.removePrefix("/android ").removePrefix("/desktop "))
                            })
                        }
                    }
                }
            }
            TextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        if (isAIReady) "Ask Omni-Chat…" else "/android  Describe a flow…",
                        color = panels.muted, fontSize = 14.sp
                    )
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = AccentPurple,
                    focusedTextColor = textColor,
                    unfocusedTextColor = textColor,
                    disabledTextColor = textColor.copy(alpha = 0.4f),
                    disabledContainerColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent
                ),
                maxLines = 3,
                textStyle = LocalTextStyle.current.copy(fontSize = 14.sp)
            )

        // Send button with pulse animation
        val sendScale by animateFloatAsState(
            targetValue = if (canSend) 1f else .9f,
            animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
            label = "sendScale"
        )

        IconButton(
            onClick = {
                focusManager.clearFocus()
                onSend()
            },
            enabled = canSend,
            modifier = Modifier
                .scale(sendScale)
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .alpha(if (canSend) 1f else .54f)
                .background(panels.action)
        ) {
            Icon(Icons.Default.ArrowUpward, "Send", tint = panels.buttonInk, modifier = Modifier.size(22.dp))
        }
        }
    }
}

// ═══════════════════════════════════════════════════════════
//  UTILITIES
// ═══════════════════════════════════════════════════════════

private fun getModeColor(mode: ResponseMode): Color = when (mode) {
    ResponseMode.DIRECT -> AccentGreen
    ResponseMode.AGENT -> AccentPurple
    ResponseMode.DESKTOP -> AccentBlue
    ResponseMode.FAQ -> Color(0xFF5DADE2)
    ResponseMode.KNOWLEDGE -> AccentOrange
    ResponseMode.ON_DEVICE_AI, ResponseMode.OLLAMA_AI, ResponseMode.CLOUD_AI,
    ResponseMode.CHAT -> Color(0xFFAF7AC5)
    ResponseMode.SCHEDULED -> AccentOrange
    ResponseMode.COMPANION -> Color(0xFF00BFA5)
    ResponseMode.SYSTEM -> Color.White
}

private fun formatTime(timestamp: Long): String {
    return DateFormat.format("hh:mm a", Date(timestamp)).toString()
}

// ─── FAQ Browser ─────────────────────────────────────────

@Composable
private fun FAQBrowserUI(
    openFlow: () -> Unit,
    faqList: List<com.autonion.automationcompanion.features.omni_chatbot.knowledge.FAQRepository.FAQ>,
    isAIReady: Boolean,
    onFAQSelected: (com.autonion.automationcompanion.features.omni_chatbot.knowledge.FAQRepository.FAQ) -> Unit
) {
    val initial = remember {
        listOf(
            FAQRepository.FAQ("Can I record without an AI model?",
                "Yes. In Flow Builder, choose Record with assistance, then Show me on screen. Select each target as you go.",
                listOf("flow", "record", "assistant")),
            FAQRepository.FAQ("How do I use an image as a trigger?",
                "Open Visual Triggers, tap Add visual trigger and name it. Capture the part of the screen to match, then choose an action.",
                listOf("image", "visual")),
            FAQRepository.FAQ("Can I pause automation in one app?",
                "In Settings, open Excluded apps and choose the app where automation should pause.",
                listOf("exclude", "settings"))
        )
    }
    var search by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val results = remember(faqList, search) {
        val term = search.trim()
        (initial + faqList).distinctBy { it.question }.filter { faq ->
            faq.question.contains(term, true) || faq.answer.contains(term, true) || faq.tags.any { it.contains(term, true) }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
        item {
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                placeholder = { Text("Search frequently asked questions", color = panels.muted, fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, "Search", tint = panels.sub) },
                trailingIcon = if (search.isEmpty()) null else ({
                    IconButton({ search = "" }) { Icon(Icons.Default.Close, "Clear", tint = panels.sub) }
                }),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = panels.ink, unfocusedTextColor = panels.ink,
                    focusedBorderColor = panels.soft, unfocusedBorderColor = panels.edge,
                    focusedContainerColor = panels.panel, unfocusedContainerColor = panels.panel)
            )
            PanelTitle(when {
                results.isEmpty() -> "No matching questions"
                search.isBlank() -> "Getting started"
                else -> "Search results"
            })
        }
        items(results, key = { it.question }) { faq ->
            if (faq == results.getOrNull(initial.size) && search.isBlank()) PanelTitle("More questions")
            val open = faq.question == expanded
            AppPanel(Modifier.padding(bottom = 7.dp)) {
                PanelRow(null, faq.question, onClick = { expanded = if (open) null else faq.question }) {
                    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        if (open) "Collapse" else "Expand", tint = panels.sub)
                }
                if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Text(faq.answer, color = panels.sub, fontSize = 14.sp, lineHeight = 20.sp)
                    if (faq == initial.first()) TextButton(openFlow) { Text("Open Flow Builder", color = panels.soft) }
                    if (isAIReady) TextButton({ onFAQSelected(faq) }) { Text("Ask my assistant in chat", color = panels.soft) }
                }
            }
        }
    }
}

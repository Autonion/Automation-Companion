package com.autonion.automationcompanion.features.cross_device_automation.presentation

import android.text.format.DateFormat
import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.filled.MoreHoriz
import com.autonion.automationcompanion.ui.components.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.flow_automation.data.DesktopFlowManifest
import com.autonion.automationcompanion.features.flow_automation.data.FlowTriggerProgress
import com.autonion.automationcompanion.features.flow_automation.data.FlowTriggerStatus
import com.autonion.automationcompanion.features.system_context_automation.shared.ui.PermissionDisclosureDialog
import com.autonion.automationcompanion.ui.components.AuroraBackground
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Close
import com.autonion.automationcompanion.features.omni_chatbot.ui.LocalStartWalkthrough
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.ui.components.YouTubeTutorials
import androidx.compose.ui.platform.LocalUriHandler
import com.autonion.automationcompanion.ui.components.ChatHistoryPanel
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.ui.components.FeatureTipSheet
import com.autonion.automationcompanion.ui.rememberScreenWidthDp
import java.util.Date

// ─── Color Palette ────────────────────────────────────────────
private val AccentPurple = Color(0xFF7C4DFF)
private val AccentBlue = Color(0xFF448AFF)
private val UserBubbleBg = Color(0xFF7C4DFF)
private val SystemBubbleBg = Color(0xFF1E2030)
private val GlassBg = Color(0xFF1A1D2E).copy(alpha = 0.55f)
private val GlassBorder = Color.White.copy(alpha = 0.08f)
private val InputBarBg = Color(0xFF1A1D2E).copy(alpha = 0.7f)

// ═══════════════════════════════════════════════════════════════
//  MAIN SCREEN
// ═══════════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CrossDeviceAutomationScreen(onBack: () -> Unit) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val context = LocalContext.current
    var showPermissionDialog by remember { mutableStateOf(false) }

    val startWalkthrough = LocalStartWalkthrough.current
    val uriHandler = LocalUriHandler.current
    var showHardwareRemoteSheet by rememberSaveable { mutableStateOf(false) }
    val isHardwareRemoteActive by HardwareButtonMapper.isActive.collectAsState()

    // ── First-visit Feature Tip ──
    val onboardingPrefs = remember { OnboardingPreferences.getInstance(context) }
    var showTip by remember { mutableStateOf(!onboardingPrefs.hasTipBeenSeen("cross_device")) }

    if (showTip) {
        FeatureTipSheet(
            title = "Cross-Device Automation",
            tips = listOf(
                "Install the **Desktop Agent** on your PC first",
                "Both devices must be on the **same WiFi network**",
                "Turn on **Sync clipboard** to share copied text."
            ),
            icon = com.autonion.automationcompanion.ui.components.HomeGlyph.Devices,
            youtubeLink = YouTubeTutorials.CROSS_DEVICE,
            onDismiss = { onboardingPrefs.markTipSeen("cross_device"); showTip = false },
            onShowWalkthrough = { showTip = false; startWalkthrough("cross_device") }
        )
    }

    val crossManager = remember { CrossDeviceAutomationManager.getInstance(context) }
    // Only the settings round trip requested by the clipboard switch can finish
    // opting in. Dismissing this dialog must not arm a later Accessibility grant.
    val clipboardSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (crossManager.isFeatureEnabled() && com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected()) {
            crossManager.setClipboardSyncEnabled(true)
        }
    }

    if (showPermissionDialog) {
        PermissionDisclosureDialog(
            showDialog = showPermissionDialog,
            title = "Accessibility Service Required",
            description = "Autonion uses the Accessibility Service for clipboard sync and executing automation actions across connected devices. Please enable it in the next screen.",
            icon = Icons.Default.Accessibility,
            onDismiss = { showPermissionDialog = false },
            onContinue = {
                showPermissionDialog = false
                clipboardSettings.launch(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )
    }

    val deviceFlow = remember(crossManager) { crossManager.deviceRepository.getAllDevices() }
    val devices by deviceFlow.collectAsState(initial = emptyList())
    val hasFullAgentConnection = devices.any {
        it.isConnected && !it.isServiceOnly
    }
    val hasAnyConnection = devices.any {
        it.isConnected
    }
    val isServiceOnlyConnected = hasAnyConnection && !hasFullAgentConnection
    val stateHolder = rememberSaveableStateHolder()
    val tabContent: @Composable () -> Unit = {
        stateHolder.SaveableStateProvider(selectedTab) {
            when {
                selectedTab == 0 -> DeviceManagementScreen(
                    onAccessibilityNeeded = { showPermissionDialog = true },
                    onRemote = { showHardwareRemoteSheet = true },
                    onTab = { selectedTab = it })
                selectedTab == 2 && hasAnyConnection -> Column(Modifier.fillMaxSize()) {
                    if (isServiceOnlyConnected) {
                        Text("Unlock service connected · Unlock flows available",
                            Modifier.padding(12.dp), color = panels.sub, fontSize = 13.sp)
                    }
                    DesktopFlowsTab()
                }
                !hasFullAgentConnection -> AgentUnavailable(isServiceOnlyConnected, DesktopTab.entries[selectedTab]) { selectedTab = it }
                selectedTab == 1 -> DesktopAutomationScreen()
                else -> PromptScreen()
            }
        }
    }
    AuroraBackground {
        Workspace(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp)) { size ->
            val book = size.first != null && !size.tabletop
            val side = size.desktop || (size.height < 440.dp && size.width > 560.dp && size.first == null)
            val header: @Composable () -> Unit = {
                PanelHeader("Cross-Device", onBack) {
                    val showLabel = size.desktop || size.width >= 720.dp && size.first == null
                    Row(Modifier.heightIn(min = 48.dp).workspaceSurface()
                        .clickable(role = Role.Button) { showHardwareRemoteSheet = true }
                        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            WorkspaceIcon(WorkspaceGlyph.Remote, Modifier.size(26.dp),
                                when {
                                    isHardwareRemoteActive -> "Hardware Remote active"
                                    showLabel -> null
                                    else -> "Hardware Remote"
                                })
                            if (isHardwareRemoteActive) Box(Modifier.align(Alignment.TopEnd)
                                .size(10.dp).background(Color(0xFF35CE92), CircleShape))
                        }
                        if (showLabel) Text("Hardware Remote", Modifier.padding(start = 8.dp),
                            fontSize = 14.sp, color = panels.ink, fontWeight = FontWeight.Bold)
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreHoriz, "Help", tint = panels.ink) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Watch video tutorial") }, { menu = false; uriHandler.openUri(YouTubeTutorials.CROSS_DEVICE) })
                            DropdownMenuItem({ Text("Take a walkthrough") }, { menu = false; startWalkthrough("cross_device") })
                        }
                    }
                }
            }
            val navigation: @Composable (Boolean) -> Unit = { rail ->
                if (book && !rail) {
                    val gap = 6.dp
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                        val start = requireNotNull(size.first)
                        val end = requireNotNull(size.second)
                        val leading = if (rtl) size.width - end else start
                        Box(Modifier.width((leading - gap).coerceAtLeast(0.dp))) {
                            DesktopNavigation(selectedTab, false, DesktopTab.entries.take(2)) { selectedTab = it }
                        }
                        Spacer(Modifier.width(end - start + gap * 2))
                        Box(Modifier.weight(1f)) {
                            DesktopNavigation(selectedTab, false, DesktopTab.entries.drop(2)) { selectedTab = it }
                        }
                    }
                } else DesktopNavigation(selectedTab, rail) { selectedTab = it }
            }
            val page: @Composable () -> Unit = {
                Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = if (selectedTab < 2) 1360.dp else 760.dp).fillMaxSize()) {
                        tabContent()
                    }
                }
            }
            Column(Modifier.fillMaxSize()) {
                header()
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (side) Box(Modifier.width(if (size.width >= 1024.dp) 196.dp else 126.dp)
                        .verticalScroll(rememberScrollState())) { navigation(true) }
                    Column(Modifier.weight(1f)) {
                        if (!side) navigation(false)
                        // Keep the tab strip anchored when the content changes from two panes to one.
                        val singlePage = selectedTab >= 2 || selectedTab == 1 && !hasFullAgentConnection
                        Box(Modifier.weight(1f)) {
                            if (size.first == null || !singlePage) page()
                            else Workspace(Modifier.fillMaxSize()) { body ->
                                if (body.first == null) page()
                                else body.Panes(main = {
                                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                        if (!hasAnyConnection) {
                                            SetupGuide(DesktopLan.scoped(context), includeExtension = !body.tabletop)
                                        } else {
                                            PanelTitle("Connected desktops")
                                            AppPanel {
                                                devices.filter { it.isConnected }.forEachIndexed { index, peer ->
                                                    PanelRow(null, peer.name,
                                                        if (peer.isServiceOnly) "Unlock service" else "Desktop Agent",
                                                        divider = index > 0, leading = { WorkspaceIcon(WorkspaceGlyph.Computer) })
                                                }
                                            }
                                            TextButton({ selectedTab = 0 }) { Text("Manage devices", color = panels.soft) }
                                        }
                                    }
                                }, detail = page)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showHardwareRemoteSheet) HardwareRemoteSheet { showHardwareRemoteSheet = false }
}

private enum class DesktopTab(val glyph: WorkspaceGlyph) {
    Devices(WorkspaceGlyph.Devices), Rules(WorkspaceGlyph.Rules),
    Flows(WorkspaceGlyph.Flows), Ask(WorkspaceGlyph.Ask)
}

@Composable
private fun DesktopNavigation(
    selected: Int, rail: Boolean, tabs: List<DesktopTab> = DesktopTab.entries, choose: (Int) -> Unit
) {
    val item: @Composable (DesktopTab, Modifier) -> Unit = { tab, modifier ->
        val active = tab.ordinal == selected
        val base = modifier.clip(RoundedCornerShape(14.dp))
            .background(if (active) panels.violet.copy(.16f) else Color.Transparent)
            .selectable(active, role = Role.Tab) { choose(tab.ordinal) }.padding(vertical = 7.dp)
        val title: @Composable () -> Unit = {
            Text(tab.name, color = if (active) panels.ink else panels.sub,
                fontSize = if (rail || tabs.size == 2) 14.sp else 12.sp, lineHeight = 18.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
        }
        if (rail || tabs.size == 2) Row(base.heightIn(min = 42.dp).padding(horizontal = 8.dp),
            Arrangement.spacedBy(8.dp, if (rail) Alignment.Start else Alignment.CenterHorizontally), Alignment.CenterVertically) {
            WorkspaceIcon(tab.glyph)
            title()
        } else Column(base, horizontalAlignment = Alignment.CenterHorizontally) {
            WorkspaceIcon(tab.glyph)
            title()
            Box(Modifier.padding(top = 3.dp).width(24.dp).height(3.dp)
                .background(if (active) panels.violet else Color.Transparent, CircleShape))
        }
    }
    val modifier = Modifier.fillMaxWidth().selectableGroup().workspaceSurface().padding(4.dp)
    if (rail) Column(modifier) { tabs.forEach { item(it, Modifier.fillMaxWidth()) } }
    else Row(modifier) { tabs.forEach { item(it, Modifier.weight(1f)) } }
}

@Composable
private fun AgentUnavailable(serviceOnly: Boolean, tab: DesktopTab, select: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 14.dp)) {
        AppPanel(tinted = true) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                WorkspaceIcon(WorkspaceGlyph.Devices, Modifier.size(44.dp))
                Text(if (serviceOnly) "Open the Desktop Agent" else "Connect a desktop",
                    fontSize = 21.sp, fontWeight = FontWeight.Bold, color = panels.ink)
                Text(when {
                    serviceOnly -> "The unlock service is connected. Unlock your PC and open Autonion Agent to use Rules and Ask."
                    tab == DesktopTab.Ask -> "Choose a desktop in Devices, then select an AI model in the Agent’s settings."
                    tab == DesktopTab.Flows -> "Connect to a desktop or its unlock service in Devices to see available flows."
                    else -> "Open Autonion Agent on your PC and choose that desktop in Devices to manage rules."
                }, color = panels.sub)
                PanelButton(if (serviceOnly) "Open unlock flows" else "Go to Devices",
                    { select(if (serviceOnly) 2 else 0) }, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun PromptScreen() {
    val context = LocalContext.current
    val manager = CrossDeviceAutomationManager.getInstance(context)
    val viewModel = androidx.lifecycle.viewmodel.compose.viewModel { PromptViewModel(manager, context.applicationContext) }

    val inputQuery by viewModel.inputQuery.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val isAutomationActive by viewModel.isAutomationActive.collectAsState()
    val stopRequested by viewModel.stopRequested.collectAsState()
    val showHistory by viewModel.showHistory.collectAsState()
    val chatHistorySessions by viewModel.chatHistorySessions.collectAsState()
    val showSaveAsFlow by viewModel.showSaveAsFlow.collectAsState()
    val lastUserPrompt by viewModel.lastUserPrompt.collectAsState()
    val listState = rememberLazyListState()

    val isDark = isSystemInDarkTheme()

    LaunchedEffect(messages.size, messages.firstOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(0)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ─── Chat Header (New Chat + History) ────────────
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ask your desktop", Modifier.weight(1f), color = panels.ink,
                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                IconButton({ viewModel.toggleHistory() }) { Icon(Icons.Default.History, "History", tint = panels.sub) }
                IconButton({ viewModel.clearChat() }) { Icon(Icons.Default.Add, "New chat", tint = panels.sub) }
            }

            // ─── Messages ──────────────────────
            if (messages.isEmpty()) {
                // Empty State
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    EmptyChatState(viewModel::onQueryChanged)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    state = listState,
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    items(messages, key = { it.id }) { message ->
                        ChatBubble(message, isDark)
                    }
                }
            }

            // ─── Save as Flow Card ──────────────────────
            AnimatedVisibility(
                visible = showSaveAsFlow,
                enter = fadeIn(tween(300)) + expandVertically(tween(300)),
                exit = fadeOut(tween(200)) + shrinkVertically(tween(200))
            ) {
                SaveAsFlowCard(
                    defaultName = lastUserPrompt?.take(40) ?: "AI-Generated Flow",
                    onSave = { flowName -> viewModel.saveAsFlow(flowName) },
                    onDismiss = { viewModel.dismissSaveAsFlow() },
                    isDark = isDark
                )
            }

            // ─── Input Bar ──────────────────────
            if (isAutomationActive) {
                Button(
                    onClick = { viewModel.stopAutomation() },
                    enabled = !stopRequested,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (stopRequested)
                            MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        else
                            MaterialTheme.colorScheme.error,
                        disabledContainerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
                        disabledContentColor = Color.White.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    if (stopRequested) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White.copy(alpha = 0.7f),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Stopping...", color = Color.White.copy(alpha = 0.7f))
                    } else {
                        Text("Stop Automation", color = Color.White)
                    }
                }
            } else {
                ChatInputBar(
                    value = inputQuery,
                    onValueChange = viewModel::onQueryChanged,
                    onSend = viewModel::sendPrompt,
                    isDark = isDark
                )
            }
        }

        // ─── History Panel Overlay ──────────────────
        AnimatedVisibility(
            visible = showHistory,
            enter = fadeIn(tween(200)) + slideInHorizontally(tween(300)) { -it },
            exit = fadeOut(tween(200)) + slideOutHorizontally(tween(250)) { -it }
        ) {
            ChatHistoryPanel(
                sessions = chatHistorySessions,
                onSessionClick = { session ->
                    viewModel.loadChatSession(session.sessionId)
                },
                onDeleteSession = { viewModel.deleteSession(it.sessionId) },
                onClose = { viewModel.toggleHistory() }
            )
        }
    }
}

@Composable
private fun EmptyChatState(onPrompt: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppPanel(tinted = true) {
            Box {
                ContourWave(Modifier.align(Alignment.TopEnd).fillMaxWidth(.58f).height(78.dp))
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WorkspaceIcon(WorkspaceGlyph.Ask, Modifier.size(48.dp))
                    Text("What should your PC do?", fontSize = 22.sp,
                        color = panels.ink, fontWeight = FontWeight.Bold)
                    Text("Describe a task for the connected Agent. You can save it as a desktop flow afterward.",
                        color = panels.sub)
                }
            }
        }
        for (prompt in listOf("Open my Downloads folder", "Start the calculator")) {
            AppPanel { PanelRow(null, prompt, onClick = { onPrompt(prompt) }) }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage, isDark: Boolean) {
    val isUser = message.isUser
    val screenWidth = rememberScreenWidthDp()
    val bubbleMaxWidth = (screenWidth * 0.65f).coerceAtMost(480.dp)

    val systemBubbleBg = if (isDark) SystemBubbleBg else Color(0xFFE8ECF5)
    val systemBubbleText = if (isDark) Color.White else Color(0xFF1A1C1E)

    // Entrance animation
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = bubbleMaxWidth)
                    .clip(
                        RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        )
                    )
                    .background(
                        if (isUser) Brush.horizontalGradient(
                            listOf(AccentPurple, AccentBlue)
                        ) else Brush.horizontalGradient(
                            listOf(systemBubbleBg, systemBubbleBg)
                        )
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text(
                    text = message.text,
                    color = if (isUser) Color.White else systemBubbleText,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }

            // Timestamp
            Text(
                text = formatTime(message.timestamp),
                color = if (isDark) Color.White.copy(alpha = 0.3f) else Color.Black.copy(alpha = 0.35f),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    isDark: Boolean
) {
    val focusManager = LocalFocusManager.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 680.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(28.dp))
            .then(
                if (!isDark) Modifier.border(1.dp, Color.Black.copy(alpha = 0.06f), RoundedCornerShape(28.dp))
                else Modifier
            )
            .background(if (isDark) InputBarBg else Color.White.copy(alpha = 0.85f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    "Ask your desktop…",
                    color = if (isDark) Color.White.copy(alpha = 0.35f) else Color(0xFF1A1C1E).copy(alpha = 0.45f)
                )
            },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = AccentPurple,
                focusedTextColor = if (isDark) Color.White else Color(0xFF1A1C1E),
                unfocusedTextColor = if (isDark) Color.White else Color(0xFF1A1C1E)
            ),
            maxLines = 3,
            textStyle = LocalTextStyle.current.copy(fontSize = 15.sp)
        )

        // Send button
        val hasText = value.isNotBlank()
        val sendScale by animateFloatAsState(
            targetValue = if (hasText) 1f else 0.7f,
            animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
            label = "sendScale"
        )
        val sendAlpha by animateFloatAsState(
            targetValue = if (hasText) 1f else 0.3f,
            animationSpec = tween(200), label = "sendAlpha"
        )

        IconButton(
            onClick = {
                focusManager.clearFocus()
                onSend()
            },
            enabled = hasText,
            modifier = Modifier
                .scale(sendScale)
                .size(42.dp)
                .clip(CircleShape)
                .background(
                    if (hasText) Brush.horizontalGradient(listOf(AccentPurple, AccentBlue))
                    else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                )
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send",
                tint = if (hasText) Color.White else (if (isDark) Color.White.copy(alpha = sendAlpha) else Color.Black.copy(alpha = sendAlpha)),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun formatTime(timestamp: Long): String {
    return DateFormat.format("hh:mm a", Date(timestamp)).toString()
}

// ═══════════════════════════════════════════════════════════════
//  DESKTOP FLOWS TAB
// ═══════════════════════════════════════════════════════════════

@Composable
fun DesktopFlowsTab() {
    val context = LocalContext.current


    val crossManager = remember { CrossDeviceAutomationManager.getInstance(context) }
    val flowManager = crossManager.desktopFlowManager

    val desktopFlows by flowManager.desktopFlows.collectAsState()
    val isLoading by flowManager.isLoading.collectAsState()
    val runningFlowId by flowManager.runningFlowId.collectAsState()

    // Track progress
    var lastProgress by remember { mutableStateOf<FlowTriggerProgress?>(null) }
    LaunchedEffect(Unit) {
        flowManager.requestFlowList()
        flowManager.progressUpdates.collect { progress ->
            lastProgress = progress
            if (progress.status == FlowTriggerStatus.COMPLETED ||
                progress.status == FlowTriggerStatus.FAILED ||
                progress.status == FlowTriggerStatus.STOPPED) {
                kotlinx.coroutines.delay(5000)
                if (lastProgress?.flowId == progress.flowId) {
                    lastProgress = null
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header row with count + refresh
        val peers by remember(crossManager) { crossManager.deviceRepository.getAllDevices() }
            .collectAsState(initial = emptyList())
        val connected = peers.filter { it.isConnected }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Desktop Flows", color = panels.ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (connected.isNotEmpty()) Text("Available on " + connected.joinToString { it.name },
                    color = panels.sub, fontSize = 14.sp, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (isLoading) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = panels.soft)
            } else IconButton({ flowManager.requestFlowList() }) {
                Icon(Icons.Default.Refresh, "Refresh", tint = panels.soft)
            }
        }

        if (desktopFlows.isEmpty() && !isLoading) {
            // Empty state
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                DesktopFlowsEmptyState()
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(desktopFlows, key = { "${it.deviceId}/${it.id}" }) { manifest ->
                    DesktopFlowCard(
                        manifest = manifest,
                        desktop = connected.firstOrNull { it.id == manifest.deviceId && connected.size > 1 }?.name,
                        isRunning = runningFlowId == manifest.id,
                        anyFlowRunning = runningFlowId != null,
                        progress = lastProgress?.takeIf { it.flowId == manifest.id },
                        onTrigger = { flowManager.triggerFlow(manifest.id) },
                        onStop = { flowManager.stopFlow(manifest.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopFlowsEmptyState() {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        WorkspaceIcon(WorkspaceGlyph.Flows, Modifier.size(54.dp))
        Text("No desktop flows yet", Modifier.padding(vertical = 12.dp), color = panels.ink,
            fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text("Create a flow in the Desktop Agent, then refresh here.", color = panels.sub, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun DesktopFlowCard(
    manifest: DesktopFlowManifest,
    desktop: String?,
    isRunning: Boolean,
    anyFlowRunning: Boolean,
    progress: FlowTriggerProgress?,
    onTrigger: () -> Unit,
    onStop: () -> Unit
) {
    AppPanel(Modifier.animateContentSize(), tinted = isRunning) {
        val details = listOfNotNull(desktop,
            if (manifest.nodeCount == 1) "1 step" else "${manifest.nodeCount} steps",
            manifest.triggerType.takeUnless { it.isBlank() || it.equals("manual", true) })
        val description = manifest.description.takeIf(String::isNotBlank)?.plus("\n").orEmpty()
        PanelRow(null, manifest.name, description + details.joinToString(" · "),
            leading = { WorkspaceIcon(WorkspaceGlyph.Computer, Modifier.size(30.dp)) },
            trailing = {
                val color = if (isRunning) MaterialTheme.colorScheme.error else panels.soft
                FilledIconButton(onClick = if (isRunning) onStop else onTrigger,
                    enabled = isRunning || !anyFlowRunning,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = color.copy(.12f), contentColor = color)) {
                    Icon(if (isRunning) Icons.Default.Close else Icons.Default.PlayArrow,
                        if (isRunning) "Stop Flow" else "Run on Desktop")
                }
            })
        if (progress != null) {
            val tint = when (progress.status) {
                FlowTriggerStatus.FAILED -> MaterialTheme.colorScheme.error
                FlowTriggerStatus.STOPPED -> panels.sub
                else -> panels.soft
            }
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                if (progress.totalSteps > 0) LinearProgressIndicator(
                    progress = { (progress.currentStep.toFloat() / progress.totalSteps).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(), color = tint, trackColor = panels.edge)
                Text(progress.message, fontSize = 13.sp, color = tint, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

// ─── Save as Flow Card ───────────────────────────────────────
@Composable
private fun SaveAsFlowCard(
    defaultName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    isDark: Boolean
) {
    var flowName by remember(defaultName) { mutableStateOf(defaultName) }
    val cardBg = if (isDark) Color(0xFF1E2430) else Color(0xFFF0F2FF)
    val borderColor = AccentPurple.copy(alpha = 0.4f)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Title row with dismiss
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.AccountTree,
                    contentDescription = null,
                    tint = AccentPurple,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Save as Flow",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = if (isDark) Color.White else Color(0xFF1A1C1E)
                )
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = (if (isDark) Color.White else Color.Black).copy(alpha = 0.5f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                "Convert these AI actions into a reusable automation flow",
                fontSize = 12.sp,
                color = (if (isDark) Color.White else Color.Black).copy(alpha = 0.55f)
            )

            Spacer(Modifier.height(10.dp))

            // Flow name input
            OutlinedTextField(
                value = flowName,
                onValueChange = { flowName = it },
                label = { Text("Flow Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentPurple,
                    unfocusedBorderColor = borderColor,
                    focusedLabelColor = AccentPurple,
                    cursorColor = AccentPurple
                )
            )

            Spacer(Modifier.height(10.dp))

            // Save button
            Button(
                onClick = { if (flowName.isNotBlank()) onSave(flowName.trim()) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                enabled = flowName.isNotBlank()
            ) {
                Icon(
                    Icons.Default.AccountTree,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Save as Flow", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

package com.autonion.automationcompanion

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.window.layout.FoldingFeature
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.presentation.CrossDeviceAutomationScreen
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListScreen
import com.autonion.automationcompanion.features.flow_automation.ui.list.FlowListViewModel
import com.autonion.automationcompanion.features.nlu.IntentClassifier
import com.autonion.automationcompanion.features.omni_chatbot.OmniChatbotViewModel
import com.autonion.automationcompanion.features.omni_chatbot.ui.OmniChatbotScaffold
import com.autonion.automationcompanion.features.system_context_automation.SystemContextMainScreen
import com.autonion.automationcompanion.ui.*
import com.autonion.automationcompanion.ui.onboarding.OnboardingScreen
import com.autonion.automationcompanion.ui.theme.AppTheme
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Run on an empty preview emulator with -e posture book|tabletop|flat and -e rotation 0..3.
 * Exercise the real window layout and dialogs without granting permissions or connecting a desktop.
 */
class FoldableLayoutTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val ui get() = inst.uiAutomation
    private val ctx = inst.targetContext
    private val rotation = args.getString("rotation")?.toIntOrNull()
    private val posture = args.getString("posture")
    private val dark = mutableStateOf(false)
    private enum class Page { Welcome, Home, Triggers, Settings, Desktop, Flow, Chat }
    private val page = mutableStateOf(Page.Welcome)
    @Volatile private var hinge: Rect? = null
    @Volatile private var layout = ""
    private val tabletop get() = posture == "tabletop"

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        fun collect(node: AccessibilityNodeInfo) {
            if (node.isVisibleToUser) add(node)
            repeat(node.childCount) { node.getChild(it)?.let(::collect) }
        }
        ui.rootInActiveWindow?.let(::collect)
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun waitFor(title: String, tap: Boolean = false): Rect {
        val until = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < until) {
            val node = nodes().firstOrNull {
                it.text?.toString() == title || it.contentDescription?.toString() == title
            }
            if (node != null && (!tap || generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)) return bounds(node)
            // Graphics-layer fades do not necessarily invalidate Android’s cached node tree.
            ui.clearCache()
            SystemClock.sleep(200)
        }
        error("Missing $title on ${page.value} ($layout). Visible: " +
            nodes().mapNotNull { it.text ?: it.contentDescription }.take(22))
    }

    private fun checkScreen(tag: String, vararg visible: String) {
        // Some labels occur on both the outgoing and incoming page. Settle all
        // required controls before checking the rendered frame, including on slower AVDs.
        inst.waitForIdleSync()
        if (tag == "home") {
            waitFor("Open Omni-Chat")
            SystemClock.sleep(850)
        }
        ui.clearCache()
        visible.forEach { waitFor(it) }
        inst.waitForIdleSync()
        SystemClock.sleep(when (tag) {
            "chat" -> 1250
            else -> 370
        })
        ui.clearCache()
        val fold = hinge
        if (args.getString("shots") == "yes" && tag !in listOf("rules", "ask", "triggers")) {
            val shot = checkNotNull(ui.takeScreenshot())
            val scaled = Bitmap.createScaledBitmap(shot, 900, 900 * shot.height / shot.width, true)
            val mode = if (dark.value) "dark" else "light"
            File(ctx.cacheDir, "layout-$rotation-$posture-$mode-$tag.png").outputStream().use {
                scaled.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            scaled.recycle()
            shot.recycle()
        }
        if (fold != null) {
            for (node in nodes().filter { !it.text.isNullOrBlank() }) {
                val r = bounds(node)
                val spans = if (tabletop) r.top < fold.top && r.bottom > fold.bottom
                    else r.left < fold.left && r.right > fold.right
                check(!spans) { "$tag text ${node.text?.take(32)} at $r crosses hinge $fold" }
            }
        }
    }

    @Test fun controlsStayClearOfHinge() {
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish") && ctx.packageName.endsWith(".lanpreview"))
        assumeTrue(posture in listOf("book", "tabletop", "flat") && rotation in 0..3)
        val manager = CrossDeviceAutomationManager.getInstance(ctx)
        assumeTrue(!manager.isFeatureEnabled() && manager.deviceAuthManager.rememberedDevices().isEmpty())
        val tips = ctx.getSharedPreferences("autonion_onboarding", 0)
        val keys = listOf("has_seen_tip_system_context", "has_seen_tip_cross_device")
        val original = keys.associateWith { tips.all[it] as? Boolean }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    check(host.display?.rotation == rotation) { "Actual rotation ${host.display?.rotation}, requested $rotation" }
                    val list = ViewModelProvider(host)[FlowListViewModel::class.java]
                    val chat = OmniChatbotViewModel(ctx, IntentClassifier.getInstance(ctx), manager)
                    host.setContent {
                        val mode = if (dark.value) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                        val config = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                        }
                        CompositionLocalProvider(LocalConfiguration provides config) {
                            AppTheme(dark.value) {
                                val fold = separatingFold()
                                SideEffect {
                                    hinge = fold?.bounds
                                    layout = when (fold?.orientation) {
                                        FoldingFeature.Orientation.HORIZONTAL -> "tabletop"
                                        FoldingFeature.Orientation.VERTICAL -> "book"
                                        else -> "flat"
                                    }
                                }
                                when (page.value) {
                                    Page.Welcome -> OnboardingScreen({}, {})
                                    Page.Home -> HomeScreen({}, {}, {})
                                    Page.Triggers -> SystemContextMainScreen {}
                                    Page.Settings -> SettingsScreen({}, {})
                                    Page.Desktop -> CrossDeviceAutomationScreen {}
                                    Page.Flow -> FlowListScreen(list, {}, {}, {}, {}, {})
                                    Page.Chat -> {
                                        LaunchedEffect(Unit) { chat.expand() }
                                        OmniChatbotScaffold(chat, "home") { HomeScreen({}, {}, {}) }
                                    }
                                }
                            }
                        }
                    }
                }
                for (night in listOf(false, true)) {
                    tips.edit().remove(keys.first()).putBoolean(keys.last(), true).commit()
                    inst.runOnMainSync { dark.value = night; page.value = Page.Welcome }
                    waitFor("Get Started")
                    SystemClock.sleep(550)
                    check(layout == posture) { "Expected $posture, got $layout, hinge $hinge" }
                    checkScreen("welcome", "Welcome to Autonion", "Get Started", "Skip onboarding")
                    waitFor("Get Started", true)
                    waitFor("Continue")
                    SystemClock.sleep(450)
                    waitFor("Continue", true)
                    waitFor("Go to home")
                    page.value = Page.Home
                    checkScreen("home", "Gesture Recording", "UI Recognition AI", "Visual Triggers",
                        "Flow Builder", "System Context", "Debugger", "Cross-Device Sync")
                    if (nodes().any { it.text?.toString() == "Getting started" }) {
                        waitFor("Getting started", true)
                        waitFor("Getting Started")
                        ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                        waitFor("Visual Triggers")
                    }
                    page.value = Page.Triggers
                    checkScreen("tips", "Got it", "Show me how")
                    waitFor("Got it", true)
                    checkScreen("triggers", "Wi-Fi", "Location", "Battery level", "Apps", "Time of day", "New automation")
                    waitFor("Time of day", true)
                    checkScreen("time", "Time of day rules", "New automation")
                    page.value = Page.Settings
                    checkScreen("settings", "Settings", "Excluded apps", "Restore")
                    page.value = Page.Desktop
                    checkScreen("devices", "Cross-Device Sync", "Devices", "Flows", "Rules", "Ask")
                    val tabs = listOf("Devices", "Rules", "Flows", "Ask")
                    val tabPositions = tabs.map { waitFor(it).centerY() }
                    for (tab in tabs.drop(1)) {
                        waitFor(tab, true)
                        val guidance = when (tab) {
                            "Flows" -> "Connect to a desktop or its unlock service in Devices to see available flows."
                            "Ask" -> "Choose a desktop in Devices, then select an AI model in the Agent’s settings."
                            else -> "Open Autonion Agent on your PC and choose that desktop in Devices to manage rules."
                        }
                        checkScreen(tab.lowercase(), guidance, "Connect a desktop", "Go to Devices")
                        check(tabs.map { waitFor(it).centerY() } == tabPositions) { "Tab strip moved on $tab" }
                    }
                    waitFor("Go to Devices", true)
                    waitFor("Cross-Device Sync")
                    page.value = Page.Flow
                    checkScreen("flow", "Build your first flow", "New flow", "Record with assistance")
                    waitFor("New flow", true)
                    checkScreen("permission", "Accessibility Service Required", "Cancel", "Continue")
                    waitFor("Cancel", true)
                    waitFor("New flow")
                    page.value = Page.Chat
                    checkScreen("chat", "Browse FAQs", "Open Flow Builder", "Connect an assistant")
                }
            }
        } finally {
            tips.edit().apply {
                original.forEach { (key, value) -> if (value == null) remove(key) else putBoolean(key, value) }
            }.commit()
        }
    }
}

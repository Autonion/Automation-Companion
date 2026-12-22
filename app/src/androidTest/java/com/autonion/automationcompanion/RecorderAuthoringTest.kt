package com.autonion.automationcompanion

import android.accessibilityservice.AccessibilityServiceInfo
import com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper
import android.app.UiAutomation
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderModel
import com.autonion.automationcompanion.features.flow_automation.recorder.GuideAction
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderAssistant
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderHints
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps
import com.autonion.automationcompanion.features.flow_automation.recorder.ConversationPanel
import com.autonion.automationcompanion.features.flow_automation.recorder.ScreenLesson
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceExpression
import com.autonion.automationcompanion.features.flow_automation.recorder.TraceOrbView
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderReplyFailure
import com.autonion.automationcompanion.features.flow_automation.ui.editor.FlowEditorViewModel
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.semantic_automation.ui.SemanticAutomationActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the user buttons, including Android's projection grant, on a disposable emulator. */
@RunWith(AndroidJUnit4::class)
class RecorderAuthoringTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val repo = FlowRepository(context)
    private var restoreModel: (() -> Unit)? = null

    @org.junit.Before fun configureLoopbackModel() {
        val args = InstrumentationRegistry.getArguments()
        val backend = args.getString("guidedBackend") ?: return
        assumeTrue(Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val name = requireNotNull(args.getString("guidedModel"))
        val prefs = context.getSharedPreferences("inference_prefs", 0)
        val previousMode = prefs.getString("mode", null)
        val restoreBackend: () -> Unit
        when (backend) {
            "ollama" -> {
                val server = com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine.getInstance(context)
                val url = server.serverUrl.value
                val model = server.selectedModelName.value
                server.setServerUrl("http://127.0.0.1:11434")
                server.setModel(name)
                prefs.edit().putString("mode", "SERVER_LLM").commit()
                restoreBackend = { server.close(); server.setServerUrl(url); server.setModel(model) }
            }
            "cloud-loopback" -> {
                restoreBackend = configureCloudLoopback(name)
                prefs.edit().putString("mode", "CLOUD_API").commit()            }
            else -> error("Unknown test backend")
        }
        restoreModel = {
            restoreBackend()
            prefs.edit().putString("mode", previousMode).commit()
        }
    }

    private fun configureCloudLoopback(name: String): () -> Unit {
        val cloud = com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine.getInstance(context)
        val loopback = "http://127.0.0.1:11434/v1/chat/completions"
        assumeTrue("Use a disposable emulator without a cloud key", cloud.apiKey.isBlank() ||
            (cloud.apiKey == "loopback-test" && cloud.baseUrl == loopback))
        val key = cloud.apiKey
        val url = cloud.baseUrl
        val model = cloud.modelName
        val provider = SecurePrefsHelper.getProviderId(context)
        check(SecurePrefsHelper.saveConfiguration(context, "custom", loopback, name, "loopback-test"))
        return {
            check(SecurePrefsHelper.saveConfiguration(context, provider, url, model, key))
        }

    }

    @Test fun reviewLocalEmulatorPrompts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guidedBackend") == "ollama")
        RecorderPromptPass().inspectProposals()
    }

    @org.junit.After fun restoreLoopbackModel() { restoreModel?.invoke() }

    private fun nodes(): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) ui.clearCache()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            result.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        ui.windows.forEach { it.root?.let(::visit) }
        return result
    }

    private fun await(message: String, timeout: Long = 10000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(100)
        }
        val messages = nodes().filter { it.className == "android.widget.TextView" && it.packageName == context.packageName }
            .mapNotNull { it.text }.take(12)
        val tabs = nodes().filter { it.packageName?.toString() == "com.google.android.youtube" }
            .filter { it.contentDescription?.toString() in listOf("Home","Shorts") || it.text?.toString() == "Shorts" }
            .map { "${it.contentDescription ?: it.text} selected=${it.isSelected}" }
        val counts = nodes().mapNotNull { it.text?.toString() }.filter { it.startsWith("Taps ") }
        fail("$message. Recorder controls: $messages. Tabs: $tabs. Fixture counters: $counts")
    }

    private fun awaitModel(message: String, check: () -> Boolean) {
        await(message, 125000) {
            if (check()) return@await true
            val failure = nodes().asSequence().filter { it.packageName == context.packageName }
                .mapNotNull { it.text?.toString() }.firstOrNull { text ->
                    listOf("I couldn’t reach", "I couldn’t read", "The screen changed",
                        "The model named a control outside").any(text::startsWith)
                }
            if (failure != null) fail("$message. $failure")
            false
        }
    }

    private fun press(label: String, prefix: Boolean = false, targetPackage: String? = context.packageName,
                      acceptRecorderNotice: Boolean = true) {
        await("Could not press '$label'") {
            val visible = nodes()
            val target = visible.firstOrNull {
                (targetPackage == null || it.packageName == targetPackage) &&
                    listOf(it.text, it.contentDescription).any { value ->
                        if (prefix) value?.startsWith(label, true) == true else value?.toString().equals(label,true)
                    }
            } ?: run {
                if (targetPackage == context.packageName) {
                    val controls = visible.filter { it.packageName == context.packageName }
                    val expand = controls.firstOrNull { it.contentDescription == "Show assistant controls" }
                        ?: controls.firstOrNull { it.contentDescription == "More" && controls.any { n -> n.contentDescription == "Minimize assistant" } }
                    expand?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                return@await false
            }
            generateSequence(target) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        SystemClock.sleep(250)
        // These tests exercise recording using synthetic fixtures. Only respond to the
        // app's specific recording prompts, never to OS permission dialogs.
        if (acceptRecorderNotice && targetPackage == context.packageName) {
            fun displayed(title: String): Boolean {
                val end = SystemClock.uptimeMillis() + 2500
                do {
                    if (nodes().any { it.packageName == context.packageName && it.text?.toString() == title }) return true
                    SystemClock.sleep(80)
                } while (SystemClock.uptimeMillis() < end)
                return false
            }
            when {
                label == "Show me on screen" || label.startsWith("Allow · open ") ||
                    label.startsWith("Yes, open ") && label != "Yes, open this chat" ->
                    if (displayed("Allow Accessibility for recording?")) press("Allow and continue")
                label == "Ask assistant" || label == "Allow and continue" ->
                    if (displayed("Share with this assistant?")) press("Allow for this recording")
            }
        }
    }

    private fun enterReply(value: String) {
        await("Missing conversation field") {
            nodes().singleOrNull { it.packageName == context.packageName && it.isEditable }
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }) == true
        }
    }

    private fun replyToRecorder(value: String) {
        enterReply(value)
        press("Reply")
    }

    private fun assertTargetFormats() {
        await("Expected both recording formats before opening an editor") {
            val options = nodes().map { it.text?.toString() }
            "Screen Understanding" in options && "Image Match" in options
        }
    }

    private fun pickElement(title: String, button: String) {
        press(button)
        if (button == "Show me" || button == "Show me where it is") {
            assertTargetFormats()
            press("Screen Understanding")
        }
        await("Screen Understanding did not open") { nodes().any { it.contentDescription == "Captured screen" } }
        ui.waitForIdle(600, 4000)
        val target = android.graphics.Rect()
        await("Screen Understanding did not show $title in the capture") {
            nodes().firstOrNull { it.packageName == context.packageName && it.contentDescription?.toString().equals(title, true) }
                ?.getBoundsInScreen(target)
            !target.isEmpty
        }
        val x = target.exactCenterX()
        val y = target.exactCenterY()
        val time = SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        press("Use element")
    }

    private fun consent() {
        press("Continue")
        await("Android screen-sharing dialog did not expose a confirmation button") {
            nodes().firstOrNull { it.packageName == "com.android.systemui" && it.viewIdResourceName == "android:id/button1" &&
                it.isEnabled }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        SystemClock.sleep(800)
    }

    private fun openFixture(count: Int = 1) {
        context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", count))
        await("Fixture did not reach its requested layout") {
            val tree = nodes().filter { it.packageName == inst.context.packageName }
            tree.count { it.text?.toString().equals("Bookmarks", true) } == (if (count == -81) 1 else count) &&
                tree.any { it.text?.toString() == "Taps 0" }
        }
    }

    private fun awaitFixtureLaunch() {
        ui.waitForIdle(750, 6000)
        await("Fixture launch has not settled") {
            val target = ui.windows.singleOrNull { it.isFocused && it.root?.packageName == inst.context.packageName }
            val bounds = android.graphics.Rect()
            target?.getBoundsInScreen(bounds)
            !bounds.isEmpty && SystemClock.uptimeMillis() - AccessibilityRouter.lastWindowChangeMs >= 750
        }
    }

    private fun record(image: Boolean, youtube: Boolean = false) {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        awaitRecorderTestService(ui)
        val app = if (youtube) "YouTube" else "Recorder fixture"
        val hint = if (youtube) "Shorts" else "Bookmarks"
        if (!youtube) openFixture()
        val existing = repo.listAll().map { it.id }.toSet()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open $app and tap $hint")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        lateinit var editor: SemanticAutomationActivity
        scenario.onActivity { editor = it }
        try {
            recordInEditor(image, youtube, app, hint, existing, editor.taskId)
        } finally { inst.runOnMainSync { editor.finish() } }
    }

    private fun allowManualStart(app: String) {
        val start = "Allow · open $app and set as Start"
        chooseManualSetup(start)
        press(start)
    }

    private fun chooseManualSetup(expected: String) {
        await("Manual recording setup did not appear") {
            nodes().any { it.text?.toString() in listOf("Choose an app manually", expected) }
        }
        if (nodes().any { it.text?.toString() == "Choose an app manually" }) press("Choose an app manually")
    }

    private fun recordInEditor(image: Boolean, youtube: Boolean, app: String, hint: String,
                               existing: Set<String>, editorTask: Int) {
        allowManualStart(app)
        if (youtube) SystemClock.sleep(1000) else awaitFixtureLaunch()
        if (youtube && nodes().any { it.viewIdResourceName?.endsWith("permission_deny_button") == true ||
            it.text?.toString() == "Don’t allow" || it.text?.toString() == "Don't allow" }) {
            val deny = nodes().first { it.viewIdResourceName?.endsWith("permission_deny_button") == true ||
                it.text?.toString() == "Don’t allow" || it.text?.toString() == "Don't allow" }
            deny.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            SystemClock.sleep(800)
        }
        val youtubePackage = "com.google.android.youtube"
        if (youtube) press("Home", targetPackage = youtubePackage)
        if (!youtube && !image) {
            press("Open Screen Understanding")
            press("Cancel")
            await("Cancel changed the graph") { repo.latestDraft()?.nodes?.size == 1 }
        }
        pickElement(hint, "Open Screen Understanding")
        if (image) {
            press("Open Visual Trigger")
            consent()
            press("Save")
        } else {
            press("Save UI element")
        }
        await("Step was not added") { nodes().any { it.text?.toString() == "Step added." } }
        if (!youtube) await("Recording changed the tap counter") { nodes().any { it.text?.toString() == "Taps 0" } }
        press(if (image) "Run saved image actions" else "Test this tap")
        await("Test tap did not complete") { nodes().any { it.text?.toString() == "Action sent. Check the app to confirm the result." } }
        if (!youtube) await("Test did not increment the tap counter exactly once") { nodes().any { it.text?.toString() == "Taps 1" } }
        if (youtube) {
            await("YouTube did not select Shorts after Test") { shortsSelected() }
            press("Home", targetPackage = youtubePackage)
        }
        press("Finish · review graph")
        if (!youtube) {
            press("Undo")
            await("Undo left part of the recorded step in the draft") {
                repo.latestDraft()?.let { it.nodes.size == 1 && it.edges.isEmpty() } == true
            }
            press("Redo")
            await("Redo did not restore the node and edge") {
                repo.latestDraft()?.let { it.nodes.size == 2 && it.edges.size == 1 } == true
            }
        }
        press("Save", prefix = true)
        val graph = repo.listAll().single { it.id !in existing }
        try {
            assertEquals(2, graph.nodes.size)
            assertEquals(1, graph.edges.size)
            assertEquals(if (image) FlowNodeType.VISUAL_TRIGGER else FlowNodeType.SCREEN_ML,graph.nodes.last().nodeType)
            if (!youtube) {
                // Launch a clean fixture before replay to make the dispatch count independent of Test.
                openFixture()
                ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            }
            val completed = java.util.concurrent.CountDownLatch(1)
            val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
            val listener = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, intent: Intent?) { completed.countDown() }
            }
            events.registerReceiver(listener, android.content.IntentFilter("com.autonion.automationcompanion.flow.STATE_COMPLETED"))
            try {
                press("Run")
                if (image) consent()
                assertTrue("Replay did not complete", completed.await(15,java.util.concurrent.TimeUnit.SECONDS))
                if (youtube) await("YouTube did not select Shorts after Run") { shortsSelected() }
                if (!youtube) await("Saved graph did not tap once") { nodes().any { it.text?.toString() == "Taps 1" } }
            } finally { events.unregisterReceiver(listener) }
            if (image && !youtube) {
                val crop = graph.nodes.filterIsInstance<VisualTriggerNode>().single()
                assertTrue(crop.visionPresetJson.isNotBlank())
                val recovery = graph.addRecovery(crop, requireNotNull(crop.assistedPackage), MissingTargetAction.WAIT, 1)
                repo.save(recovery)
                checkImageFailure(graph.id, 0, "Target missing after 1 retry")
                context.getSystemService(android.app.ActivityManager::class.java).appTasks
                    .single { it.taskInfo?.taskId == editorTask }.moveToFront()
                await("Editor lost the failed step after the service stopped") {
                    nodes().any { it.text?.contains("Target missing after 1 retry") == true }
                }
                press("Review failed step")
                await("Review did not open the failed image step") {
                    nodes().any { it.text?.startsWith("Wait for image ·") == true }
                }
            }
        } finally { repo.delete(graph.id) }
    }

    private fun checkImageFailure(flowId: String, buttonCount: Int, reason: String) {
        openFixture(buttonCount)
        val errors = java.util.concurrent.LinkedBlockingQueue<String>()
        val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
        val listener = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: Intent?) {
                errors.add(intent?.getStringExtra("message").orEmpty())
            }
        }
        events.registerReceiver(listener, android.content.IntentFilter("com.autonion.automationcompanion.flow.STATE_ERROR"))
        try {
            context.startActivity(Intent(context, FlowMediaProjectionActivity::class.java)
                .setAction(FlowMediaProjectionActivity.ACTION_RUN_FLOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(FlowMediaProjectionActivity.EXTRA_FLOW_ID, flowId))
            consent()
            // The initial scan and one retry each use a six-second image window.
            // Allow for both scans, the one-second delay and app launch.
            val error = errors.poll(30, java.util.concurrent.TimeUnit.SECONDS)
                ?: throw AssertionError("Missing-image recovery did not finish after one retry")
            assertTrue("Unexpected image replay result: $error", error.contains(reason))
            await("Image failure dispatched a tap") { nodes().any { it.text?.toString() == "Taps 0" } }
        } finally { events.unregisterReceiver(listener) }
    }

    private fun shortsSelected() = nodes().any {
        it.packageName?.toString() == "com.google.android.youtube" && it.isSelected &&
            listOf(it.contentDescription, it.text).any { value -> value?.toString() == "Shorts" }
    }

    @Test fun decliningRecordingPreservesTheSetupAndDoesNotStartTheOrb() {
        assumeTrue(Build.MODEL.contains("sdk", true))
        prepareDemo()
        val before = repo.listDrafts()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        try {
            press("Show me on screen", acceptRecorderNotice = false)
            await("Missing disclosure with Accessibility already connected") {
                nodes().any { it.text?.toString() == "Allow Accessibility for recording?" }
            }
            press("Cancel")
            await("Setup did not survive decline") {
                val tree = nodes()
                tree.any { it.text?.toString() == "Show me on screen" } &&
                    tree.none { it.contentDescription?.toString() == "Show assistant controls" }
            }
            assertEquals(before, repo.listDrafts())
            assertEquals(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityRouter.eventMask())
        } finally { scenario.close() }
    }

    @Test fun revokingAccessibilityEndsRecordingAndKeepsApprovedStep() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open Recorder fixture and tap Bookmarks")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        lateinit var editor: SemanticAutomationActivity
        scenario.onActivity { editor = it }
        var draftId: String? = null
        try {
            allowManualStart("Recorder fixture")
            awaitFixtureLaunch()
            pickElement("Bookmarks", "Open Screen Understanding")
            press("Save UI element")
            await("Recorder did not offer the approved tap") { nodes().any { it.text?.toString() == "Test this tap" } }
            val committed = requireNotNull(repo.latestDraft())
            draftId = committed.id
            withRecorderServiceDisabled(ui) {
                await("Recording controls survived Accessibility being disabled") {
                    !AccessibilityRouter.isServiceConnected() && nodes().none { it.text?.toString() == "Test this tap" }
                }
                assertEquals(committed, repo.draft(committed.id))
                press("Record with assistance")
                chooseManualSetup("Enable Accessibility")
                await("Recorder did not request Accessibility again") { nodes().any { it.text?.toString() == "Enable Accessibility" } }
            }
        } finally {
            inst.runOnMainSync { editor.finish() }
            draftId?.let(repo::clearDraft)
        }
    }

    @Test fun denialAndRevocationPreserveCommittedDraft() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        awaitRecorderTestService(ui)
        ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open Recorder fixture and tap Bookmarks")
        context.startActivity(intent)
        fun resumedEditor() = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<SemanticAutomationActivity>().singleOrNull()
        try {
            allowManualStart("Recorder fixture")
            awaitFixtureLaunch()
            press("Open Visual Trigger")
            press("Continue")
            press("Cancel", targetPackage = "com.android.systemui")
            await("Projection denial did not return to recording") { nodes().any { it.text?.startsWith("Screen sharing stopped") == true } }
            pickElement("Bookmarks", "Open Screen Understanding")
            press("Save UI element")
            await("No committed draft") { repo.latestDraft()?.nodes?.size == 2 }
            val before = requireNotNull(repo.latestDraft())
            press("Open Visual Trigger")
            consent()
            press("Cancel")
            press("Open Visual Trigger")
            await("Visual Trigger did not reopen") { nodes().any { it.contentDescription == "Save" || it.text == "Save" } }
            context.stopService(Intent(context, com.autonion.automationcompanion.features.flow_automation.recorder.RecorderProjectionService::class.java))
            await("Revocation left a stale crop") { nodes().any { it.text?.startsWith("Screen sharing stopped") == true } }
            pickElement("Bookmarks", "Open Screen Understanding")
            await("Selected control did not return to the recorder") { nodes().any { it.text?.toString() == "Save UI element" } }
            try {
                ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
                await("Rotation retained a pending tap") {
                    val screen = nodes()
                    screen.any { it.text?.toString() == "Open Screen Understanding" } &&
                        screen.none { it.text?.toString() == "Save UI element" }
                }
            } finally { ui.setRotation(UiAutomation.ROTATION_UNFREEZE) }
            assertEquals(before, repo.draft(before.id))
            assertFalse(nodes().any { it.text?.toString() == "Save UI element" || it.text?.toString() == "Test this tap" })
            press("Finish · review graph")
            await("Flow editor did not return") { nodes().any { it.contentDescription == "Record with assistance" } }
            lateinit var previous: SemanticAutomationActivity
            inst.runOnMainSync {
                previous = requireNotNull(resumedEditor())
                previous.recreate()
            }
            await("Flow editor did not recreate") { previous.isDestroyed }
            press("Save", prefix = true)
            val recovered = requireNotNull(repo.load(before.id))
            assertEquals(before.nodes,recovered.nodes)
            assertEquals(before.edges,recovered.edges)
            repo.delete(recovered.id)
        } finally {
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
            inst.runOnMainSync { resumedEditor()?.finish() }
        }
    }

    // Single instrumentation invocation keeps the service alive across cases on physical devices.
    private val phoneDemo get() = InstrumentationRegistry.getArguments().getString("phoneDemo") == "fixture"
    private fun evidence(message: String) = inst.sendStatus(0, android.os.Bundle().apply {
        putString("stream", "\nSCREEN_TEST $message\n")
    })

    private fun prepareDemo() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && (Build.MODEL.contains("sdk", true) || phoneDemo))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        if (phoneDemo) {
            check(com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.activeRun.value == null)
            if (!AccessibilityRouter.isServiceConnected()) {
                evidence("waiting for Accessibility")
                await("Accessibility was not reconnected", 300000) { AccessibilityRouter.isServiceConnected() }
                evidence("Accessibility connected")
                SystemClock.sleep(1200)
            }
        } else awaitRecorderTestService(ui)
    }

    private fun demoConsent(replaying: Boolean) {
        if (!phoneDemo) {
            consent()
            if (!replaying) press("Save")
            return
        }
        evidence(if (replaying) "replay permission" else "crop permission")
        // On the phone the owner makes both system consent decisions.
        press("Continue")
        var clicked = false
        await("Waiting for crop review or replay after screen sharing", 150000) {
            val controls = nodes().filter { it.packageName == context.packageName }
            if (replaying) return@await controls.any { it.text?.toString()?.endsWith("Tap when ready") == true }
            // Some devices return directly to the review with an approved crop.
            if (controls.any { it.text?.toString() == "Review start" } &&
                controls.any { it.text?.toString()?.startsWith("Selected image") == true }) return@await true
            if (!clicked) {
                val save = controls.firstOrNull { it.text?.toString().equals("Save", true) ||
                    it.contentDescription?.toString().equals("Save", true) }
                if (save != null && controls.none { it.text?.toString() == "Trace" }) {
                    clicked = generateSequence(save) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            }
            false
        }
    }

    private fun demoEditor(block: (FlowEditorViewModel, String) -> Unit) {
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        lateinit var editor: FlowEditorViewModel
        var draftId: String? = null
        try {
            scenario.onActivity { editor = androidx.lifecycle.ViewModelProvider(it)[FlowEditorViewModel::class.java] }
            press("Show me on screen")
            val original = editor.state.value.graph
            check(original.nodes.size == 1 && !repo.exists(original.id) && repo.draft(original.id) == null)
            draftId = original.id
            block(editor, original.id)
        } finally {
            scenario.close()
            draftId?.let { repo.clearDraft(it) }
        }
    }

    /** No Accessibility or screen data required. Keep the configured and comparison results separate. */
    @Test fun directGeminiShownAction() {
        assumeTrue(phoneDemo && RecorderFreeComparison.googleOnly && RecorderFreeComparison.enabled)
        val initial = RecorderModel.selected(context)
        val cloud = requireNotNull(RecorderModel.configured(context, InferenceMode.CLOUD_API))
        check(cloud.endpoint == "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions")
        val words = "Give the chosen button a single ordinary touch."
        val trace = org.json.JSONObject()
        val outcomes = listOf(false, true).map { comparison ->
            val name = if (comparison) RecorderFreeComparison.flashLite else cloud.model
            val assistant = com.autonion.automationcompanion.features.flow_automation.recorder.RecorderAssistant { system, input ->
                if (comparison) RecorderFreeComparison.reply(cloud, system, input, trace)
                else cloud.reply(context, system, input, sessionChoice = true)
            }
            val start = SystemClock.elapsedRealtime()
            val attempt = runCatching { kotlinx.coroutines.runBlocking { assistant.shownAction(words, "target") } }
            val error = attempt.exceptionOrNull()
            val issue = if (error is RecorderReplyFailure) error.message else error?.javaClass?.simpleName
            evidence("Google model=$name class=${attempt.getOrNull()} issue=$issue ms=${SystemClock.elapsedRealtime()-start}")
            if (comparison) evidence("Google comparison $trace")
            check(RecorderModel.selected(context) == initial && RecorderModel.configured(context, cloud.mode) == cloud)
            attempt.getOrNull()
        }
        assertTrue("No usable action from either direct Gemini model", outcomes.any { it == "TAP" })
    }

    /** Exercise the same two requests through the comparison model without writing a phone setting. */
    @Test fun phoneTraceFlashLiteComparison() {
        assumeTrue(phoneDemo && RecorderFreeComparison.googleOnly && RecorderFreeComparison.enabled)
        val initial = RecorderModel.selected(context)
        val configured = requireNotNull(RecorderModel.configured(context, InferenceMode.CLOUD_API))
        val trace = org.json.JSONObject()
        val assistant = RecorderAssistant { system, input ->
            RecorderFreeComparison.reply(configured, system, input, trace)
        }
        fun measure(name: String, checkAnswer: suspend () -> Boolean): Boolean {
            val start = SystemClock.elapsedRealtime()
            val answer = runCatching { kotlinx.coroutines.runBlocking { checkAnswer() } }
            evidence("TRACE comparison ${RecorderFreeComparison.flashLite} $name passed=${answer.getOrNull()} " +
                "ms=${SystemClock.elapsedRealtime() - start} error=${answer.exceptionOrNull()?.javaClass?.simpleName} $trace")
            check(RecorderModel.selected(context) == initial && RecorderModel.configured(context, configured.mode) == configured)
            return answer.getOrNull() == true
        }
        val prompt = "In Recorder fixture, I’d like to go to Bookmarks."
        val apps = installedLaunchApps(context, assisted = true).map { it.appName to it.packageName }
        val namedPackage = RecorderHints.packageFor(prompt, apps)
        check(namedPackage == inst.context.packageName)
        val namedApp = apps.first { it.second == namedPackage }.first
        val review = measure("review") {
            val request = assistant.interpret(prompt, namedApp)
            check(trace.has("freeAttempts")) { "The comparison needs a real model request" }
            // RecorderSetup binds a shortened model label to the app explicitly named in the prompt.
            val resolvedPackage = namedPackage?.takeIf { request.app.isNotBlank() && namedApp.contains(request.app, true) }
            // Flow Builder accepts both a direct control and an explicit TAP in a reviewed plan.
            val plain = request.steps.isEmpty() && request.targets.singleOrNull().equals("Bookmarks", true)
            val plan = request.targets.isEmpty() && request.steps.singleOrNull()?.let {
                it.action == GuideAction.TAP && it.value.equals("Bookmarks", true)
            } == true
            evidence("TRACE comparison app=${request.app.take(60)} fixtureResolved=${resolvedPackage == inst.context.packageName} intent=${request.intent} " +
                "targets=${request.targets} steps=${request.steps.map { it.description }}")
            request.supported && resolvedPackage == inst.context.packageName && (plain || plan)
        }
        val action = measure("action") {
            assistant.shownAction("Give the chosen button a single ordinary touch.", "target") == "TAP"
        }
        assertTrue("Missing Google comparison review or action", review && action)
    }

    @Test fun phoneTraceOnDevice() = phoneTrace(InferenceMode.LOCAL_SLM)
    @Test fun phoneTraceOllama() = phoneTrace(InferenceMode.SERVER_LLM)
    @Test fun phoneTraceCloud() = phoneTrace(InferenceMode.CLOUD_API)

    /** Only synthetic prompts and the companion app. Never change the phone's default provider. */
    private fun phoneTrace(mode: InferenceMode) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(phoneDemo && args.getString("synthetic") == "true")
        prepareDemo()
        val initial = requireNotNull(RecorderModel.selected(context))
        val model = requireNotNull(RecorderModel.configured(context, mode))
        if (mode == InferenceMode.CLOUD_API) check(args.getString("reviewCloud") == "true" &&
            android.net.Uri.parse(model.endpoint).host == "generativelanguage.googleapis.com")
        fun display(m: RecorderModel) = if (m.mode == InferenceMode.LOCAL_SLM)
            java.io.File(m.model).nameWithoutExtension else m.model
        fun sheet(prompt: String, test: (FlowEditorViewModel) -> Unit) {
            openFixture()
            val intent = Intent(context, SemanticAutomationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("command", prompt)
            val fixtureId = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use { activity ->
                lateinit var editor: FlowEditorViewModel
                activity.onActivity { editor = androidx.lifecycle.ViewModelProvider(it)[FlowEditorViewModel::class.java] }
                // The canvas button has the same name as the sheet. Wait for the editable prompt
                // and the end of the sheet's entrance animation before changing its content.
                fun awaitSheet(expected: RecorderModel) {
                    var last = android.graphics.Rect()
                    var stable = 0
                    await("Missing or unstable Trace sheet for $mode", 20000) {
                        val tree = nodes().filter { it.packageName == context.packageName && it.isVisibleToUser }
                        val chip = tree.firstOrNull { it.contentDescription?.startsWith(display(expected) + " · ") == true }
                        val bounds = android.graphics.Rect().also { chip?.getBoundsInScreen(it) }
                        val ready = !bounds.isEmpty && tree.any { it.isEditable &&
                            (prompt.isEmpty() || it.text?.toString() == prompt) }
                        stable = if (ready && last == bounds) stable + 1 else 0
                        last = bounds
                        stable >= 3
                    }
                }
                awaitSheet(initial)
                val id = editor.state.value.graph.id
                check(!repo.exists(id) && repo.draft(id) == null)
                try {
                    press(display(initial) + " · ", prefix = true)
                    press(display(model), prefix = true)
                    if (initial != model) press("Use for this recording")
                    awaitSheet(model)
                    check(RecorderModel.selected(context) == initial)
                    test(editor)
                } finally {
                    activity.onActivity {
                        editor.closeRecorder()
                        // Prevent ON_STOP from recreating this synthetic recording.
                        check(editor.state.value.graph.id == id)
                        editor.discardRecording()
                    }
                    check(RecorderModel.selected(context) == initial)
                }
                id
            }
            check(repo.draft(fixtureId) == null) { "Fixture draft survived editor teardown" }
        }

        evidence("TRACE $mode model=${model.name} starting")
        sheet("") { editor ->
            val id = editor.state.value.graph.id
            press("Show me on screen")
            openFixture()
            ui.waitForIdle(500, 3500)
            press("Show assistant controls")
            val recorder = requireNotNull(editor.recorder)
            val panel = recorder.javaClass.getDeclaredField("conversation").apply { isAccessible = true }
                .get(recorder) as ConversationPanel
            check(panel.model == model)
            val words = "Tap Bookmarks"
            enterReply(words)
            press("More")
            press("Less")
            press("Minimize assistant")
            press("Show assistant controls")
            await("Draft missing after minimizing $mode") {
                nodes().any { it.isEditable && it.text?.toString() == words }
            }
            press("Reply")
            assertTargetFormats()
            press("Screen Understanding")
            press("Review start")
            press("I’ll open it · Save step")
            await("Expected a single saved target") { repo.draft(id)?.nodes?.size == 2 }
            press("Add condition")
            enterReply("If image is missing, swipe down every 3 seconds")
            press("Review condition")
            await("Retry choices missing for $mode") {
                val tree = nodes()
                tree.any { it.text?.toString() == "How many times should I retry?" } &&
                    tree.any { it.text?.toString() == "Until found or stopped" }
            }
            if (mode == InferenceMode.SERVER_LLM) press("Until found or stopped") else {
                press("Set a limit")
                enterReply("3")
                press("Apply")
            }
            await("Retry not applied for $mode") {
                repo.draft(id)?.nodes?.filterIsInstance<RepeatNode>()?.singleOrNull()?.let {
                    it.repeatCount == (if (mode == InferenceMode.SERVER_LLM) 0 else 3) &&
                        it.delayBetweenMs == 3000L
                } == true
            }
            val graph = requireNotNull(repo.draft(id))
            check(graph.nodes.filterIsInstance<ScreenMLNode>().single().recordedSelector?.packageName == inst.context.packageName)
            check(graph.nodes.filterIsInstance<GestureNode>().single().recordedSwipe?.direction == "down")
            check(nodes().any { it.packageName == inst.context.packageName && it.text?.toString() == "Taps 0" })
            press("Stop and review recording")
            evidence("TRACE $mode setup, model, draft, minimize, formats, save, retry graph, zero taps passed")
        }
        fun ask() = sheet("In Recorder fixture, I’d like to go to Bookmarks.") { editor ->
            var offline = false
            if (mode == InferenceMode.SERVER_LLM) {
                await("Missing verified server state") {
                    nodes().any { it.text?.toString() in listOf("Ollama · Connected", "Ollama · Offline", "Ollama · Model unavailable") }
                }
                offline = nodes().any { it.text?.toString() == "Ollama · Offline" }
                evidence("TRACE Ollama offline=$offline")
            }
            val start = SystemClock.elapsedRealtime()
            evidence("TRACE $mode Ask starting")
            press("Ask assistant")
            await("No answer for $mode", 140000) {
                nodes().any { it.packageName == context.packageName && it.isVisibleToUser &&
                    (it.text?.startsWith("Yes, open") == true || it.text?.toString() in
                        listOf("Retry", "Your answer", "Choose an installed app")) }
            }
            val messages = nodes().filter { it.packageName == context.packageName }.mapNotNull { it.text?.toString() }
            val reviewed = messages.any { it.startsWith("Yes, open Recorder fixture and find Bookmarks", true) }
            evidence("TRACE $mode Ask review=$reviewed ms=${SystemClock.elapsedRealtime() - start} " +
                messages.filter { it.startsWith("I couldn’t") || it.contains("limit", true) ||
                    it.startsWith("The assistant") || it.startsWith("Yes, open") }.take(2).joinToString().take(160))
            check(editor.recorder == null && editor.state.value.graph.nodes.size == 1)
            if (offline && !reviewed) {
                check(messages.any { it.startsWith("Ollama is offline") } && "Retry" in messages && "Switch assistant" in messages)
                check(nodes().any { it.isEditable && it.text?.contains("Bookmarks") == true })
                evidence("TRACE offline request stopped with an Ollama error. Draft, retry and manual switch retained.")
                return@sheet
            }
            assertTrue("Missing Bookmarks proposal for $mode", reviewed)
        }
        ask()
        if (mode == InferenceMode.SERVER_LLM && args.getString("repeatReview") == "true") ask()
    }

    @Test fun demonstratedModelHandoffs() {
        assumeTrue(phoneDemo && InstrumentationRegistry.getArguments().getString("synthetic") == "true")
        prepareDemo()
        val initial = RecorderModel.selected(context)
        val options = RecorderModel.available(context)
        evidence("default=${initial?.name} models=${options.joinToString { it.name }}")
        check(options.size == 3 && initial != null)
        demoEditor { vm, id ->
            openFixture()
            ui.waitForIdle(600, 4000)
            press("Show assistant controls")
            replyToRecorder("Tap Bookmarks whenever it appears")
            assertTargetFormats()
            press("Screen Understanding")
            val recorder = requireNotNull(vm.recorder)
            fun read(field: String) = recorder.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(recorder)
            val panel = read("conversation") as ConversationPanel
            val screen = read("lesson") as ScreenLesson
            val target = requireNotNull(screen.target)
            val others = options.filter { it != initial }
            val path = listOf(initial, others[0], others[1], initial, others[1], others[0], initial)
            val called = mutableSetOf<RecorderModel>()
            val missed = mutableListOf<InferenceMode>()
            for ((index, next) in path.withIndex()) {
                if (index > 0) {
                    val old = panel.model
                    val draft = "${index + 1} times"
                    enterReply(draft)
                    val previous = screen.intent
                    fun verify(model: RecorderModel) {
                        check(panel.model == model && screen.target === target && previous == screen.intent)
                        check(RecorderModel.selected(context) == initial && repo.draft(id) == null)
                        await("Partial reply lost") { nodes().any { it.packageName == context.packageName && it.isEditable && it.text?.toString() == draft } }
                    }
                    press("Switch assistant")
                    press(next.name)
                    press("Cancel")
                    verify(old)
                    press("Switch assistant")
                    press(next.name)
                    press("Use for this recording")
                    verify(next)
                    press("Reply")
                    await("Correction lost") { screen.intent?.watch?.limit == index + 1 && screen.target === target }
                    evidence("switch ${old.mode} to ${next.mode} retained target, correction, draft and default")
                }
                if (called.add(next)) {
                    val cloud = next.mode == InferenceMode.CLOUD_API
                    if (cloud) check(InstrumentationRegistry.getArguments().getString("reviewCloud") == "true" &&
                        android.net.Uri.parse(next.endpoint).host == "generativelanguage.googleapis.com")
                    val start = SystemClock.elapsedRealtime()
                    val words = "Give the chosen button a single ordinary touch."
                    val test = runCatching { kotlinx.coroutines.runBlocking {
                        val assistant = requireNotNull(panel.assistant)
                        assistant.shownAction(words, "target")
                    } }
                    val error = test.exceptionOrNull()
                    val issue = if (error is RecorderReplyFailure) error.message else error?.javaClass?.simpleName
                    evidence("live ${next.mode} class=${test.getOrNull()} error=$issue ms=${SystemClock.elapsedRealtime() - start}")
                    if (test.getOrNull() != "TAP") missed.add(next.mode)
                    check(screen.target === target && screen.intent?.watch?.mode == TargetWatch.Mode.EACH)
                }
            }
            press("Review start")
            press("I’ll open it · Save step")
            await("Corrected step not saved") { repo.draft(id)?.nodes?.last()?.targetWatch?.limit == 7 }
            val node = repo.draft(id)!!.nodes.last() as ScreenMLNode
            check(node.recordedSelector == target.control?.selector && node.recordedSelector?.packageName == inst.context.packageName)
            check(RecorderModel.selected(context) == initial)
            press("Stop and review recording")
            evidence("final graph retained target and limit 7, default unchanged")
            assertTrue("Action classification failed for $missed", missed.isEmpty())
        }
    }

    @Test fun traceOfflineOllamaNeverUsesCloud() {
        assumeTrue(Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guidedBackend") == "ollama")
        val server = com.autonion.automationcompanion.features.semantic_automation.ml.LocalServerLLMEngine.getInstance(context)
        val cloud = com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine.getInstance(context)
        val prefs = context.getSharedPreferences("inference_prefs", 0)
        val restore = configureCloudLoopback("test-cloud")
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        val cloudTrap = java.net.ServerSocket(0, 1, loopback)
        val ollama = java.net.ServerSocket(0, 3, loopback)
        val endpoint = "http://127.0.0.1:${ollama.localPort}"
        val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
        val engineModel = server.selectedModelName.value
        try {
            check(SecurePrefsHelper.saveConfiguration(context, "custom", "http://127.0.0.1:${cloudTrap.localPort}/v1/chat/completions", cloud.modelName, cloud.apiKey))
            prefs.edit().putString("mode", "CLOUD_API").commit()
            server.setServerUrl(endpoint)
            val model = requireNotNull(RecorderModel.configured(context, InferenceMode.SERVER_LLM))
            val original = requireNotNull(RecorderModel.selected(context))
            check(original.mode == InferenceMode.CLOUD_API)
            kotlin.concurrent.thread(isDaemon = true, name = "Trace test Ollama") {
                try {
                    while (!ollama.isClosed) ollama.accept().use { socket ->
                        socket.soTimeout = 3000
                        val reader = socket.getInputStream().bufferedReader()
                        val path = reader.readLine().split(" ")[1]
                        calls.add(path)
                        var size = 0
                        while (true) {
                            val line = reader.readLine() ?: return@use
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", true)) size = line.substringAfter(':').trim().toInt()
                        }
                        if (size > 0) reader.skip(size.toLong())
                        val body = if (path == "/api/tags") """{"models":[{"name":"$engineModel"}]}"""
                            else """{"message":{"role":"assistant","content":"{\"action\":\"TAP\"}"}}"""
                        val header = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n"
                        socket.getOutputStream().write((header + body).toByteArray())
                    }
                } catch (e: java.net.SocketException) { if (!ollama.isClosed) throw e }
            }
            val text = "Give the selected item a single ordinary touch"
            val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", text)
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use {
                press("test-cloud · Cloud")
                press(engineModel, prefix = true)
                press("Use for this recording")
                fun status(label: String) = await("Missing $label") {
                    nodes().any { it.isVisibleToUser && it.text?.startsWith("Ollama · $label") == true }
                }
                status("Connected")
                kotlinx.coroutines.runBlocking { model.reply(context, "Answer in JSON", "Test", sessionChoice = true) }
                check(calls.count { it == "/api/chat" } == 1)
                ollama.close()
                press("$engineModel · Ollama", prefix = true)
                status("Offline")
                press("Cancel")
                status("Offline")
                press("Ask assistant", acceptRecorderNotice = false)
                press("Cancel")
                check(nodes().any { it.isEditable && it.text?.toString() == text })
                press("Ask assistant", acceptRecorderNotice = false)
                press("Allow for this recording")
                await("Missing explicit Ollama connection error") {
                    nodes().any { it.text?.startsWith("Ollama is offline") == true }
                }
                check(RecorderModel.selected(context) == original)
                check(nodes().any { it.isEditable && it.text?.toString() == text })
                cloudTrap.soTimeout = 400
                try {
                    cloudTrap.accept().use { fail("An Ollama request reached the cloud endpoint") }
                } catch (_: java.net.SocketTimeoutException) { /* no request */ }
                evidence("Ollama online then offline, one local chat and zero cloud connections. Draft and cloud default retained.")
            }
        } finally {
            ollama.close()
            cloudTrap.close()
            prefs.edit().putString("mode", "SERVER_LLM").commit()
            restore()
        }
    }

    private fun requireExpandedReview() {
        await("Expected the review controls without tapping the orb") {
            nodes().any { it.contentDescription == "Minimize assistant" && it.isVisibleToUser }
        }
    }

    private fun touchCenter(bounds: android.graphics.Rect) {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.injectInputEvent(event, true)) } finally { event.recycle() }
        }
    }

    // Window bounds during the transition are separate from the eventual
    // placement check. Sample only the synthetic fixture when opted in.
    private fun observeKeyboardOpening(description: String, settle: Long, focus: () -> Unit) {
        if (InstrumentationRegistry.getArguments().getString("sampleKeyboard") != "true") {
            focus()
            SystemClock.sleep(settle)
            return
        }
        val panel = nodes().first { it.contentDescription == "Minimize assistant" }.windowId
        evidence("Watching keyboard for $description")
        val start = SystemClock.uptimeMillis()
        focus()
        var samples = 0
        var overlaps = 0
        var peak = 0
        var lastOverlap = -1L
        do {
            val windows = ui.windows
            val keyboard = windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val assistant = windows.firstOrNull { it.id == panel }
            if (keyboard != null && assistant != null) {
                val ime = android.graphics.Rect().also(keyboard::getBoundsInScreen)
                val bounds = android.graphics.Rect().also(assistant::getBoundsInScreen)
                if (ime.height() > 100 && !bounds.isEmpty) {
                    samples++
                    if (bounds.intersect(ime)) {
                        overlaps++
                        peak = maxOf(peak, bounds.height())
                        lastOverlap = SystemClock.uptimeMillis() - start
                    }
                }
            }
            SystemClock.sleep(16)
        } while (SystemClock.uptimeMillis() - start < 1000)
        evidence("$description IME samples=$samples overlap=$overlaps maxPx=$peak lastOverlapMs=$lastOverlap")
    }

    // The dock can clear the IME while its own ScrollView clips the reply row.
    // Check both touch targets, including padding inside the rounded panel.
    private fun fullReplyRow(description: String) {
        val minHeight = (context.resources.displayMetrics.density * 48).toInt()
        val gap = (context.resources.displayMetrics.density * 8).toInt()
        await("Clipped reply field or send button during $description", 4000) {
            val tree = nodes()
            val handle = tree.firstOrNull { it.contentDescription == "Minimize assistant" } ?: return@await false
            val panel = android.graphics.Rect().also(handle.window::getBoundsInScreen)
            val controls = tree.filter { it.windowId == handle.windowId && it.isVisibleToUser }
            val field = controls.singleOrNull { it.isEditable } ?: return@await false
            val send = controls.singleOrNull { it.contentDescription == "Reply" } ?: return@await false
            listOf(field, send).all { view ->
                val box = android.graphics.Rect().also(view::getBoundsInScreen)
                panel.contains(box) && box.height() >= minHeight && panel.bottom - box.bottom >= gap
            }
        }
        evidence("Full reply and send controls visible during $description")
    }

    private fun aboveKeyboard(description: String) {
        await("Keyboard overlapped $description or was missing", 12000) {
            val keyboard = ui.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?: return@await false
            val handle = nodes().firstOrNull { it.contentDescription == "Minimize assistant" ||
                it.contentDescription == "Show assistant controls" } ?: return@await false
            val ime = android.graphics.Rect().also(keyboard::getBoundsInScreen)
            val assistant = android.graphics.Rect().also { handle.window.getBoundsInScreen(it) }
            ime.height() > 100 && assistant.height() > 0 && assistant.bottom <= ime.top
        }
    }

    @Test fun traceRapidModelChangesAndIdleMotion() {
        assumeTrue(phoneDemo || (Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guidedBackend") == "ollama"))
        prepareDemo()
        val initial = requireNotNull(RecorderModel.selected(context))
        val restore = if (phoneDemo) null else configureCloudLoopback("picker-test")
        val alternate = if (phoneDemo) RecorderModel.available(context).first { it != initial } else
            requireNotNull(RecorderModel.configured(context, InferenceMode.CLOUD_API))
        fun display(model: RecorderModel) = if (model.mode == InferenceMode.LOCAL_SLM)
            java.io.File(model.model).nameWithoutExtension else model.model
        val prompt = "Open Recorder fixture and tap Bookmarks."
        try {
            val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", prompt)
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use { activity ->
                // Exercise picker → prompt → confirmation → prompt without waiting for animations.
                fun choose(label: String) = await("Missing visible picker action $label") {
                    val target = nodes().firstOrNull { n -> n.packageName == context.packageName && n.isVisibleToUser &&
                        (n.text?.toString() == label || n.contentDescription?.startsWith(label) == true) }
                    target != null && generateSequence(target) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                repeat(2) {
                    choose(display(initial) + " · ")
                    choose(display(alternate))
                    choose("Use for this recording")
                    choose(display(alternate) + " · ")
                    choose(display(initial))
                    choose("Use for this recording")
                }
                press("Ask assistant")
                await("Review missing after rapid height changes") {
                    nodes().any { it.isVisibleToUser && it.text?.startsWith("Yes, open Recorder fixture and find Bookmarks") == true }
                }
                activity.onActivity {
                    val editor = androidx.lifecycle.ViewModelProvider(it)[FlowEditorViewModel::class.java]
                    check(editor.recorder == null && editor.state.value.graph.nodes.size == 1)
                }
                check(RecorderModel.selected(context) == initial)
                evidence("Rapid picker changes retained prompt, visible review and default")
            }
        } finally { restore?.invoke() }
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            evidence("Trace motion disabled in Android settings")
            return
        }
        demoEditor { vm, _ ->
            openFixture()
            val recorder = requireNotNull(vm.recorder)
            val face = recorder.javaClass.getDeclaredField("orb").apply { isAccessible = true }.get(recorder) as TraceOrbView
            fun pixels(): android.graphics.Bitmap {
                lateinit var frame: android.graphics.Bitmap
                inst.runOnMainSync {
                    check(face.isShown && face.width > 0 && face.height > 0)
                    frame = android.graphics.Bitmap.createBitmap(face.width, face.height, android.graphics.Bitmap.Config.ARGB_8888)
                    face.draw(android.graphics.Canvas(frame))
                }
                return frame
            }
            await("Missing idle orb") { nodes().any { it.contentDescription == "Show assistant controls" } }
            val start = pixels()
            try {
                await("Idle expression did not move", 5000) {
                    val next = pixels()
                    try { start.width == next.width && start.height == next.height && !start.sameAs(next) }
                    finally { next.recycle() }
                }
            } finally { start.recycle() }
            evidence("Idle Trace changed rendered pixels while the recorder waited for input")
            press("Show assistant controls")
            press("Stop and review recording")
        }
    }

    @Test fun phoneDirectTapCounter() = phoneHighlightedTap(false)
    @Test fun phoneYouTubeSearchKeyboard() = phoneHighlightedTap(true)

    /** Real touch events in the clone. Never submit a query, select a video or change the default. */
    private fun phoneHighlightedTap(youtube: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(phoneDemo && args.getString("synthetic") == "true")
        if (youtube) assumeTrue(args.getString("phoneSearch") == "true")
        prepareDemo()
        val initial = requireNotNull(RecorderModel.selected(context))
        val local = requireNotNull(RecorderModel.configured(context, InferenceMode.LOCAL_SLM))
        fun display(m: RecorderModel) = if (m.mode == InferenceMode.LOCAL_SLM)
            java.io.File(m.model).nameWithoutExtension else m.model
        val pkg = if (youtube) "com.google.android.youtube" else inst.context.packageName
        val app = if (youtube) "YouTube" else "Recorder fixture"
        val target = if (youtube) "Search" else "Bookmarks"
        val prompt = if (youtube) "Open Youtube and play one piece" else "Open Recorder fixture and tap Bookmarks."
        if (youtube) {
            context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(pkg)))
            await("Missing YouTube") { nodes().any { it.packageName == pkg } }
            ui.waitForIdle(600, 4000)
            if (nodes().any { it.packageName == pkg && it.isEditable }) {
                ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                ui.waitForIdle(500, 3000)
            }
            if (nodes().any { it.packageName == pkg && it.contentDescription?.toString() == "Home" })
                press("Home", targetPackage = pkg)
            await("No Search icon on YouTube home", 15000) {
                nodes().any { it.packageName == pkg && it.contentDescription?.toString().equals("Search", true) }
            }
        } else openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("command", prompt)
        androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use { activity ->
            lateinit var editor: FlowEditorViewModel
            activity.onActivity { editor = androidx.lifecycle.ViewModelProvider(it)[FlowEditorViewModel::class.java] }
            val id = editor.state.value.graph.id
            check(!repo.exists(id) && repo.draft(id) == null)
            try {
                await("Missing setup") { nodes().any { it.isEditable && it.text?.toString() == prompt } }
                if (initial != local) {
                    press(display(initial) + " · ", prefix = true)
                    press(display(local), prefix = true)
                    press("Use for this recording")
                }
                await("On-device model and source label") {
                    val visible = nodes().filter { it.packageName == context.packageName && it.isVisibleToUser }
                    visible.any { it.contentDescription?.startsWith(display(local) + " · On device") == true } &&
                        visible.any { it.text?.toString() == "On device" }
                }
                evidence("TRACE $app setup on-device label visible")
                SystemClock.sleep(1100)
                val start = SystemClock.elapsedRealtime()
                press("Ask assistant")
                val yes = "Yes, open $app and find $target"
                await("Missing proposal for $app", 25000) {
                    nodes().any { it.text?.startsWith(yes, true) == true && it.isVisibleToUser }
                }
                evidence("TRACE $app literal review ms=${SystemClock.elapsedRealtime() - start}")
                check(editor.recorder == null && repo.draft(id) == null)
                press(yes, prefix = true)
                fun proposal(): android.graphics.Rect {
                    var bounds = android.graphics.Rect()
                    await("No verified direct $target proposal", 35000) {
                        val recorder = editor.recorder ?: return@await false
                        fun field(name: String) = recorder.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(recorder)
                        val chosen = field("selected") as? com.autonion.automationcompanion.features.flow_automation.recorder.RecorderControl
                            ?: return@await false
                        if (!chosen.selector.title.equals(target, true) || chosen.selector.packageName != pkg ||
                            field("highlightAction") == null || (field("conversation") as ConversationPanel).model != local) return@await false
                        val marker = field("highlight") as? android.view.View ?: return@await false
                        val params = marker.layoutParams as? android.view.WindowManager.LayoutParams ?: return@await false
                        if (params.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) return@await false
                        bounds = android.graphics.Rect(chosen.bounds)
                        val tree = nodes()
                        tree.any { it.isVisibleToUser && it.contentDescription == "Minimize assistant" } &&
                            tree.any { it.contentDescription == "Retry search" && it.isEnabled } &&
                            tree.any { it.text?.startsWith("Tap the highlight") == true && it.isVisibleToUser }
                    }
                    return bounds
                }
                proposal()
                press("Retry search")
                val bounds = proposal()
                evidence("TRACE $app expanded, retry highlighted $target again")
                SystemClock.sleep(1400)
                check(repo.draft(id)?.nodes?.size == 1)
                check(nodes().any { it.packageName == pkg && (it.text ?: it.contentDescription)?.toString().equals(target, true) &&
                    android.graphics.Rect().also(it::getBoundsInScreen).contains(bounds.centerX(), bounds.centerY()) })
                touchCenter(bounds)
                await("Missing single saved $target", 20000) {
                    val graph = repo.draft(id)
                    graph?.nodes?.size == 2 && graph.nodes.filterIsInstance<ScreenMLNode>()
                        .singleOrNull()?.recordedSelector?.title.equals(target, true)
                }
                if (youtube) {
                    await("Expected One Piece search approval", 35000) {
                        val tree = nodes()
                        tree.any { it.packageName == pkg && it.isEditable } &&
                            tree.any { it.packageName == context.packageName && it.text?.contains("one piece", true) == true } &&
                            tree.any { it.contentDescription == "Retry search" && it.isEnabled } &&
                            tree.any { it.contentDescription == "Minimize assistant" }
                    }
                    val input = nodes().first { it.packageName == pkg && it.isEditable }
                    if (!input.isFocused) touchCenter(android.graphics.Rect().also(input::getBoundsInScreen))
                    SystemClock.sleep(850)
                    aboveKeyboard("YouTube Search")
                    press("Minimize assistant")
                    aboveKeyboard("Trace in YouTube")
                    press("Show assistant controls")
                    evidence("TRACE YouTube Search tap saved once, query pending, expanded and minimized clear of IME")
                } else {
                    await("Expected a single tap") { nodes().any { it.packageName == pkg && it.text?.toString() == "Taps 1" } }
                    SystemClock.sleep(1800)
                    assertTrue(nodes().any { it.packageName == pkg && it.text?.toString() == "Taps 1" })
                    evidence("TRACE one actual button tap and one saved node, no duplicate after 1.8 seconds")
                }
                check(repo.draft(id)?.nodes?.size == 2)
            } finally {
                activity.onActivity { editor.recorder?.close() }
                repo.clearDraft(id)
                check(RecorderModel.selected(context) == initial)
            }
        }
    }

    @Test fun traceDirectSearchTapAndKeyboard() {
        assumeTrue(phoneDemo || (Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guided") == "true"))
        prepareDemo()
        val pkg = inst.context.packageName
        context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("count", -2).putExtra("newToolbar", false))
        await("No media fixture") { nodes().any { it.packageName == pkg && it.text?.toString() == "Home" } }
        val existing = repo.listDrafts().map { it.id }
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Recorder fixture and play one piece"))
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Search")
            fun proposal(title: String): android.graphics.Rect {
                var bounds = android.graphics.Rect()
                await("Missing review for $title", 20000) {
                    val tree = nodes()
                    val control = tree.firstOrNull { it.packageName == pkg && it.text?.toString() == title }
                        ?: return@await false
                    bounds = android.graphics.Rect().also(control::getBoundsInScreen)
                    tree.any { it.text?.toString() == "Save, tap and continue" && it.isEnabled && it.isVisibleToUser } &&
                        tree.any { it.contentDescription == "Retry search" && it.isEnabled } &&
                        tree.any { it.contentDescription == "Minimize assistant" }
                }
                return bounds
            }
            proposal("Home")
            val id = repo.listDrafts().single { it.id !in existing }.id
            press("Retry search")
            val home = proposal("Home")
            assertEquals(1, repo.draft(id)!!.nodes.size)
            touchCenter(home)
            val search = proposal("Search")
            assertEquals(2, repo.draft(id)!!.nodes.size)
            press("Retry search")
            proposal("Search")
            assertEquals(2, repo.draft(id)!!.nodes.size)
            touchCenter(search)
            await("Expected a pending search query") {
                nodes().any { it.text?.toString() == "Save, search and find results" && it.isVisibleToUser }
            }
            val graph = requireNotNull(repo.draft(id))
            assertEquals(listOf("Home", "Search"), graph.nodes.filterIsInstance<ScreenMLNode>().map { it.recordedSelector?.title })
            assertEquals(3, graph.nodes.size)
            val field = nodes().first { it.packageName == pkg && it.isEditable }
            observeKeyboardOpening("app input", 650) {
                touchCenter(android.graphics.Rect().also(field::getBoundsInScreen))
            }
            aboveKeyboard("app input")
            fullReplyRow("app input")
            press("Minimize assistant")
            aboveKeyboard("minimized Trace")
            press("Show assistant controls")
            fullReplyRow("expanded Trace with app keyboard")
            val reply = nodes().single { it.packageName == context.packageName && it.isEditable }
            observeKeyboardOpening("Trace reply", 700) {
                check(reply.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            aboveKeyboard("Trace reply")
            fullReplyRow("Trace reply")
            enterReply("Actually play something else")
            assertEquals(3, repo.draft(id)!!.nodes.size)
            evidence("Direct Home and Search taps saved once each. Retry made no edits. App and recorder keyboards passed.")
        } finally {
            var created: String? = null
            scenario.onActivity {
                val editor = androidx.lifecycle.ViewModelProvider(it)[FlowEditorViewModel::class.java]
                created = editor.state.value.graph.id
                editor.recorder?.close()
            }
            scenario.close()
            created?.takeUnless { it in existing }?.let { repo.clearDraft(it) }
        }
    }

    @Test fun traceSmileIsContinuousAtRecorderSizes() {
        inst.runOnMainSync {
            val face = TraceOrbView(context)
            for (size in listOf(24, 40, 56)) {
                face.layout(0, 0, size, size)
                val pixels = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                try {
                    val canvas = android.graphics.Canvas(pixels)
                    for (state in TraceExpression.entries) {
                        face.show(state)
                        face.draw(canvas)
                        // Sample both ends and the middle. A dot or a cutout at either end is a regression.
                        val mouth = state.mouth
                        val middleX = (mouth[0] + mouth[6]) / 2
                        val middleY = (mouth[1] + 3 * mouth[3] + 3 * mouth[5] + mouth[7]) / 8
                        for ((x, y) in listOf(mouth[0] to mouth[1], middleX to middleY, mouth[6] to mouth[7])) {
                            val color = pixels.getPixel((x * size / 128).toInt(), (y * size / 128).toInt())
                            val blue = android.graphics.Color.blue(color)
                            val green = android.graphics.Color.green(color)
                            assertTrue("Smile missing in $state at $size", blue > 95)
                            assertEquals("$state smile at $size", state == TraceExpression.FOUND ||
                                state == TraceExpression.SAVED, green > blue)
                        }
                    }
                } finally { pixels.recycle() }
            }
        }
    }

    @Test fun orbKeepsTypedReplyAcrossToolsAndMinimize() {
        assumeTrue(Build.MODEL.contains("sdk", true) || phoneDemo)
        prepareDemo()
        demoEditor { _, id ->
            openFixture()
            press("Show assistant controls")
            val words = "Tap Bookmarks whenever it appears"
            fun editReply() {
                await("Could not focus the reply field") {
                    nodes().firstOrNull { it.packageName == context.packageName && it.isEditable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("The overlay did not take keyboard focus") {
                    nodes().any { it.packageName == context.packageName && it.isEditable && it.isFocused }
                }
            }
            editReply()
            enterReply(words)
            press("More")
            press("Less")
            press("Minimize assistant")
            await("The collapsed orb should leave the app visible") {
                val handle = nodes().firstOrNull { it.contentDescription == "Show assistant controls" }
                    ?: return@await false
                val bounds = android.graphics.Rect().also(handle::getBoundsInScreen)
                val density = context.resources.displayMetrics.density
                bounds.width() / density in 55f..57f && bounds.height() / density in 55f..57f &&
                    nodes().none { it.contentDescription == "Reply" && it.isVisibleToUser }
            }
            press("Show assistant controls")
            editReply()
            await("Reply lost after minimizing") { nodes().any { it.isEditable && it.text?.toString() == words } }
            ui.waitForIdle(500, 4000)
            press("Reply")
            assertTargetFormats()
            press("Screen Understanding")
            await("The proposed step did not survive keyboard dismissal") {
                nodes().any { it.text?.toString() == "Review start" && it.isVisibleToUser }
            }
            assertNull(repo.draft(id))
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            press("Stop and review recording")
            press("Keep recording")
            await("Lost the unapproved step") { nodes().any { it.text?.toString() == "Review start" } }
            press("Stop and review recording")
            press("Return to Flow Builder")
        }
    }

    @Test fun demonstrateElementFromEmptyPrompt() = demonstrate(false)
    @Test fun demonstrateImageFromEmptyPrompt() = demonstrate(true)
    @Test fun replayDemonstratedImage() = demonstrate(true, replay = true)

    @Test fun replaySixImageAppearances() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("repeatImages") == "true")
        demonstrate(true, replay = true, replayCount = 6)
    }

    /** Only on a disposable Pixel Fold AVD. Exercise Android's actual capture and replay grants. */
    @Test fun replayImageAcrossFold() = replayBetweenDisplays(startClosed = true)
    @Test fun replayImageAcrossRefold() = replayBetweenDisplays(startClosed = false)

    private fun replayBetweenDisplays(startClosed: Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("foldReplay") == "true" &&
            Build.HARDWARE in listOf("ranchu", "goldfish") && Build.VERSION.SDK_INT >= 34)
        val states = shellOutput("cmd device_state print-states")
        assumeTrue("identifier=0, name='CLOSED'" in states && "identifier=2, name='OPENED'" in states)
        val broadcasts = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
        val errors = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: Intent) {
                evidence("Replay failed: ${intent.getStringExtra("message")}")
            }
        }
        broadcasts.registerReceiver(errors, android.content.IntentFilter("com.autonion.automationcompanion.flow.STATE_ERROR"))
        try {
            changePosture(if (startClosed) 0 else 2)
            demonstrate(true, replay = true, replayPosture = if (startClosed) 2 else 0)
        } finally {
            broadcasts.unregisterReceiver(errors)
            shellOutput("cmd device_state state reset")
            shellOutput("input keyevent KEYCODE_WAKEUP")
            shellOutput("wm dismiss-keyguard")
        }
    }

    private fun shellOutput(command: String) =
        android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun changePosture(state: Int): Boolean {
        val previous = shellOutput("cmd device_state print-state").trim()
        val before = shellOutput("wm size")
        shellOutput("cmd device_state state $state")
        await("Display did not switch to posture $state", 15000) {
            shellOutput("cmd device_state print-state").trim() == state.toString() &&
                (previous == state.toString() || shellOutput("wm size") != before)
        }
        SystemClock.sleep(1200)
        val locked = context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        shellOutput("input keyevent KEYCODE_WAKEUP")
        shellOutput("wm dismiss-keyguard")
        evidence("Posture $state " + shellOutput("wm size").trim() + " locked=$locked")
        return locked
    }

    private fun bookmarkBounds(): android.graphics.Rect {
        val target = nodes().single { it.packageName == inst.context.packageName && it.text?.toString().equals("Bookmarks", true) }
        return android.graphics.Rect().also(target::getBoundsInScreen)
    }

    @Test fun addingALaterStepRequiresAnAppearanceLimit() = demonstrate(false, continueWatch = true)

    // press() can open More automatically. Check the actual front of the panel before using it.
    private fun expectNextStepActions(withCondition: Boolean) {
        await("Expected the next step and finish controls without opening More") {
            val visible = nodes().filter { it.packageName == context.packageName && it.isVisibleToUser }
            val buttons = visible.filter { it.isClickable && it.isEnabled }.map { it.text?.toString() }
            visible.any { it.contentDescription == "More" } && "Add next step" in buttons &&
                "Finish and review flow" in buttons && ("Add condition" in buttons) == withCondition
        }
    }

    private fun pointAtFixture(label: String) {
        await("Point picker missing") { nodes().any { it.text?.toString() == "Point to a target" } }
        val target = nodes().first { it.packageName == inst.context.packageName && it.text?.toString().equals(label, true) }
        touchCenter(android.graphics.Rect().also(target::getBoundsInScreen))
        await("Pointing must select, without tapping") {
            nodes().any { it.text?.toString() == "What should happen with this target?" }
        }
    }

    @Test fun showOnScreenAddsAnotherTargetWithoutOpeningMore() {
        prepareDemo()
        demoEditor { editor, id ->
            openFixture()
            press("Show assistant controls")
            press("Point on screen")
            pointAtFixture("Bookmarks")
            press("Tap once")
            assertTargetFormats()
            press("Screen Understanding")
            press("Review start")
            press("I’ll open it · Save step")
            expectNextStepActions(withCondition = true)
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            val shot = ui.takeScreenshot()
            java.io.File(context.cacheDir, "phase-d-trace.png").outputStream().use {
                shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            shot.recycle()
            evidence("First saved step offers Add next step, Add condition and Finish")

            // The next point must inspect the new screen, without reusing the previous selector.
            context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -7))
            await("Missing second screen") { nodes().any { it.text?.toString().equals("Home", true) } }
            ui.waitForIdle(600, 4000)
            press("Add next step")
            pointAtFixture("Home")
            assertEquals(2, repo.draft(id)?.nodes?.size)
            press("Tap once")
            assertTargetFormats()
            press("Screen Understanding")
            press("Save step")
            expectNextStepActions(withCondition = true)
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })

            press("Finish and review flow")
            await("Recording did not return to the editor") { editor.recorder == null }
            val graph = editor.state.value.graph
            assertEquals(3, graph.nodes.size)
            val steps = graph.nodes.filterIsInstance<ScreenMLNode>()
            assertEquals(listOf("bookmarks", "home"), steps.map { it.recordedSelector?.title?.lowercase() })
            assertEquals(graph.findStartNode()!!.id, graph.incomingSteps(steps.first().id).single().fromNodeId)
            assertEquals(steps.first().id, graph.incomingSteps(steps.last().id).single().fromNodeId)
        }
    }

    private fun startFixtureReplay(flowId: String, screen: Int) {
        context.startActivity(Intent(context, FlowMediaProjectionActivity::class.java)
            .setAction(FlowMediaProjectionActivity.ACTION_RUN_FLOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(FlowMediaProjectionActivity.EXTRA_FLOW_ID, flowId))
        demoConsent(true)
        // Navigate back to the prepared screen before confirming Ready.
        context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", screen))
        await("Fixture after screen sharing") { nodes().any { it.text?.toString() == "Taps 0" } }
        ui.waitForIdle(500, 4000)
        await("Missing Ready button") {
            nodes().firstOrNull { it.text?.toString()?.endsWith("Tap when ready") == true }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        await("First image tap", 15000) { nodes().any { it.text?.toString() == "Taps 1" } }
    }

    private fun demonstrate(image: Boolean, replay: Boolean = false, continueWatch: Boolean = false,
                            replayPosture: Int? = null, replayCount: Int = 2) {
        val folding = replayPosture != null
        prepareDemo()
        demoEditor { _, id ->
            openFixture(if (folding) -81 else 1)
            if (folding) evidence("Recording target ${bookmarkBounds()}")
            ui.waitForIdle(600, 4000)
            press("Show assistant controls")
            if (image) replyToRecorder("Tap Bookmarks whenever it appears")
            else {
                press("Point on screen")
                pointAtFixture("Bookmarks")
                replyToRecorder("Tap it whenever it appears")
            }
            assertTargetFormats()
            press(if (image) "Image Match" else "Screen Understanding")
            if (image) demoConsent(false)
            if (replay) {
                await("Missing image review") { nodes().any { it.text?.toString() == "Review start" } }
                replyToRecorder(if (replayCount == 2) "two times" else "$replayCount times")
                await("Did not keep the image when correcting the count") {
                    nodes().any { it.text?.contains("$replayCount taps total") == true }
                }
            }
            press("Review start")
            press("I’ll open it · Save step")
            await("The approved watch was not saved") {
                val draft = repo.draft(id)
                draft?.nodes?.size == 2 && draft.findStartNode()?.confirmOpenScreen == true &&
                    draft.nodes.singleOrNull { it.targetWatch?.mode == TargetWatch.Mode.EACH } != null
            }
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            if (continueWatch) {
                assertTrue(nodes().none { it.text?.toString() == "Add next step" && it.isVisibleToUser })
                press("Set a limit and add a step")
                replyToRecorder("3")
                await("Watch was not bounded") { repo.draft(id)?.nodes?.last()?.targetWatch?.limit == 3 }
                expectNextStepActions(withCondition = false)
                replyToRecorder("Tap Bookmarks")
                assertTargetFormats()
                press("Screen Understanding")
                press("Save step")
                await("Could not add a step after bounding the watch") { repo.draft(id)?.nodes?.size == 3 }
                replyToRecorder("if it's missing, scroll down until found and then tap if found")
                press("Yes, save condition")
                await("Missing unlimited retry branch") { repo.draft(id)?.nodes?.size == 4 }
                expectNextStepActions(withCondition = false)
                val graph = requireNotNull(repo.draft(id))
                val steps = graph.nodes.filterIsInstance<ScreenMLNode>()
                val recovery = graph.nodes.filterIsInstance<GestureNode>().single()
                assertEquals(3, steps.first().watch?.limit)
                assertNull(steps.last().watch)
                assertEquals(recovery.id, graph.failureEdge(steps.last().id)?.toNodeId)
                assertEquals(steps.last().id, graph.outgoingEdges(recovery.id).single().toNodeId)
                // An unlimited retry on failure must still allow the success path to continue.
                press("Add next step")
                pointAtFixture("Bookmarks")
                press("Tap once")
                press("Screen Understanding")
                press("Save step")
                expectNextStepActions(withCondition = true)
                val extended = requireNotNull(repo.draft(id))
                val added = extended.nodes.filterIsInstance<ScreenMLNode>().single { graph.nodeById(it.id) == null }
                assertEquals(steps.last().id, extended.incomingSteps(added.id).single().fromNodeId)
                assertEquals(recovery.id, extended.failureEdge(steps.last().id)?.toNodeId)
                assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
                press("Stop and review recording")
                return@demoEditor
            }
            if (replay) {
                press("Stop and review recording")
                val saved = repo.save(requireNotNull(repo.draft(id)).also { check(it.id == id && !repo.exists(id)) })
                val screen = if (folding) -81 else -80
                try {
                    if (folding) {
                        val json = saved.nodes.filterIsInstance<VisualTriggerNode>().single().visionPresetJson
                        val crop = kotlinx.serialization.json.Json.decodeFromString<
                            com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset>(json)
                        val region = crop.regions.single()
                        evidence("Saved crop source ${region.sourceWidth}x${region.sourceHeight}")
                        assertTrue(region.sourceWidth > 0 && region.sourceHeight > 0)
                        assertNull(region.sourceCapturePath)
                        assertNull(crop.captureImagePath)
                    }
                    context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", screen))
                    await("Missing fixture") { nodes().any { it.text?.toString() == "Taps 0" } }
                    startFixtureReplay(saved.id, screen)
                    val original = if (folding) bookmarkBounds() else null
                    SystemClock.sleep(3000)
                    assertTrue(nodes().any { it.text?.toString() == "Taps 1" })
                    press("Hide cover", targetPackage = inst.context.packageName)
                    var locked = false
                    if (replayPosture != null) {
                        evidence("One tap at $original, target hidden")
                        locked = changePosture(replayPosture)
                        await("Missing counter after switching displays") { nodes().any { it.text?.toString() == "Taps 1" } }
                    }
                    SystemClock.sleep(4000)
                    press("Show cover", targetPackage = inst.context.packageName)
                    if (original != null) {
                        await("Target hidden after fold") { nodes().any { it.text?.toString().equals("Bookmarks", true) } }
                        val moved = bookmarkBounds()
                        evidence("Resized target $moved")
                        assertFalse(android.graphics.Rect.intersects(original, moved))
                    }
                    if (locked) {
                        // Android revokes MediaProjection at the keyguard. A new grant must
                        // be explicit and use the original saved flow on the new display.
                        assertEquals(0, replayPosture)
                        await("Sharing did not stop on lock") {
                            com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.activeRun.value == null
                        }
                        SystemClock.sleep(1200)
                        assertTrue(nodes().any { it.text?.toString() == "Taps 1" })
                        evidence("Lock stopped replay without a second tap. Requesting fresh consent.")
                        startFixtureReplay(saved.id, screen)
                        evidence("First tap after fresh cover-screen consent")
                        SystemClock.sleep(3000)
                        assertTrue(nodes().any { it.text?.toString() == "Taps 1" })
                        press("Hide cover", targetPackage = inst.context.packageName)
                        SystemClock.sleep(4000)
                        press("Show cover", targetPackage = inst.context.packageName)
                    }
                    await("Second image tap", 15000) { nodes().any { it.text?.toString() == "Taps 2" } }
                    for (count in 3..replayCount) {
                        val pkg = inst.context.packageName
                        fun taps(n: Int) = nodes().any { it.packageName == pkg && it.text?.toString() == "Taps $n" }
                        // Vary the phase of the hide relative to the watch's polling cycle.
                        SystemClock.sleep(1700L + count * 180L)
                        assertTrue("Duplicate tap while still visible", taps(count - 1))
                        press("Hide cover", targetPackage = pkg)
                        SystemClock.sleep(4000)
                        assertTrue("Tap while the cover was hidden", taps(count - 1))
                        val shown = SystemClock.elapsedRealtime()
                        press("Show cover", targetPackage = pkg)
                        await("Missing image tap $count", 15000) { taps(count) }
                        evidence("Image appearance $count tapped after ${SystemClock.elapsedRealtime() - shown} ms")
                    }
                    if (folding) evidence("Two verified fixture taps")
                    await("Did not stop at the chosen limit") {
                        com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.activeRun.value == null
                    }
                } finally {
                    com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService.stop(context, saved.id)
                    repo.delete(saved.id)
                }
                return@demoEditor
            }
            press("Undo step")
            await("Undo must restore an empty Start") { repo.draft(id)?.nodes?.size == 1 && repo.draft(id)?.findStartNode()?.appPackageName == null }
            press("Stop and review recording")
        }
    }

    @Test fun watchRearmsOnlyAfterVerifiedAbsence() {
        prepareDemo()
        context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -80))
        await("Missing fixture") { nodes().any { it.text?.toString() == "Taps 0" } }
        val pkg = inst.context.packageName
        val target = kotlinx.coroutines.runBlocking {
            com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow.scan(pkg)
                .controls.single { it.selector.title.equals("Bookmarks", true) }.selector
        }
        val start = StartNode(appPackageName = pkg, confirmOpenScreen = true)
        val step = ScreenMLNode(recordedSelector = target, watch = TargetWatch(TargetWatch.Mode.EACH, limit = 2))
        val graph = FlowGraph(name = "Appearance", nodes = listOf(start, step), edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = step.id)))
        val engine = com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionEngine(context)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        try {
            engine.execute(graph, scope)
            await("Missing Ready button") {
                nodes().firstOrNull { it.text?.toString()?.endsWith("Tap when ready") == true }
                    ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            await("First appearance") { nodes().any { it.text?.toString() == "Taps 1" } }
            SystemClock.sleep(2500)
            assertTrue(nodes().any { it.text?.toString() == "Taps 1" })
            press("Hide cover", targetPackage = pkg)
            SystemClock.sleep(2800)
            press("Show cover", targetPackage = pkg)
            await("Second appearance") { nodes().any { it.text?.toString() == "Taps 2" } }
            await("Exceeded tap limit") { !engine.isRunning() }
        } finally { engine.stop() }
    }

    @Test fun teachNavigationBeforeDeferredTarget() {
        prepareDemo()
        demoEditor { _, id ->
            openFixture()
            press("Show assistant controls")
            replyToRecorder("Tap Bookmarks whenever it appears")
            assertTargetFormats()
            press("Screen Understanding")
            replyToRecorder("Actually only the first time")
            press("Review start")
            press("Teach the steps to get here")
            assertTrue(repo.draft(id)?.nodes.orEmpty().size <= 1)
            context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -7))
            await("Missing navigation page") { nodes().any { it.text?.toString().equals("Home", true) } }
            replyToRecorder("Tap Home")
            assertTargetFormats()
            press("Screen Understanding")
            press("Save step")
            await("Navigation was not recorded") { repo.draft(id)?.nodes?.size == 2 }
            openFixture()
            ui.waitForIdle(600, 4000)
            press("Return to Bookmarks")
            press("Save step")
            await("Did not append deferred action") { repo.draft(id)?.nodes?.size == 3 }
            val graph = requireNotNull(repo.draft(id))
            val actions = graph.nodes.filterIsInstance<ScreenMLNode>()
            assertEquals(listOf("home", "bookmarks"), actions.map { it.recordedSelector?.title?.lowercase() })
            assertEquals(TargetWatch.Mode.FIRST, actions.last().watch?.mode)
            assertFalse(graph.findStartNode()!!.confirmOpenScreen)
            assertEquals(actions.first().id, graph.incomingSteps(actions.last().id).single().fromNodeId)
            press("Stop and review recording")
        }
    }

    @Test fun uiElementThroughEditorAndRun() = record(false)
    /** Uses a real model explicitly configured on the disposable emulator. */
    @Test fun connectedModelGuidesYouTube() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val youtube = "com.google.android.youtube"
        context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(youtube)))
        await("YouTube did not open") { nodes().any { it.packageName == youtube || it.viewIdResourceName?.endsWith("permission_deny_button") == true } }
        nodes().firstOrNull { it.viewIdResourceName?.endsWith("permission_deny_button") == true }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        press("Home", targetPackage = youtube)
        fun homeSelected() = nodes().any { it.packageName == youtube && it.isSelected && it.contentDescription?.toString() == "Home" }
        await("YouTube did not reach Home before recording") { homeSelected() }
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Create a flow that opens YouTube, goes to Shorts, then taps Home.")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var graphId: String? = null
        try {
            press("Ask assistant")
            awaitModel("The model did not propose YouTube and Shorts") {
                nodes().any { it.text?.toString()?.startsWith("Yes, open YouTube and find Shorts", true) == true }
            }
            press("Yes, open YouTube and find Shorts", prefix = true)
            awaitModel("The model did not find Shorts on the current screen") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Shorts", true) == true }
            }
            assertFalse(shortsSelected())
            press("UI element · preview")
            press("Save only")
            await("First step was not saved") { repo.latestDraft()?.nodes?.size == 2 }
            graphId = repo.latestDraft()?.id
            assertFalse(shortsSelected())
            press("Test this tap and find Home")
            await("Test did not reach Shorts") { shortsSelected() }
            awaitModel("The model did not find Home") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Home", true) == true }
            }
            press("Image · Visual Trigger")
            consent()
            press("Save")
            await("Second step was not saved") { repo.draft(requireNotNull(graphId))?.nodes?.size == 3 }
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(graphId)))
            assertEquals(2, graph.edges.size)
            assertNotNull((graph.nodes[1] as ScreenMLNode).recordedSelector)
            assertTrue((graph.nodes[2] as VisualTriggerNode).visionPresetJson.isNotBlank())
            // Remove the test model connection before replaying the saved graph.
            restoreModel?.invoke()
            restoreModel = null
            context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(youtube)))
            press("Home", targetPackage = youtube)
            await("YouTube did not return to the initial tab before replay") { homeSelected() }
            var editorTask = -1
            scenario.onActivity { editorTask = it.taskId }
            context.getSystemService(android.app.ActivityManager::class.java).appTasks
                .single { it.taskInfo?.taskId == editorTask }.moveToFront()
            val result = java.util.concurrent.LinkedBlockingQueue<String>()
            val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
            val listener = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, intent: Intent?) {
                    result.offer(intent?.getStringExtra("message") ?: intent?.action.orEmpty())
                }
            }
            val finished = "com.autonion.automationcompanion.flow.STATE_COMPLETED"
            events.registerReceiver(listener, android.content.IntentFilter(finished).apply {
                addAction("com.autonion.automationcompanion.flow.STATE_ERROR")
            })
            try {
                press("Run")
                consent()
                assertEquals("Saved two-step flow did not finish", finished, result.poll(20, java.util.concurrent.TimeUnit.SECONDS))
                await("Saved flow did not return to Home") { homeSelected() }
            } finally { events.unregisterReceiver(listener) }
        } finally {
            scenario.close()
            graphId?.let { repo.clearDraft(it); repo.delete(it) }
        }
    }

    @Test fun connectedModelHandlesCorrectionAndMissingControl() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open the app named Recorder fixture, tap Bookmarks, then tap Archive.")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            awaitModel("The model did not interpret the fixture request") {
                nodes().any { it.text?.startsWith("Yes, open Recorder fixture and find Bookmarks", true) == true }
            }
            press("Yes, open Recorder fixture and find Bookmarks", prefix = true)
            awaitModel("No suggested fixture control") { nodes().any { it.text?.startsWith("I found") == true } }
            id = repo.latestDraft()?.id
            requireExpandedReview()
            replyToRecorder("No, that's voice search. Try again.")
            await("Rejected target was suggested again") { nodes().any { it.text?.startsWith("I couldn’t verify another") == true } }
            assertEquals(1, repo.draft(requireNotNull(id))?.nodes?.size)
            press("Find Bookmarks on this screen")
            await("A retry suggested the rejected button") { nodes().any { it.text?.startsWith("I couldn’t verify another") == true } }
            pickElement("Bookmarks", "Show me where it is")
            press("UI element · preview")
            press("Save only")
            press("I completed this step · continue")
            awaitModel("The assistant did not report a missing target") { nodes().any { it.text?.startsWith("I couldn’t find Archive", true) == true } }
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            assertEquals(2, repo.draft(requireNotNull(id))?.nodes?.size)
            press("Finish · review graph")
        } finally {
            scenario.close()
            id?.let(repo::clearDraft)
        }
    }
    @Test fun imageThroughEditorAndRun() = record(true)

    @Test fun guidedOperationsCreateNativeLoopDelayGestureAndClipboardNodes() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", """Open Recorder fixture and repeat 2 times then wait 1 second then swipe up then copy "done" to clipboard""")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and review steps")
            press("Show assistant controls")
            press("Save step")
            // Launch is committed only after the foreground app has been verified.
            await("The repeat step was not committed") {
                repo.latestDraft()?.nodes?.lastOrNull() is RepeatNode
            }
            id = requireNotNull(repo.latestDraft()).id
            press("Choose a Flow Builder node")
            press("Delay")
            press("Done")
            press("Replace this step")
            press("Continue on this screen")
            press("Save and swipe up")
            press("Save step")
            press("Finish · review graph")
            press("Save", prefix = true)
            await("The approved graph was not saved") { repo.load(id) != null }
            val saved = requireNotNull(repo.load(id))
            assertTrue("Expected the launcher's app name in the saved title", saved.name.startsWith("Recorder fixture · "))
            val nodes = saved.nodes
            assertEquals(listOf(FlowNodeType.START, FlowNodeType.REPEAT, FlowNodeType.DELAY, FlowNodeType.GESTURE, FlowNodeType.CLIPBOARD), nodes.map { it.nodeType })
            assertEquals(2, nodes.filterIsInstance<RepeatNode>().single().repeatCount)
            assertEquals(DelayNode().delayMs, nodes.filterIsInstance<DelayNode>().single().delayMs)
            assertEquals("up", nodes.filterIsInstance<GestureNode>().single().recordedSwipe?.direction)
            assertEquals(InputSource.Static("done"), nodes.filterIsInstance<ClipboardNode>().single().inputSource)
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun guidedTransferReadsANewQuoteAndInsertsItInAnotherApp() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val sourcePkg = inst.context.packageName
        val notesPkg = "com.autonion.test.notes"
        fun source(quote: String) {
            context.startActivity(Intent().setClassName(sourcePkg, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("count", -3).putExtra("quote", quote))
            await("Search fixture did not open") { nodes().any { it.packageName == sourcePkg && it.isEditable } }
        }
        context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(notesPkg))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        await("Expected an empty Notes fixture") { nodes().any { it.packageName == notesPkg && it.isEditable } }
        source("First quote")
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Search for today's quote in Recorder fixture and paste it in the Notes fixture app")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and review steps")
            requireExpandedReview()
            press("Minimize assistant")
            press("Show assistant controls")
            press("Save and search")
            press("Save text source")
            press("Save and open Notes fixture")
            press("Save input field")
            await("Expected a condition offer for the final Notes field") {
                nodes().any { it.text?.toString() == "Review flow" }
            }
            press("Add condition")
            press("Examples and nodes")
            press("Wait and check again")
            press("Adjust retries")
            press("Retry until found or stopped")
            press("Yes, save condition")
            id = repo.latestDraft()?.id
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(id)))
            assertEquals(notesPkg, graph.nodes.filterIsInstance<LaunchAppNode>().single().appPackageName)
            val read = graph.nodes.filterIsInstance<ScreenMLNode>().single { it.recordedTextSource != null }
            assertEquals(InputSource.FromContext(read.outputContextKey), graph.nodes.filterIsInstance<InputNode>().single { !it.submitAfterInput }.inputSource)
            assertNull(graph.nodes.filterIsInstance<InputNode>().single { !it.submitAfterInput }.ifMissing)
            assertTrue(graph.nodes.none { it is RepeatNode })
            source("A different quote")
            var task = -1
            scenario.onActivity { task = it.taskId }
            context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
            press("Run")
            await("Replay did not enter the new quote into Notes", 30000) {
                nodes().any { it.packageName == notesPkg && it.isEditable && it.text?.toString() == "A different quote" }
            }
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun imageSelectedInputKeepsThePendingQuery() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val fixture = inst.context.packageName
        context.startActivity(Intent().setClassName(fixture, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -2))
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "play one piece song in Recorder fixture")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Search")
            repeat(2) {
                press("UI element · preview")
                press("Save, tap and continue")
            }
            id = repo.latestDraft()?.id
            press("Choose a Flow Builder node")
            press("Close Palette")
            press("Choose a Flow Builder node")
            press("Image Match")
            consent()
            press("Save")
            press("Run image actions and find Search field")
            press("Preview text entry")
            press("Save, search and find results")
            val saved = requireNotNull(repo.draft(requireNotNull(id)))
            val focus = saved.nodes.filterIsInstance<VisualTriggerNode>().single()
            val input = saved.nodes.filterIsInstance<InputNode>().single()
            assertTrue(saved.edges.any { it.fromNodeId == focus.id && it.toNodeId == input.id })
            assertEquals(InputSource.Static("one piece song"), input.inputSource)
            await("The approved text did not produce search results") {
                nodes().any { it.packageName == fixture && it.text?.contains("Instrumental") == true }
            }
            press("Finish · review graph")
        } finally { scenario.close(); id?.let(repo::clearDraft) }
    }

    /** Supply the ID of an exported launch/search/image flow staged in the emulator's flow repository. */
    @Test fun savedSearchReachesItsOriginalResultNode() {
        val id = InstrumentationRegistry.getArguments().getString("launchSearchFlow")
        assumeTrue(id != null && Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        awaitRecorderTestService(ui)
        val graph = requireNotNull(repo.load(requireNotNull(id)))
        val input = graph.nodes.filterIsInstance<InputNode>().single { it.submitAfterInput && it.replaceSearchQuery == null }
        val resultNode = graph.nodeById(graph.outgoingEdges(input.id).single { !it.isFailurePath }.toNodeId)
        require(resultNode is VisualTriggerNode)
        val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
        val arrived = java.util.concurrent.LinkedBlockingQueue<String>()
        val running = "com.autonion.automationcompanion.flow.STATE_RUNNING"
        val failed = "com.autonion.automationcompanion.flow.STATE_ERROR"
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, intent: Intent) {
                if (intent.action == running && intent.getStringExtra("node_id") == resultNode.id) arrived.offer(resultNode.id)
                if (intent.action == failed) arrived.offer(intent.getStringExtra("message").orEmpty())
            }
        }
        events.registerReceiver(receiver, android.content.IntentFilter(running).apply { addAction(failed) })
        try {
            context.startActivity(Intent(context, FlowMediaProjectionActivity::class.java).setAction(FlowMediaProjectionActivity.ACTION_RUN_FLOW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(FlowMediaProjectionActivity.EXTRA_FLOW_ID, id))
            consent()
            assertEquals(resultNode.id, arrived.poll(25, java.util.concurrent.TimeUnit.SECONDS))
        } finally { events.unregisterReceiver(receiver) }
    }

    @Test fun savedSearchRecordedInAnOpenEditorReplaysFromTheLauncher() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val pkg = inst.context.packageName
        fun launchFixture(open: Boolean) {
            context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("count", -4).putExtra("startInSearch", open))
            await("Fixture did not reach its starting screen") {
                nodes().any { it.packageName == pkg && if (open) it.isEditable else it.text?.toString() == "Voice search" }
            }
        }
        launchFixture(true)
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "search for luffy in Recorder fixture"))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Search")
            press("Preview text entry")
            press("Save only")
            id = requireNotNull(repo.latestDraft()).id
            press("Finish · review graph")
            press("Save", prefix = true)
            val saved = requireNotNull(repo.load(id))
            val input = saved.nodes.filterIsInstance<InputNode>().single()
            assertEquals(InputSource.Static("luffy"), input.inputSource)
            val opener = saved.nodes.filterIsInstance<ScreenMLNode>().single()
            assertEquals(input.recordedField, opener.reopenSearch?.field)
            assertEquals(opener.id, saved.outgoingEdges(requireNotNull(saved.findStartNode()).id).single().toNodeId)
            assertEquals(input.id, saved.outgoingEdges(opener.id).single().toNodeId)
            var task = -1
            scenario.onActivity { task = it.taskId }
            for (alreadyOpen in listOf(false, true)) {
                launchFixture(alreadyOpen)
                context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
                press("Run")
                val expected = "Submitted luffy (1), open taps " + if (alreadyOpen) "0" else "1"
                await("Saved search should reach '$expected'", 18000) {
                    nodes().any { it.packageName == pkg && it.text?.toString() == expected }
                }
            }
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun liveClockPreservesStartAndPause() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveClock") == "true" && Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Clock, start the stopwatch, wait five seconds and pause it."))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Clock and review steps")
            press("Save and tap")
            id = requireNotNull(repo.latestDraft()).id
            press("Save and tap")
            press("Save step")
            press("Save and tap")
            await("Pause was not saved and applied") {
                repo.draft(id)?.nodes?.filterIsInstance<ScreenMLNode>()?.size == 3 &&
                    nodes().any { it.contentDescription?.toString() == "Reset" } &&
                    nodes().none { it.contentDescription?.toString() == "Pause" }
            }
            val graph = requireNotNull(repo.draft(id))
            val taps = graph.nodes.filterIsInstance<ScreenMLNode>()
            assertEquals(3, taps.size)
            assertTrue(taps[1].recordedSelector?.title.orEmpty().contains("Start", true))
            assertTrue(taps[2].recordedSelector?.title.orEmpty().contains("Pause", true))
            assertEquals(5000L, graph.nodes.filterIsInstance<DelayNode>().single().delayMs)
            assertNull(graph.outgoingEdges(taps[1].id).single().condition)
            press("Finish · review graph")
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun clarificationKeepsPromptAndReviewsOnlyTheRequestedScope() {
        assumeTrue(Build.MODEL.contains("sdk", true))
        val original = RecorderModel.selected(context)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val prompt = "clean up those old downloads"
        androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", prompt)).use {
            press("Ask assistant")
            await("Missing scoped file question") {
                nodes().any { it.text?.startsWith("Which files should count") == true }
            }
            val selection = "PDF files older than 30 days"
            await("Could not answer the clarification") {
                val fields = nodes().filter { it.packageName == context.packageName && it.isEditable }
                fields.size == 2 && fields.first().text?.toString() == prompt &&
                    fields.last().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, selection)
                    })
            }
            press("Review answer")
            await("The location review did not preserve the scope") {
                nodes().any { it.text?.contains(selection) == true && it.text?.contains("No files") == true }
            }
            assertFalse(nodes().any { it.text?.contains("Select all") == true })
            assertEquals(original, RecorderModel.selected(context))
        }
    }

    @Test fun tracePickerPreservesPromptAndDefault() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("guidedBackend") == "ollama" && Build.MODEL.contains("sdk", true))
        val original = requireNotNull(RecorderModel.selected(context))
        val cloudName = "preview-model"
        val restore = configureCloudLoopback(cloudName)
        val description = "Open Recorder fixture and tap Bookmarks"
        try {
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
                Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("command", description)).use {
                fun checkPrompt() = await("Lost the request or the assistant changed globally", 25000) {
                    RecorderModel.selected(context) == original &&
                        nodes().any { it.isEditable && it.text?.toString() == description }
                }
                checkPrompt()
                press("${original.model} · Ollama", prefix = true)
                press(cloudName, prefix = true)
                press("Keep current assistant")
                press("Cancel")
                checkPrompt()
                press("${original.model} · Ollama", prefix = true)
                press(cloudName, prefix = true)
                press("Use for this recording")
                checkPrompt()
                press("$cloudName · Cloud")
                press("Cancel")
                press("Choose an app manually")
                press("Back to assistant")
                checkPrompt()
                assertTrue(nodes().any { it.contentDescription?.toString() == "$cloudName · Cloud" })
            }
        } finally { restore() }
    }

    @Test fun switchingAssistantPreservesRetryQuestionAndAppDefault() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("guidedBackend") == "ollama")
        val name = requireNotNull(args.getString("guidedModel"))
        val original = RecorderModel.selected(context)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val existing = repo.listDrafts().map { it.id }.toSet()
        val restore = configureCloudLoopback(name)
        try {
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
                Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("command", "Open Recorder fixture and tap Bookmarks.")).use {
                press("Ask assistant")
                pressAfterModel("Yes, open Recorder fixture and find Bookmarks")
                awaitModel("No fixture proposal") { nodes().any { it.text?.startsWith("I found") == true } }
                val id = repo.listDrafts().single { it.id !in existing }.id
                requireExpandedReview()
                replyToRecorder("save only")
                replyToRecorder("If image is missing, swipe down for every 3 seconds")
                await("No retry question") { nodes().any { it.text?.contains("How many times") == true } }
                press("Set a limit")
                enterReply("twice")
                for (action in listOf("Cancel", "Use for this recording")) {
                    press("Switch assistant")
                    press("cloud model $name")
                    assertTrue(nodes().any { it.text?.contains("127.0.0.1") == true })
                    press(action)
                    await("Lost the pending retry answer") {
                        nodes().any { it.isEditable && it.text?.toString() == "twice" }
                    }
                    assertEquals(original, RecorderModel.selected(context))
                }
                press("Apply")
                await("Wrong retry after switching") {
                    repo.draft(id)?.nodes?.filterIsInstance<RepeatNode>()?.singleOrNull()?.let {
                        it.repeatCount == 2 && it.delayBetweenMs == 3000L
                    } == true
                }
                press("More")
                await("Model switch did not stick") { nodes().any { it.text?.toString() == "Using cloud model $name" } }
                press("Switch assistant")
                press("Ollama · $name")
                press("Use for this recording")
                assertEquals(original, RecorderModel.selected(context))
                press("Undo")
                await("Undo unavailable after switching back") {
                    val draft = repo.draft(id) ?: return@await false
                    draft.nodes.any { it is ScreenMLNode } && draft.nodes.none { it is RepeatNode }
                }
                press("Undo")
                await("Second undo should remove only the saved control") {
                    repo.draft(id)?.nodes?.singleOrNull() is StartNode
                }
                press("Stop and review recording")
            }
        } finally {
            restore()
            repo.listDrafts().filter { it.id !in existing }.forEach { repo.clearDraft(it.id) }
        }
    }

    @Test fun timedSwipeAsksForLimitThenTapsAfterScrollSettles() {
        assumeTrue(Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val existing = repo.listDrafts().map { it.id }.toSet()
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Recorder fixture and tap Bookmarks."))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Bookmarks")
            await("Missing initial draft") { repo.listDrafts().any { it.id !in existing } }
            id = repo.listDrafts().single { it.id !in existing }.id
            requireExpandedReview()
            await("Missing compact reply field") { nodes().any { it.contentDescription == "Reply" } }
            assertFalse(nodes().any { it.text?.toString() == "Choose a Flow Builder node" })
            replyToRecorder("Let me select")
            assertTargetFormats()
            press("Image Match")
            consent()
            press("Save")
            val prompt = "If image is missing, swipe down for every 3 seconds"
            enterReply(prompt)
            press("Reply")
            await("Expected a question about the retry limit") {
                val tree = nodes()
                tree.any { it.text?.toString() == "How many times should I retry?" } &&
                    tree.any { it.text?.contains("swipe down every 3 seconds") == true }
            }
            assertFalse(nodes().any { it.text?.toString() == "Yes, save condition" })
            fun checkShortcut() {
                await("Missing unlimited retry shortcut", 4000) {
                    nodes().any { it.text?.toString().equals("Until found or stopped", true) && it.isVisibleToUser }
                }
            }
            checkShortcut()
            press("Set a limit")
            enterReply("0")
            press("Apply")
            await("Missing retry error") { nodes().any { it.text?.startsWith("Enter a positive number") == true } }
            assertTrue(repo.draft(id)!!.nodes.none { it is RepeatNode })
            checkShortcut()
            press("Until found or stopped")
            await("Unlimited review lost the interval") {
                nodes().any { it.text?.contains("every 3 seconds until found or stopped") == true }
            }
            assertEquals(0, repo.draft(id)!!.nodes.filterIsInstance<RepeatNode>().single().repeatCount)
            press("Undo")
            await("Undo removed the image or left the repeat") {
                val draft = repo.draft(id)!!
                draft.nodes.count { it is VisualTriggerNode } == 1 && draft.nodes.none { it is RepeatNode }
            }
            enterReply(prompt)
            press("Reply")
            press("Set a limit")
            enterReply("three times")
            press("Apply")
            press("Review flow")
            press("Save", prefix = true)
            await("Flow was not saved") { repo.load(id) != null }
            val graph = requireNotNull(repo.load(id))
            val repeat = graph.nodes.filterIsInstance<RepeatNode>().single()
            assertEquals(3, repeat.repeatCount)
            assertEquals(3000L, repeat.delayBetweenMs)
            assertTrue(repeat.fixedInterval)
            assertEquals("down", graph.nodes.filterIsInstance<GestureNode>().single().recordedSwipe?.direction)
            val timing = replayWithMovingImage(scenario)
            android.util.Log.i("RecorderAuthoringTest", "$timing ms")
            assertTrue(timing, timing.substringAfterLast(' ').toLong() in 2900L..5000L)
        } finally {
            scenario.close()
            id?.let { repo.clearDraft(it); if (repo.load(it) != null) repo.delete(it) }
            openFixture()
        }
    }

    private fun replayWithMovingImage(scenario: androidx.test.core.app.ActivityScenario<SemanticAutomationActivity>): String {
        var task = -1
        scenario.onActivity { task = it.taskId }
        context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -5))
        await("Expected a blank scroll fixture") { nodes().any { it.text?.toString() == "Swipes 0" } }
        context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
        press("Run")
        consent()
        await("The image was not tapped after two swipes", 30000) {
            nodes().any { it.text?.toString() == "Taps 1" }
        }
        return nodes().mapNotNull { it.text?.toString() }.single { it.startsWith("Swipes 2 interval ") }
    }

    @Test fun highlightedTargetFollowsScrollAndClearsOffscreen() {
        assumeTrue(Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val pkg = inst.context.packageName
        context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -6))
        fun bookmark() = nodes().firstOrNull {
            it.packageName == pkg && it.text?.toString().equals("Bookmarks", true) && it.isVisibleToUser
        }?.let { android.graphics.Rect().also(it::getBoundsInScreen) }
        fun outlined(rect: android.graphics.Rect): Boolean {
            val shot = ui.takeScreenshot() ?: return false
            try {
                return (rect.top..rect.top + 12).any { y ->
                    // Trace outlines only the corners, leaving the middle of each edge clear.
                    val offset = minOf(rect.width() / 4, (15 * context.resources.displayMetrics.density).toInt())
                    val pixel = shot.getPixel(rect.left + offset, y)
                    val stroke = com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.palette(context).accent
                    kotlin.math.abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(stroke)) < 12 &&
                        kotlin.math.abs(android.graphics.Color.green(pixel) - android.graphics.Color.green(stroke)) < 12 &&
                        kotlin.math.abs(android.graphics.Color.blue(pixel) - android.graphics.Color.blue(stroke)) < 12
                }
            } finally { shot.recycle() }
        }
        await("Scroll fixture missing") { bookmark() != null }
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Recorder fixture and tap Bookmarks."))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Bookmarks")
            awaitModel("No bookmark proposal") { nodes().any { it.text?.startsWith("I found") == true } }
            id = requireNotNull(repo.latestDraft()).id
            requireExpandedReview()
            replyToRecorder("Let me show you")
            assertTargetFormats()
            press("Cancel")
            pickElement("Bookmarks", "Show me where it is")
            await("Picker did not return to the fixture") {
                nodes().any { it.text?.toString() == "Save and tap" } && bookmark()?.left?.let { it >= 0 } == true
            }
            ui.waitForIdle(400, 3000)
            val before = requireNotNull(bookmark())
            await("No border on initial target") { outlined(before) }
            press("Move list", targetPackage = pkg)
            await("Target did not move") { bookmark()?.let { it.top < before.top } == true }
            val after = requireNotNull(bookmark())
            await("Border did not follow the same control") { outlined(after) && !outlined(before) }
            replyToRecorder("Let me select")
            assertTargetFormats()
            press("Move list", targetPackage = pkg)
            await("Second scroll did not move the target") { bookmark()?.let { it.top < after.top } == true }
            val movedAgain = requireNotNull(bookmark())
            press("Cancel")
            await("Cancel restored a stale border") { outlined(movedAgain) && !outlined(after) }
            press("Hide bookmark", targetPackage = pkg)
            await("Offscreen control still offered") {
                nodes().any { it.text?.startsWith("That target is no longer") == true }
            }
            assertFalse(outlined(movedAgain))
            assertFalse(nodes().any { it.text?.toString() == "Save and tap" })
            assertEquals(1, repo.draft(id)!!.nodes.size)
            press("Stop and review recording")
        } finally {
            scenario.close()
            id?.let(repo::clearDraft)
            openFixture()
        }
    }

    @Test fun reviewScrollUntilFoundThenTapOnce() = reviewScrollCondition(savedImage = false)

    @Test fun replayScrollUntilFoundOnSavedImage() = reviewScrollCondition(savedImage = true)

    private fun reviewScrollCondition(savedImage: Boolean) {
        assumeTrue(Build.MODEL.contains("sdk", true) && InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Recorder fixture and tap Bookmarks."))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Bookmarks")
            awaitModel("No proposal") { nodes().any { it.text?.startsWith("I found") == true } }
            id = requireNotNull(repo.latestDraft()).id
            if (savedImage) {
                press("Image · Visual Trigger")
                consent()
                press("Save")
                await("Expected a saved image") { repo.draft(id)?.nodes?.any { it is VisualTriggerNode } == true }
            }
            press("Add condition")
            val ambiguous = "If missing, swipe up. Otherwise tap Continue."
            enterReply(ambiguous)
            press("Review condition")
            await("Expected an inline error and editable condition") {
                val tree = nodes()
                tree.any { it.text?.startsWith("This has more than one outcome") == true } &&
                    tree.any { it.isEditable && it.isEnabled && it.text?.toString() == ambiguous }
            }
            enterReply("if it's missing, scroll down until found and then tap if found")
            press("Review condition")
            await("Review did not explain the tap") {
                nodes().any { it.text?.contains("until found or stopped. Tap the target once when found") == true }
            }
            assertEquals(if (savedImage) 2 else 1, repo.draft(id)!!.nodes.size)
            press("Yes, save condition")
            await("Missing retry graph") { repo.draft(id)?.nodes?.size == 3 }
            val draft = requireNotNull(repo.draft(id))
            val target = if (savedImage) draft.nodes.filterIsInstance<VisualTriggerNode>().single()
                else draft.nodes.filterIsInstance<ScreenMLNode>().single()
            val swipe = draft.nodes.filterIsInstance<GestureNode>().single()
            assertEquals(swipe.id, draft.failureEdge(target.id)?.toNodeId)
            assertEquals(target.id, draft.outgoingEdges(swipe.id).single().toNodeId)
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            press("Finish · review graph")
            if (savedImage) {
                press("Save", prefix = true)
                await("Flow was not saved") { repo.load(id) != null }
                replayWithMovingImage(scenario)
            }
        } finally {
            scenario.close()
            id?.let { repo.clearDraft(it); if (repo.load(it) != null) repo.delete(it) }
            openFixture()
        }
    }

    @Test fun boundedConditionCanBeSavedBeforeTheButton() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(
            Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("command", "Open Recorder fixture and tap Bookmarks."))
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Bookmarks")
            await("No proposal for the condition") { nodes().any { it.text?.startsWith("I found") == true } }
            id = requireNotNull(repo.latestDraft()).id
            press("Add condition")
            await("Condition field unavailable") {
                nodes().singleOrNull { it.packageName == context.packageName && it.isEditable }
                    ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            "If it’s missing, wait two seconds and check again. Retry at most three times.")
                    }) == true
            }
            press("Review condition")
            press("Yes, save condition")
            await("Target and condition were not committed together") {
                repo.draft(id)?.nodes?.any { it is RepeatNode } == true
            }
            val graph = requireNotNull(repo.draft(id))
            assertTrue(graph.nodes.filterIsInstance<ScreenMLNode>().single().recordedSelector?.title.equals("Bookmarks", true))
            assertEquals(3, graph.nodes.filterIsInstance<RepeatNode>().single().repeatCount)
            assertEquals(2000L, graph.nodes.filterIsInstance<DelayNode>().single().delayMs)
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            press("Finish · review graph")
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun guidedMediaSearchRecordsHomeQueryAndChosenResult() = guidedMediaSearch(false)

    /** Opt in separately. This needs live, signed-out YouTube results on a disposable emulator. */
    @Test fun liveYouTubeChoosesAVideoFromAnOpenFieldAndVerifiesReplay() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveVideo") == "true" && Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val youtube = "com.google.android.youtube"
        context.startActivity(requireNotNull(context.packageManager.getLaunchIntentForPackage(youtube)))
        press("Search", targetPackage = youtube)
        await("YouTube search field did not open") { nodes().any { it.packageName == youtube && it.isEditable } }
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Search YouTube for one piece. I’ll choose the video.")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open YouTube and find Search")
            press("Preview text entry")
            press("Save, search and find results")
            id = requireNotNull(repo.latestDraft()).id
            await("No result choice was offered", 18000) {
                nodes().any { it.packageName == context.packageName && it.text?.startsWith("Which result") == true }
            }
            val options = nodes().filter { it.packageName == context.packageName && it.isClickable }
                .mapNotNull { it.text?.toString() }
            assertFalse(options.any { it.startsWith("one piece ·", ignoreCase = true) })
            val videos = options.filter { it.contains("one piece", true) && it.contains("views", true) &&
                !it.contains("sponsored", true) && !it.contains("advertisement", true) }
            val video = requireNotNull(videos.firstOrNull { it.contains("play Short", true) } ?: videos.firstOrNull()) {
                "No public video with a title and view count was visible."
            }
            press(video)
            assertTargetFormats()
            press("Screen Understanding")
            press("UI element · preview")
            press("Save only")
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(id))
            val chosen = requireNotNull(graph.nodes.filterIsInstance<ScreenMLNode>().single { it.recordedSearchResult }.recordedSelector)
            assertTrue(video.startsWith(chosen.title))
            assertEquals(InputSource.Static("one piece"), graph.nodes.filterIsInstance<InputNode>().single().inputSource)
            val terminal = java.util.concurrent.LinkedBlockingQueue<String>()
            val completed = "com.autonion.automationcompanion.flow.STATE_COMPLETED"
            val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
            val listener = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context?, event: Intent) {
                    terminal.offer(event.getStringExtra("message") ?: event.action.orEmpty())
                }
            }
            events.registerReceiver(listener, android.content.IntentFilter(completed).apply {
                addAction("com.autonion.automationcompanion.flow.STATE_ERROR")
            })
            try {
                press("Run")
                assertEquals(completed, terminal.poll(35, java.util.concurrent.TimeUnit.SECONDS))
                val live = nodes().filter { it.packageName == youtube }
                assertFalse(live.any { it.isEditable && it.isFocused })
                val title = chosen.title.substringBefore(", ").take(30)
                assertTrue("The chosen title was missing from the player", live.any {
                    it.text?.contains(title, true) == true || it.contentDescription?.contains(title, true) == true
                })
            } finally { events.unregisterReceiver(listener) }
        } finally { scenario.close(); id?.let { repo.clearDraft(it); repo.delete(it) } }
    }

    @Test fun guidedFallbackSearchReusesFieldAndKeepsTheOrbOffTarget() = guidedMediaSearch(true)

    @Test fun rejectedFieldThenManualImageAndNotes() = guidedMediaSearch(false, correctField = true)

    private fun guidedMediaSearch(fallbackSearch: Boolean, correctField: Boolean = false) {
        val imageResult = fallbackSearch || correctField
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val pkg = inst.context.packageName
        fun restartMedia(newToolbar: Boolean = false, hideSelectedResult: Boolean = false) {
            context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("count", -2).putExtra("newToolbar", newToolbar).putExtra("hideSelectedResult", hideSelectedResult))
            await("Expected the initial screen with Home") { nodes().any { it.packageName == pkg && it.text?.toString() == "Home" } }
        }
        restartMedia()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", if (imageResult) "play one piece song in Recorder fixture" else "play something in Recorder fixture")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            if (!imageResult) {
                awaitModel("Expected a query clarification") { nodes().any { it.text?.startsWith("What would you like to play") == true } }
                enterReply("One Punch Man")
            }
            pressAfterModel("Yes, open Recorder fixture and find Search")
            await("Home should be offered as a way to reach Search") { nodes().any { it.text?.startsWith("I can see Home") == true } }
            if (fallbackSearch) {
                fun assertHomeVisible() = await("Assistant covered the selected Home control") {
                    val tree = nodes()
                    val home = tree.singleOrNull { it.packageName == pkg && it.text?.toString() == "Home" } ?: return@await false
                    val handle = tree.firstOrNull { it.contentDescription in listOf("Show assistant controls", "Minimize assistant") } ?: return@await false
                    val dock = android.graphics.Rect().also { handle.window.getBoundsInScreen(it) }
                    !android.graphics.Rect.intersects(dock, android.graphics.Rect().also(home::getBoundsInScreen))
                }
                assertHomeVisible()
                requireExpandedReview()
                assertHomeVisible()
            }
            id = repo.latestDraft()?.id
            if (!imageResult) requireExpandedReview()
            repeat(2) {
                if (imageResult) press("UI element · preview")
                press("Save, tap and continue")
            }
            if (!imageResult) {
                await("Missing pending query") { nodes().any { it.text?.contains("One Punch Man") == true } }
                val approved = repo.draft(requireNotNull(id))!!.nodes.map { it.id }
                await("Could not open reply field") {
                    nodes().singleOrNull { it.isEditable && it.packageName == context.packageName }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                await("The recorder could not focus its reply field") {
                    nodes().any { it.isFocused && it.isEditable && it.packageName == context.packageName }
                }
                replyToRecorder("Actually, search for one piece song.")
                await("Updated search not shown") { nodes().any { it.text?.contains("one piece song") == true } }
                assertEquals(approved, repo.draft(id)!!.nodes.map { it.id })
            }
            if (correctField) {
                press("No · change this step")
                press("Wrong control · look again")
                await("Expected manual help after rejecting the only field") {
                    nodes().any { it.text?.startsWith("I couldn’t verify another") == true }
                }
                assertTrue(repo.draft(requireNotNull(id))!!.nodes.none { it is InputNode })
                pickElement("Search", "Show me where it is")
            }
            if (imageResult) press("Preview text entry")
            press("Save, search and find results")
            if (!imageResult) {
                replyToRecorder("One Piece - Instrumental")
                assertTargetFormats()
                press("Screen Understanding")
                await("Selected result not proposed") { nodes().any { it.text?.toString() == "Save and tap" } }
                press("Cancel selection")
            }
            pickElement("One Piece - Instrumental", if (imageResult) "Select in Screen Understanding" else "Show me")
            press("More")
            await("Expected the save and correction choices for the selected result") {
                val options = nodes().map { it.text?.toString() }
                "UI element · preview" in options && "Reject and choose another" in options
            }
            press("Add condition")
            press("Cancel")
            if (imageResult) {
                press("Image · Visual Trigger")
                consent()
                press("Cancel")
                press("Choose a Flow Builder node")
                press("Image Match")
                await("Reopening the image editor lost the proposed region") {
                    nodes().any { it.contentDescription == "Captured screen" && it.stateDescription == "Target #1 selected" }
                }
                press("Save")
            } else {
                press("UI element · preview")
                press("Save only")
            }
            await("Expected a condition suggestion after saving the final video") {
                nodes().any { it.text?.toString() == "Review flow" }
            }
            if (!imageResult) {
                replyToRecorder("If it’s missing, open Notes fixture.")
                await("The exact destination was not saved to the draft") {
                    repo.draft(requireNotNull(id))?.nodes?.any { it is LaunchAppNode } == true
                }
                assertTrue(nodes().any { it.packageName == pkg && it.text?.toString() == "One Piece - Instrumental" })
            } else {
                press("Add condition")
                enterReply(if (fallbackSearch) "if image not found, search luffy in the same search box again"
                    else "on image not found, open Notes fixture")
                press("Review condition")
                if (fallbackSearch) await("Review did not show the exact fallback search") {
                    nodes().any { it.text?.contains("submit “luffy” once") == true }
                }
                press("Yes, save condition")
            }
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(id)))
            val steps = graph.nodes.filterIsInstance<ScreenMLNode>().filter { it.reopenSearch == null }
            val resultNode = if (imageResult) graph.nodes.filterIsInstance<VisualTriggerNode>().single() else steps.last()
            assertEquals(if (imageResult) listOf("Home", "Search") else listOf("Home", "Search", "One Piece - Instrumental"),
                steps.map { it.recordedSelector?.title })
            assertEquals(InputSource.Static("one piece song"), graph.nodes.filterIsInstance<InputNode>().single { it.submitAfterInput && it.replaceSearchQuery == null }.inputSource)
            assertNull(steps.last().ifMissing)
            assertTrue(graph.nodes.none { it is RepeatNode })
            val destination = if (fallbackSearch) graph.nodes.filterIsInstance<ScreenMLNode>().single { it.reopenSearch != null }
                else graph.nodes.filterIsInstance<LaunchAppNode>().single()
            assertEquals(destination.id, graph.failureEdge(resultNode.id)?.toNodeId)
            assertTrue(steps.dropLast(1).all { it.ifMissing == null })
            val events = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(context)
            val terminal = java.util.concurrent.LinkedBlockingQueue<String>()
            val completed = "com.autonion.automationcompanion.flow.STATE_COMPLETED"
            val listener = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: android.content.Context?, intent: Intent) {
                    terminal.offer(intent.getStringExtra("message") ?: intent.action.orEmpty())
                }
            }
            events.registerReceiver(listener, android.content.IntentFilter(completed).apply {
                addAction("com.autonion.automationcompanion.flow.STATE_ERROR")
            })
            try {
                restartMedia(newToolbar = true)
                var task = -1
                scenario.onActivity { task = it.taskId }
                context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
                press("Run")
                if (imageResult) consent()
                await("Saved flow did not play the chosen result", 30000) {
                    nodes().any { it.packageName == pkg && it.text?.toString() == "Playing One Piece - Instrumental" }
                }
                assertEquals(completed, terminal.poll(15, java.util.concurrent.TimeUnit.SECONDS))
                restartMedia(newToolbar = true, hideSelectedResult = true)
                context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
                press("Run")
                if (imageResult) consent()
                await("The saved missing-result branch did not reach its destination", 30000) {
                    if (fallbackSearch) nodes().any { it.packageName == pkg && it.text?.toString() == "Submitted luffy (2)" }
                    else nodes().any { it.packageName == "com.autonion.test.notes" && it.isEditable }
                }
                assertEquals(completed, terminal.poll(15, java.util.concurrent.TimeUnit.SECONDS))
            } finally { events.unregisterReceiver(listener) }
        } finally {
            scenario.close()
            id?.let { repo.clearDraft(it); repo.delete(it) }
        }
    }

    @Test fun guidedMessageAsksForRecipientAndRepeatsOnlyTheMessage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -1))
        await("Chat fixture did not open") { nodes().any { it.text?.toString() == "Guru Rao" } }
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "In Recorder fixture send \"L\" to my friend every 2 seconds, 2 times.")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and choose a chat")
            enterChatName("Guru")
            await("Both partial-name matches should be offered") {
                nodes().any { it.text?.startsWith("I found 2 matches") == true }
            }
            pickElement("Guru Rao", "Select in Screen Understanding")
            press("Yes, open this chat")
            awaitModel("The model did not find the composer after choosing a chat") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Message input",true) == true }
            }
            id = repo.latestDraft()?.id
            pickElement("Message input", "Show me where it is")
            press("Preview text entry")
            press("Remember this control", prefix = true)
            press("Save, enter the text and continue")
            awaitModel("The assistant did not find Send after entering the text") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Send",true) == true }
            }
            assertTrue(nodes().any { it.packageName == inst.context.packageName && it.isEditable && it.text?.toString() == "L" })
            assertTrue(repo.draft(requireNotNull(id))!!.nodes.none { it is RepeatNode })
            press("UI element · preview")
            press("Save Send for replay")
            assertTrue(nodes().any { it.text?.toString() == "Taps 0" })
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(id)))
            assertEquals(5, graph.nodes.size)
            val repeat = graph.nodes.filterIsInstance<RepeatNode>().single()
            assertEquals(2, repeat.repeatCount)
            assertEquals(2000L, repeat.delayBetweenMs)
            val guarded = graph.nodes.filterIsInstance<ScreenMLNode>().mapNotNull { it.recordedMessage }
            assertEquals(listOf(false, true), guarded.map { it.send })
            assertTrue(guarded.all { it.title.label == "Guru Rao" })
            // Force the fixture to start from its recipient picker for a new normal Run.
            context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -1))
            await("Initial chat list did not reopen") { nodes().any { it.text?.toString() == "Guru Rao" && it.isClickable } }
            var editorTask = -1
            scenario.onActivity { editorTask = it.taskId }
            context.getSystemService(android.app.ActivityManager::class.java).appTasks
                .single { it.taskInfo?.taskId == editorTask }.moveToFront()
            press("Run")
            await("Saved message flow did not enter and send twice in the fixture", 20000) {
                nodes().any { it.text?.toString() == "Taps 2" }
            }
            val replayDraft = graph.nodes.filterIsInstance<ScreenMLNode>().first { it.recordedMessage?.send == false }
            val service = requireNotNull(AccessibilityRouter.getService())
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main) {
                val pkg = inst.context.packageName
                val controls = com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow.scan(pkg).fields
                val memory = com.autonion.automationcompanion.features.flow_automation.recorder.RecorderCorrections
                assertEquals(replayDraft.recordedSelector, memory.match(service, pkg, "message input", controls)?.selector)
                assertNull(memory.match(service, pkg, "message input", controls + controls))
                val send = graph.nodes.filterIsInstance<ScreenMLNode>().single { it.recordedMessage?.send == true }
                val runner = com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTapRunner
                val original = requireNotNull(replayDraft.recordedMessage)
                val wrongChat = replayDraft.copy(recordedMessage = original.copy(title = original.title.copy(label = "Different Friend")))
                assertTrue(runner.run(wrongChat) is com.autonion.automationcompanion.features.flow_automation.engine.NodeResult.Failure)
                assertTrue(runner.run(send) is com.autonion.automationcompanion.features.flow_automation.engine.NodeResult.Failure)
            }
            assertTrue(nodes().any { it.text?.toString() == "Taps 2" })
            // A new authoring session can use a typed recipient and the previously taught field.
            context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -1))
            await("Recipient picker did not return") { nodes().any { it.text?.toString() == "Guru Rao" && it.isClickable } }
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use {
                press("Ask assistant")
                pressAfterModel("Yes, open Recorder fixture and choose a chat")
                enterChatName("Guru R")
                await("A single partial name should still need confirmation") {
                    nodes().any { it.text?.toString() == "I found “Guru Rao”. Is this the chat you meant?" }
                }
                pickElement("Open recent conversation", "Record a tap to reach Guru R")
                press("UI element · preview")
                press("Save, tap and continue")
                press("Yes, use this open chat")
                awaitModel("The assistant did not recognize the taught field in a new session") {
                    nodes().any { it.text?.startsWith("I found the message input control you taught me") == true }
                }
                val second = requireNotNull(repo.latestDraft()).id
                assertEquals(1, repo.draft(second)!!.nodes.filterIsInstance<ScreenMLNode>().size)
                press("Finish · review graph")
                repo.clearDraft(second)
            }
            // The user can also open the previewed row directly before saving the tap.
            context.startActivity(Intent().setClassName(inst.context.packageName, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -1))
            await("Recipient picker did not return") { nodes().any { it.text?.toString() == "Guru Rao" && it.isClickable } }
            androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent).use {
                press("Ask assistant")
                pressAfterModel("Yes, open Recorder fixture and choose a chat")
                enterChatName("Guru R")
                press("UI element · preview")
                press("Guru Rao", targetPackage = inst.context.packageName)
                press("I’ve opened the chat")
                press("Save chat step and continue")
                awaitModel("Manual navigation did not advance to the message field") {
                    nodes().any { it.text?.startsWith("I found the message input control you taught me") == true }
                }
                val manual = requireNotNull(repo.latestDraft())
                assertEquals("Guru Rao", manual.nodes.filterIsInstance<ScreenMLNode>().single().recordedSelector?.chatRowName)
                press("Finish · review graph")
                repo.clearDraft(manual.id)
            }
        } finally {
            scenario.close()
            id?.let { repo.clearDraft(it); repo.delete(it) }
            com.autonion.automationcompanion.features.flow_automation.recorder.RecorderCorrections.clear(context, inst.context.packageName)
        }
    }

    private fun enterChatName(name: String) {
        press("Enter chat name")
        await("Recorder did not accept the name") {
            nodes().singleOrNull { it.packageName == context.packageName && it.isEditable }
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, name)
                }) == true
        }
        press("Use this name")
    }

    private fun pressAfterModel(label: String) {
        awaitModel("Expected '$label'") { nodes().any { it.text?.toString() == label } }
        press(label)
    }
    @Test fun youtubeUiElement() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("youtube") == "true")
        record(false,true)
    }
    @Test fun youtubeImage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("youtube") == "true")
        record(true,true)
    }
}

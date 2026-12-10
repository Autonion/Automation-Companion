package com.autonion.automationcompanion

import android.accessibilityservice.AccessibilityServiceInfo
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
                val cloud = com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine.getInstance(context)
                val loopback = "http://127.0.0.1:11434/v1/chat/completions"
                assumeTrue("Use a disposable emulator without a cloud key", cloud.apiKey.isBlank() ||
                    (cloud.apiKey == "loopback-test" && cloud.baseUrl == loopback))
                val url = cloud.baseUrl
                val model = cloud.modelName
                cloud.setBaseUrl(loopback)
                cloud.setModelName(name)
                cloud.setApiKey("loopback-test")
                prefs.edit().putString("mode", "CLOUD_API").commit()
                restoreBackend = {
                    cloud.setApiKey("")
                    cloud.setBaseUrl(url)
                    cloud.setModelName(model)
                    com.autonion.automationcompanion.features.semantic_automation.security.SecurePrefsHelper
                        .getSecurePrefs(context).edit().commit()
                }
            }
            else -> error("Unknown test backend")
        }
        restoreModel = {
            restoreBackend()
            prefs.edit().putString("mode", previousMode).commit()
        }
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

    private fun press(label: String, prefix: Boolean = false, targetPackage: String? = context.packageName) {
        await("Could not press '$label'") {
            val visible = nodes()
            val target = visible.firstOrNull {
                (targetPackage == null || it.packageName == targetPackage) &&
                    listOf(it.text, it.contentDescription).any { value ->
                        if (prefix) value?.startsWith(label, true) == true else value?.toString().equals(label,true)
                    }
            } ?: run {
                if (targetPackage == context.packageName)
                    visible.firstOrNull { it.contentDescription == "Show assistant controls" }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return@await false
            }
            generateSequence(target) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        SystemClock.sleep(250)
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
            tree.count { it.text?.toString().equals("Bookmarks", true) } == count &&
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

    private fun recordInEditor(image: Boolean, youtube: Boolean, app: String, hint: String,
                               existing: Set<String>, editorTask: Int) {
        val start = "Allow · open $app and set as Start"
        await("Manual recording setup did not appear") {
            nodes().any { it.text?.toString() in listOf("Choose manually", start) }
        }
        if (nodes().any { it.text?.toString() == "Choose manually" }) press("Choose manually")
        press(start)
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
        if (image) {
            press("Select image manually")
            consent()
        }
        press("Find $hint on this screen")
        press("$hint ·", prefix = true)
        if (!youtube && !image) {
            press("Reject and choose another")
            await("Rejection dispatched a tap") { nodes().any { it.text?.toString() == "Taps 0" } }
            press("Find $hint on this screen")
            press("$hint ·", prefix = true)
        }
        press("Tap")
        press(if (image) "Image crop" else "UI element · preview")
        press("Add step")
        await("Step was not added") { nodes().any { it.text?.toString() == "Step added." } }
        if (!youtube) await("Recording changed the tap counter") { nodes().any { it.text?.toString() == "Taps 0" } }
        press("Test this tap")
        await("Test tap did not complete") { nodes().any { it.text?.toString() == "Tap completed." } }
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
                repo.save(graph.withNode(crop.copy(ifMissing = MissingTargetCondition(MissingTargetAction.WAIT, 1))))
                checkImageFailure(graph.id, 2, "more than one location")
                checkImageFailure(graph.id, 0, "Stopped after 1 retry")
                context.getSystemService(android.app.ActivityManager::class.java).appTasks
                    .single { it.taskInfo?.taskId == editorTask }.moveToFront()
                await("Editor lost the failed step after the service stopped") {
                    nodes().any { it.text?.contains("image is missing") == true && it.text?.contains("Tap image crop") == true }
                }
                press("Review graph")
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
            val error = errors.poll(12, java.util.concurrent.TimeUnit.SECONDS).orEmpty()
            assertTrue("Unexpected image replay result: $error", error.contains(reason) && error.contains("Tap image crop"))
            await("Image failure dispatched a tap") { nodes().any { it.text?.toString() == "Taps 0" } }
        } finally { events.unregisterReceiver(listener) }
    }

    private fun shortsSelected() = nodes().any {
        it.packageName?.toString() == "com.google.android.youtube" && it.isSelected &&
            listOf(it.contentDescription, it.text).any { value -> value?.toString() == "Shorts" }
    }

    @Test fun revokingAccessibilityEndsRecordingAndKeepsApprovedStep() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && Build.MODEL.contains("sdk", true))
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open Recorder fixture and tap Bookmarks")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var draftId: String? = null
        try {
            press("Allow · open Recorder fixture and set as Start")
            awaitFixtureLaunch()
            press("Find Bookmarks on this screen")
            press("Bookmarks ·", prefix = true)
            press("Tap")
            press("UI element · preview")
            press("Add step")
            await("Recorder did not offer the approved tap") { nodes().any { it.text?.toString() == "Test this tap" } }
            val committed = requireNotNull(repo.latestDraft())
            draftId = committed.id
            withRecorderServiceDisabled(ui) {
                await("Recording controls survived Accessibility being disabled") {
                    !AccessibilityRouter.isServiceConnected() && nodes().none { it.text?.toString() == "Test this tap" }
                }
                assertEquals(committed, repo.draft(committed.id))
                press("Record with assistance")
                await("Recorder did not request Accessibility again") { nodes().any { it.text?.toString() == "Enable Accessibility" } }
            }
        } finally {
            scenario.close()
            draftId?.let(repo::clearDraft)
        }
    }

    @Test fun denialAndRevocationPreserveCommittedDraft() {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        awaitRecorderTestService(ui)
        openFixture()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "Open Recorder fixture and tap Bookmarks")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        try {
            press("Allow · open Recorder fixture and set as Start")
            awaitFixtureLaunch()
            press("Select image manually")
            press("Continue")
            press("Cancel", targetPackage = "com.android.systemui")
            await("Projection denial did not return to recording") { nodes().any { it.text?.startsWith("Screen sharing stopped") == true } }
            press("Find Bookmarks on this screen")
            press("Bookmarks ·", prefix = true)
            press("Tap")
            press("UI element · preview")
            press("Add step")
            await("No committed draft") { repo.latestDraft()?.nodes?.size == 2 }
            val before = requireNotNull(repo.latestDraft())
            press("Select image manually")
            consent()
            press("Select image manually")
            await("Manual crop editor did not open") { nodes().any { it.text?.startsWith("Drag across the image") == true } }
            press("Cancel selection")
            press("Select image manually")
            await("Manual crop editor did not reopen") { nodes().any { it.text?.startsWith("Drag across the image") == true } }
            context.stopService(Intent(context, com.autonion.automationcompanion.features.flow_automation.recorder.RecorderProjectionService::class.java))
            await("Revocation left a stale crop") { nodes().any { it.text?.startsWith("Screen sharing stopped") == true } }
            press("Find Bookmarks on this screen")
            press("Bookmarks ·", prefix = true)
            press("Tap")
            press("UI element · preview")
            try {
                ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
                await("Rotation retained a pending tap") {
                    val screen = nodes()
                    screen.any { it.text?.startsWith("Find Bookmarks") == true } &&
                        screen.none { it.text?.toString() == "Add step" }
                }
            } finally { ui.setRotation(UiAutomation.ROTATION_UNFREEZE) }
            assertEquals(before, repo.draft(before.id))
            assertFalse(nodes().any { it.text?.toString() == "Add step" || it.text?.toString() == "Test this tap" })
            press("Finish · review graph")
            scenario.recreate()
            press("Save", prefix = true)
            val recovered = requireNotNull(repo.load(before.id))
            assertEquals(before.nodes,recovered.nodes)
            assertEquals(before.edges,recovered.edges)
            repo.delete(recovered.id)
        } finally {
            scenario.close()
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
            press("Yes, save this tap")
            await("First step was not saved") { repo.latestDraft()?.nodes?.size == 2 }
            graphId = repo.latestDraft()?.id
            assertFalse(shortsSelected())
            press("Test this tap and find Home")
            await("Test did not reach Shorts") { shortsSelected() }
            awaitModel("The model did not find Home") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Home", true) == true }
            }
            press("Image crop")
            consent()
            press("Save step")
            await("Second step was not saved") { repo.draft(requireNotNull(graphId))?.nodes?.size == 3 }
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(graphId)))
            assertEquals(2, graph.edges.size)
            assertNotNull((graph.nodes[1] as ScreenMLNode).recordedSelector)
            assertNotNull((graph.nodes[2] as VisualTriggerNode).recordedImage)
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
            press("That’s not it", prefix = true)
            await("Rejected target was suggested again") { nodes().any { it.text?.startsWith("I couldn’t find") == true } }
            assertEquals(1, repo.draft(requireNotNull(id))?.nodes?.size)
            press("Find Bookmarks on this screen")
            awaitModel("Fresh scan did not find the button") { nodes().any { it.text?.startsWith("I found") == true } }
            press("UI element · preview")
            press("Yes, save this tap")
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
            id = repo.latestDraft()?.id
            press("Save step")
            press("Save step")
            press("Save and swipe up")
            press("Save step")
            press("Finish · review graph")
            press("Save", prefix = true)
            val nodes = requireNotNull(repo.load(requireNotNull(id))).nodes
            assertEquals(listOf(FlowNodeType.START, FlowNodeType.REPEAT, FlowNodeType.DELAY, FlowNodeType.GESTURE, FlowNodeType.CLIPBOARD), nodes.map { it.nodeType })
            assertEquals(2, nodes.filterIsInstance<RepeatNode>().single().repeatCount)
            assertEquals(1000L, nodes.filterIsInstance<DelayNode>().single().delayMs)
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
            await("Expected a collapsed assistant") { nodes().any { it.contentDescription == "Show assistant controls" } }
            press("Show assistant controls")
            press("Minimize assistant")
            press("Show assistant controls")
            press("Save and search")
            press("Save text source")
            press("Save and open Notes fixture")
            press("Save input field")
            await("Expected a condition offer for the final Notes field") {
                nodes().any { it.text?.startsWith("Add a condition for “Note body”") == true }
            }
            press("Add condition")
            press("Save replay condition")
            id = repo.latestDraft()?.id
            press("Finish · review graph")
            press("Save", prefix = true)
            val graph = requireNotNull(repo.load(requireNotNull(id)))
            assertEquals(notesPkg, graph.nodes.filterIsInstance<LaunchAppNode>().single().appPackageName)
            val read = graph.nodes.filterIsInstance<ScreenMLNode>().single { it.recordedTextSource != null }
            assertEquals(InputSource.FromContext(read.outputContextKey), graph.nodes.filterIsInstance<InputNode>().single().inputSource)
            assertEquals(MissingTargetCondition(MissingTargetAction.WAIT), graph.nodes.filterIsInstance<InputNode>().single().ifMissing)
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

    @Test fun guidedMediaSearchRecordsHomeQueryAndChosenResult() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("guided") == "true")
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        awaitRecorderTestService(ui)
        val pkg = inst.context.packageName
        fun restartMedia(newToolbar: Boolean = false) {
            context.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra("count", -2).putExtra("newToolbar", newToolbar))
            await("Expected the initial screen with Home") { nodes().any { it.packageName == pkg && it.text?.toString() == "Home" } }
        }
        restartMedia()
        val intent = Intent(context, SemanticAutomationActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("command", "play one piece song in Recorder fixture")
        val scenario = androidx.test.core.app.ActivityScenario.launch<SemanticAutomationActivity>(intent)
        var id: String? = null
        try {
            press("Ask assistant")
            pressAfterModel("Yes, open Recorder fixture and find Search")
            await("Home should be offered as a way to reach Search") { nodes().any { it.text?.startsWith("I can see Home") == true } }
            id = repo.latestDraft()?.id
            repeat(2) {
                press("UI element · preview")
                press("Save, tap and continue")
            }
            press("Preview text entry")
            press("Save, search and find results")
            press("One Piece - Instrumental ·", prefix = true)
            await("Expected the save and correction choices for the selected result") {
                val options = nodes().map { it.text?.toString() }
                "Save step" in options && "That’s not it · look again" in options
            }
            press("Add condition")
            press("Wait 1 second and check again")
            press("Cancel")
            press("Save step")
            await("Expected a condition suggestion after saving the final video") {
                nodes().any { it.text?.toString() == "Add a condition for “One Piece - Instrumental”?" }
            }
            press("Add condition")
            press("Decrease attempts")
            press("Save replay condition")
            press("Finish · review graph")
            press("Save", prefix = true)
            val steps = requireNotNull(repo.load(requireNotNull(id))).nodes.filterIsInstance<ScreenMLNode>()
            assertEquals(listOf("Home", "Search", "Search", "One Piece - Instrumental"), steps.map { it.recordedSelector?.title })
            assertEquals("one piece song", steps[2].recordedSearchQuery)
            assertEquals(MissingTargetCondition(MissingTargetAction.WAIT, 2), steps.last().ifMissing)
            assertTrue(steps.dropLast(1).all { it.ifMissing == null })
            restartMedia(newToolbar = true)
            var task = -1
            scenario.onActivity { task = it.taskId }
            context.getSystemService(android.app.ActivityManager::class.java).appTasks.single { it.taskInfo?.taskId == task }.moveToFront()
            press("Run")
            await("Saved flow did not play the chosen result", 30000) {
                nodes().any { it.packageName == pkg && it.text?.toString() == "Playing One Piece - Instrumental" }
            }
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
            press("Guru Rao ·", prefix = true)
            press("Yes, open this chat")
            awaitModel("The model did not find the composer after choosing a chat") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Message input",true) == true }
            }
            id = repo.latestDraft()?.id
            press("Show me where it is")
            press("Message input ·", prefix = true)
            press("Tap")
            press("Preview text entry")
            press("Remember this control", prefix = true)
            press("Save, enter the text and continue")
            awaitModel("The assistant did not find Send after entering the text") {
                nodes().any { it.text?.startsWith("I found") == true && it.text?.contains("Send",true) == true }
            }
            assertTrue(nodes().any { it.packageName == inst.context.packageName && it.isEditable && it.text?.toString() == "L" })
            assertTrue(repo.draft(requireNotNull(id))!!.nodes.none { it is RepeatNode })
            press("UI element · preview")
            press("Yes, save this tap")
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
                press("Choose a visible chat")
                press("Record a tap to reach Guru R")
                press("Open recent conversation ·", prefix = true)
                press("Tap")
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

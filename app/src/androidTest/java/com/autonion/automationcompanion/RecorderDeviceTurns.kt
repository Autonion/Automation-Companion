package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.engine.*
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudChatIssue
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicitly opted-in phone audit. Seed the recorder's pre-turn state from a controlled app.
 * Exercise the real reply field, model chooser and condition editor against an in-memory graph.
 * No user draft is opened, written or replayed. No arbitrary model suggestion is dispatched.
 */
@RunWith(AndroidJUnit4::class)
class RecorderDeviceTurns {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val pkg = inst.context.packageName
    private val args = InstrumentationRegistry.getArguments()
    private val ui by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }
    private val prompts by lazy { String(Base64.decode(args.getString("cases"), Base64.DEFAULT), Charsets.UTF_8)
        .lines().associate { it.substringBefore('\t').toInt() to it.substringAfter('\t') } }
    private val initial by lazy { RecorderModel.selected(ctx) }
    private val available get() = mapOf("S" to InferenceMode.LOCAL_SLM, "L" to InferenceMode.SERVER_LLM,
        "C" to InferenceMode.CLOUD_API).mapValues { RecorderModel.configured(ctx, it.value) }
    private val order get() = args.getString("models", "LS").map { it.toString() }
    private val service get() = checkNotNull(AccessibilityRouter.getService()) { "Service disconnected" }
    private fun emit(record: JSONObject) = inst.sendStatus(0, Bundle().apply {
        putString("stream", "\nAUDIT $record\n")
    })
    private fun Any.read(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
    private fun Any.write(name: String, value: Any?) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)
    private fun View.descendants(): List<View> = if (this is ViewGroup)
        (0 until childCount).flatMap { getChildAt(it).descendants() } else listOf(this)
    private fun startFixture(id: Int = 0) {
        ctx.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("count", -7)
            .putExtra("filled", id == 43).putExtra("sameTitle", id == 30))
    }
    private suspend fun connect() {
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        // Name alone cannot distinguish Gemini via a router from Google's direct API.
        val cloud = available["C"]
        val uri = cloud?.endpoint?.let(android.net.Uri::parse)
        val google = uri?.scheme == "https" && uri.host == "generativelanguage.googleapis.com"
        emit(JSONObject().put("directGoogle", google).put("binding", AccessibilityRouter.isServiceConnected()).put("default", initial?.name)
            .put("comparison", if (RecorderFreeComparison.googleOnly) RecorderFreeComparison.flashLite else null)
            .put("models", JSONObject(available.mapValues { it.value?.name ?: "missing" })))
        if (args.getString("googleOnly") == "true") {
            check(google) { "Direct Google Gemini is not configured." }
            if (args.containsKey("freeComparison")) {
                check(RecorderFreeComparison.googleOnly && RecorderFreeComparison.enabled) {
                    "Expected the Google-only comparison model."
                }
            }
        }
        withTimeout(240000) {
            while (!AccessibilityRouter.isServiceConnected()) delay(400)
        }
        startFixture()
        RecorderWindow.awaitForeground(pkg)
        emit(JSONObject().put("fixture", RecorderWindow.scan(pkg).controls.size))
    }

    private inner class Turn(val id: Int, val tag: String) {
        val record = JSONObject().put("id", id).put("backend", tag)
        val calls = JSONArray()
        val switches = JSONArray()
        val start = StartNode()
        var graph = FlowGraph(name = "Test only", nodes = listOf(start))
        var previous = graph
        var beforeRule = graph
        lateinit var recorder: RecorderOverlay
        lateinit var screen: RecorderSnapshot
        val menu get() = recorder.read("conversation") as ConversationPanel
        val panel get() = recorder.read("panel") as LinearLayout
        val items get() = panel.descendants().filter { it.visibility == View.VISIBLE }
        val field get() = items.filterIsInstance<EditText>().single()
        val search get() = recorder.read("search") as SearchRecording?
        fun button(label: String): Button? = items.filterIsInstance<Button>().firstOrNull { it.text.toString() == label || it.contentDescription == label }
        fun click(label: String) {
            if (button(label) == null && menu.more.visibility == View.VISIBLE && menu.more.contentDescription == "More") menu.more.performClick()
            val item = requireNotNull(button(label)) { "Missing button $label" }
            check(item.isEnabled && item.performClick()) { "Disabled button $label" }
        }
        fun present() = RecorderOverlay::class.java.getDeclaredMethod("render").apply { isAccessible = true }.invoke(recorder)
        fun close() { if (this::recorder.isInitialized) recorder.close() }
        fun target(name: String) = screen.controls.single { it.selector.title.equals(name, true) }
        suspend fun reorder() {
            check(target("Reorder").node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            delay(400)
            val fresh = RecorderWindow.scan(pkg)
            val names = fresh.controls.map { it.selector.title }
            record.put("reordered", names.indexOf("Instrumental") < names.indexOf("Opening"))
        }
        fun append(node: FlowNode, rule: AssistedBranch?): FlowNode {
            previous = graph
            val edge = FlowEdge(fromNodeId = graph.nodes.last().id, toNodeId = node.id)
            graph = graph.copy(nodes = graph.nodes + node, edges = graph.edges + edge)
            if (rule != null) condition(node, rule)
            return node
        }
        fun condition(node: FlowNode, rule: AssistedBranch): FlowNode {
            beforeRule = graph
            graph = graph.addBranch(node, rule)
            return node
        }
        fun seed(node: FlowNode) {
            append(node, null)
            recorder.write("lastElement", node)
            recorder.write("lastSavedStep", node)
            recorder.write("undoStep", true)
            recorder.write("approvalCount", graph.nodes.size - 1)
        }
        fun element(name: String) = ScreenMLNode(label = name, recordedSelector = target(name).selector,
            mode = ScreenMLMode.UI_ATTRIBUTE)
        fun image() = VisualTriggerNode(assistedPackage = pkg,
            visionPresetJson = """{"name":"test","regions":[{"id":1,"x":0,"y":0,"width":12,"height":12,"templatePath":"test-only","color":0}]}""")
        fun select(ctr: RecorderControl) {
            recorder.write("snapshot", screen)
            recorder.write("selected", ctr)
            recorder.write("previewTap", true)
        }

        /** Trace the original callback without replacing the provider or saving its payload. */
        @Suppress("UNCHECKED_CAST")
        fun observe() {
            val session = menu.read("session") as RecorderSession
            val send = session.read("send") as suspend (RecorderModel, Boolean, String, String) -> String
            val traced: suspend (RecorderModel, Boolean, String, String) -> String = { model, explicit, sys, input ->
                val backend = available.entries.single { it.value == model }.key
                val trace = JSONObject().put("backend", backend).put("explicit", explicit)
                calls.put(trace)
                val startTime = SystemClock.elapsedRealtime()
                if (input.startsWith("{")) {
                    runCatching { JSONObject(input) }.getOrNull()?.let {
                        trace.put("fields", JSONArray(it.keys().asSequence().toList()))
                        if (it.has("step")) trace.put("step", it.getJSONObject("step"))
                    }
                }
                trace.put("priorToken", "TEST-PRIOR-719" in input || "TEST-PRIOR-719" in sys)
                check(backend != "C" || args.getString("reviewCloud") == "true")
                check(model == menu.model)
                try {
                    val result = if (backend == "C" && RecorderFreeComparison.enabled)
                        RecorderFreeComparison.reply(model, sys, input, trace) else send(model, explicit, sys, input)
                    result.also { trace.put("response", it.isNotBlank()) }
                } catch (e: Exception) {
                    trace.put("response", false).put("error", e.javaClass.simpleName)
                    if (e is RecorderReplyFailure) trace.put("reason", e.message)
                    throw e
                } finally { trace.put("ms", SystemClock.elapsedRealtime() - startTime) }
            }
            session.write("send", traced)
        }
        fun identity() = listOf(recorder.read("id"), graph, search, recorder.read("stepIndex"),
            recorder.read("approvalCount"), recorder.read("recipient"), recorder.read("messageText"),
            recorder.read("dismissedControls"), recorder.read("undoCondition"), recorder.read("undoStep"),
            recorder.read("selected"), recorder.read("matchingChoices"), recorder.read("branchEditor")?.read("request"),
            recorder.read("branchEditor")?.read("description"), recorder.read("branchEditor")?.read("limit"),
            items.filterIsInstance<EditText>().map { it.text.toString() })
        fun change(to: String, testCancel: Boolean = true) {
            val model = requireNotNull(available[to])
            val old = menu.model
            if (old == model) return
            val before = identity()
            val evidence = JSONObject().put("from", available.entries.single { it.value == old }.key).put("to", to)
            switches.put(evidence)
            if (testCancel) {
                click("Switch assistant")
                click(model.name)
                click("Cancel")
                evidence.put("cancel", menu.model == old && before == identity())
            }
            click("Switch assistant")
            click(model.name)
            click("Use for this recording")
            evidence.put("selected", menu.model == model).put("retained", before == identity())
                .put("defaultUnchanged", RecorderModel.selected(ctx) == initial)
            check(menu.model == model)
        }

        suspend fun open() {
            // Inputs and labels in this test are all from the test package.
            screen = RecorderWindow.scan(pkg)
            val chat = when (id) {
                38 -> MessageRecording("One Punch Man", 1, 0, true, "Alex Work")
                42 -> MessageRecording("One Piece", 1, 0, true, "Alex")
                45 -> MessageRecording("One Piece", 1, 0, false, "Alex Work")
                else -> null
            }
            val results = id in 25..30 || id in 34..36 || id == 53
            val query = when {
                id == 37 -> SearchRecording("One Punch Man", true)
                id == 39 -> SearchRecording("One Piece", true)
                id == 40 -> SearchRecording("Example", false)
                results -> SearchRecording("One Piece", true)
                else -> null
            }
            val plan = if (id == 41 || id == 43)
                listOf(GuideStep(GuideAction.INPUT_TEXT, "sample draft")) else emptyList()
            val hint = when (id) {
                31, 70 -> "Search"
                32 -> "Bookmarks"
                33 -> "Home"
                else -> "Bookmarks"
            }
            recorder = RecorderOverlay(service, pkg, hint, requireNotNull(initial), listOf(hint), chat, query,
                plan, emptyMap(), null, {}, {}, { graph = previous }, { graph = beforeRule },
                ::append, ::condition, { _, _, _ -> error("No synthetic search opener") }, { null }, {})
            recorder.write("launchVerified", true)
            recorder.write("collapsed", false)
            recorder.write("snapshot", screen)
            if (id == 70) seed(element("Home").copy(label = "Home TEST-PRIOR-719"))
            else if (results || id in listOf(31, 32, 33, 37, 38, 39, 40, 42, 45, 46)) seed(element("Home"))
            when {
                results -> {
                    recorder.write("stepIndex", 2)
                    val choices = when (id) {
                        26 -> listOf("Instrumental", "Opening")
                        27 -> listOf("Opening")
                        28, 53 -> listOf("Opening", "Instrumental", "Track 3")
                        else -> listOf("Opening", "Instrumental")
                    }
                    recorder.write("matchingChoices", if (id == 30) screen.controls.filter {
                        it.selector.title == "Opening" } else choices.map { target(it) })
                    if (id in listOf(28, 35, 36)) select(target("Opening"))
                }
                id in listOf(37, 38, 39, 40) -> {
                    recorder.write("stepIndex", 1)
                    select(screen.fields.first())
                }
                id == 31 -> select(target("Voice search"))
                id == 32 || id == 44 || id == 46 -> select(target("Bookmarks"))
                id == 42 -> recorder.write("matchingChoices", listOf(target("Alex Work"),target("Alex Gym")))
                id == 45 -> { recorder.write("stepIndex", 2); select(target("Send")) }
                id == 47 || id in 49..60 && id != 53 -> {
                    seed(if (id in listOf(47, 50, 57, 58, 59)) element("Bookmarks") else image())
                    recorder.write("stepIndex", 1)
                    recorder.write("snapshot", null)
                }
                id == 48 -> recorder.write("snapshot", null)
                id == 70 -> select(target("Voice search"))
            }
            recorder.show()
            observe()
            change(tag, false)
            if (id == 41 || id == 43) {
                val guide = recorder.read("plan") as GuidedPlanReview
                guide.inspect()
                present()
            }
            if (id == 47 || id in 49..60 && id != 53) {
                click("Add condition")
                if (id == 47) {
                    submit("if missing, wait 3 seconds", "Review condition")
                    click("Yes, save condition")
                    settle()
                    check(graph.nodes.size == 3)
                }
                if (id in listOf(52,54,55,56)) {
                    submit("If the image is missing, swipe down every 3 seconds", "Review condition")
                    check(button("Apply") != null)
                }
            }
        }

        suspend fun settle() {
            val startTime = SystemClock.elapsedRealtime()
            while ((recorder.read("job") as Job?)?.isActive == true) {
                if (recorder.read("editorOpen") == true) {
                    if (ui.rootInActiveWindow?.packageName == ctx.packageName && !record.has("picker")) {
                        record.put("picker", true)
                        delay(350)
                        if (ui.rootInActiveWindow?.packageName == ctx.packageName)
                            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                        delay(650)
                    }
                    check(SystemClock.elapsedRealtime() - startTime < 15000) { "Picker did not close" }
                }
                check(SystemClock.elapsedRealtime() - startTime < 145000) { "Recorder operation timed out" }
                delay(80)
            }
        }

        suspend fun submit(value: String, action: String = "Reply") {
            val control = field
            control.setText(value)
            click(if (action == "Reply" && button("Reply") == null && button("Retry") != null) "Retry" else action)
            settle()
        }

        fun evidence(): JSONObject {
            val shown = items.filterIsInstance<TextView>().filter { it !is EditText && it !is Button }
                .map { it.text.toString() }.filter { it.isNotBlank() }.take(5)
            val editor = recorder.read("branchEditor")
            val rule = editor?.read("request") as? BranchDescription
            val choice = recorder.read("formatChoice")
            val reply = recorder.read("suggestedReply") as? RecorderReply
            val guide = recorder.read("plan") as? GuidedPlanReview
            val repeat = graph.nodes.filterIsInstance<RepeatNode>().singleOrNull()
            return JSONObject().put("status", recorder.read("status")).put("shown", JSONArray(shown))
                .put("suggestion", reply?.kind?.name).put("chooser", choice != null)
                .put("match", (choice?.read("match") as? RecorderControl)?.selector?.title)
                .put("selected", (recorder.read("selected") as? RecorderControl)?.selector?.title)
                .put("rejected", (recorder.read("dismissedControls") as Collection<*>).size)
                .put("query", search?.query).put("pickResult", search?.selectResult)
                .put("message", recorder.read("messageText")).put("recipient", recorder.read("recipient"))
                .put("nodeCount", graph.nodes.size).put("edges", graph.edges.size)
                .put("priorText", if (id == 43) screen.fields.singleOrNull()?.draft else null)
                .put("planValue", (guide?.read("steps") as? List<*>)?.filterIsInstance<GuideStep>()?.firstOrNull()?.value)
                .put("retryCount", repeat?.repeatCount).put("interval", repeat?.delayBetweenMs)
                .put("approval", button("Yes, save condition") != null).put("limitPending", editor?.read("pickingLimit"))
                .put("retry", rule?.recheck).put("attempts", rule?.attempts).put("action", rule?.action)
                .put("argument", rule?.argument).put("intervalSec", rule?.intervalSeconds)
                .put("errors", JSONArray(items.filterIsInstance<EditText>().mapNotNull { it.error?.toString() }))
        }

        suspend fun runUtterance(text: String) {
            record.put("before", graph.nodes.size)
            val method = when (id) {
                52,54,55,56 -> "Apply"
                in 49..60 -> if (id == 53) "Reply" else "Review condition"
                else -> "Reply"
            }
            record.put("via", method)
            if (id == 29) reorder()
            val start = SystemClock.elapsedRealtime()
            if (id == 35) {
                // Check the handoff to capture without ever starting Android screen sharing.
                val monitor = inst.addMonitor(
                    com.autonion.automationcompanion.features.flow_automation.ui.FlowMediaProjectionActivity::class.java.name,
                    null, true)
                try {
                    submit(text, method)
                    record.put("requestedImageCapture", recorder.read("requestingGrant"))
                        .put("intercepted", monitor.hits)
                } finally { inst.removeMonitor(monitor) }
            } else submit(text, method)
            record.put("replyMs", SystemClock.elapsedRealtime() - start)
            record.put("result", evidence())
            if (id == 29 && recorder.read("formatChoice") != null) {
                click("Screen Understanding")
                settle()
                record.put("afterChoice", evidence())
            }
            if (id in 49..60 && button("Yes, save condition") != null &&
                (id in listOf(49,50,57,58) || id == 60 &&
                    (recorder.read("branchEditor")?.read("request") as? BranchDescription)?.attempts == 2)) {
                click("Yes, save condition")
                settle()
                record.put("saved", evidence())
            }
            if (id in 49..60 && graph.nodes.size >= 3) simulate()
        }

        /** Exercise the actual graph traversal on deterministic results without touching a personal app. */
        suspend fun simulate() {
            val node = graph.nodes[1]
            var taps = 0
            var misses = 0
            var actions = 0
            val expected = if (id == 58) 1 else 2
            if (id in listOf(49, 50, 54)) {
                var checks = 0
                val run = CoroutineScope(currentCoroutineContext()).launch {
                    FlowGraphTraversal(graph, FlowContext(graph), executeNode = { step ->
                        delay(20)
                        if (step.id == node.id) {
                            checks++
                            NodeResult.NoImageMatch("test")
                        } else NodeResult.Success
                    }).run(node)
                }
                withTimeoutOrNull(5000) { while (checks < 2 && run.isActive) delay(40) }
                val running = run.isActive
                run.cancelAndJoin()
                record.put("stop",running && run.isCancelled && checks >= 2)
            }
            withTimeout(25000) {
                val state = FlowGraphTraversal(graph, FlowContext(graph), executeNode = { step ->
                    check(actions <= 4) { "Too many retries" }
                    if (step.id == node.id) {
                        if (misses < expected) {
                            misses++
                            NodeResult.NoImageMatch("test")
                        } else { taps++; NodeResult.Success }
                    } else {
                        actions++
                        NodeResult.Success
                    }
                }).run(node)
                record.put("traversal", JSONObject().put("state", state.javaClass.simpleName)
                    .put("taps", taps).put("misses", misses).put("actions", actions))
            }
        }

        suspend fun route(to: String) {
            // Previously rejected Voice Search. Exercise a fresh, unfamiliar sentence in the same session.
            recorder.write("dismissedControls", setOf(target("Voice search").selector))
            select(screen.controls.single { !it.isTextField && it.selector.title == "Search" })
            present()
            submit("Could you take a fresh look at what's on screen for me?")
            record.put("source", evidence())
            change(to)
            submit("Could you take a fresh look at what's on screen for me?")
            record.put("result", evidence())
        }

        suspend fun chain(case: Int, seq: String) {
            val middle = seq[1].toString()
            val last = seq[2].toString()
            when (case) {
                1 -> {
                    field.setText("actually make that One Piece")
                    change(middle)
                    click("Reply")
                    settle()
                    record.put("middle", evidence())
                    change(last)
                    submit(prompts.getValue(39))
                }
                2 -> {
                    submit("no")
                    record.put("source", evidence())
                    change(middle)
                    submit("let me select")
                    record.put("middle", evidence())
                    click("Cancel")
                    change(last)
                    submit("use a UI element instead")
                }
                3 -> {
                    change(middle)
                    submit("if missing swipe down every 3 seconds", "Review condition")
                    field.setText("3")
                    record.put("middle", evidence())
                    change(last)
                    click("Apply")
                    settle()
                }
                4 -> {
                    // A synthetic saved image keeps all capture and consent dialogs out of a model handoff.
                    change(middle)
                    submit("if missing wait 3 seconds", "Review condition")
                    click("Yes, save condition")
                    settle()
                    record.put("middle", evidence())
                    change(last)
                    submit("undo that")
                }
                5 -> {
                    record.put("source", evidence())
                    change(middle)
                    submit(prompts.getValue(38))
                    record.put("middle", evidence())
                    change(last)
                    submit("yeah sure")
                }
                6 -> {
                    change(middle)
                    submit(prompts.getValue(50), "Review condition")
                    record.put("middle", evidence())
                    change(last)
                    click("Yes, save condition")
                    settle()
                    simulate()
                }
            }
            record.put("result", evidence())
        }
    }

    private suspend fun test(id: Int, tag: String, run: String, block: suspend Turn.() -> Unit) {
        val startTime = SystemClock.elapsedRealtime()
        val turn = Turn(id, tag)
        try {
            if (id in listOf(29,30,43) || runCatching { RecorderWindow.stamp(pkg) }.isFailure) {
                startFixture(id)
                delay(700)
                RecorderWindow.awaitForeground(pkg)
            }
            turn.open()
            turn.block()
        } catch (e: Exception) {
            turn.record.put("exception", e.javaClass.simpleName).put("detail", e.message?.take(135))
                .put("where", e.stackTrace.firstOrNull { it.className.contains("RecorderDeviceTurns") }?.lineNumber)
        } finally {
            turn.close()
            if (id in listOf(29,30,43)) {
                startFixture()
                delay(900)
            }
            emit(turn.record.put("run", run).put("calls", turn.calls).put("switches", turn.switches)
                .put("defaultOK", initial == RecorderModel.selected(ctx)).put("ms", SystemClock.elapsedRealtime() - startTime))
            delay(180)
        }
    }

    private suspend fun freshTurns() {
        val contexts = listOf(25,26,27,34,37,38,39,46,51,56,54,55,57,60)
        for ((i, setup) in contexts.withIndex()) {
            val prompt = prompts[107+i] ?: continue
            for (offset in order.indices) {
                val tag = order[(offset+i) % order.size]
                if (available[tag] == null) continue
                test(setup, tag, "F" + (7+i).toString().padStart(2,'0')) { runUtterance(prompt) }
            }
        }
    }

    private suspend fun contexts() {
        for ((index, entry) in prompts.entries.withIndex()) {
            val id = entry.key
            if (id !in 25..60) continue
            for (k in order.indices) {
                val tag = order[(k + index) % order.size]
                if (available[tag] == null) continue
                test(id, tag, "A$id") { runUtterance(entry.value) }
            }
        }
    }

    /** These assertions use the overlay itself. No remote inference or app actions are needed. */
    private suspend fun regressionChecks() {
        val tag = "L"
        suspend fun verify(id: Int, block: suspend Turn.() -> Unit) {
            val turn = Turn(id, tag)
            try {
                turn.open()
                turn.block()
                check(initial == RecorderModel.selected(ctx))
                emit(JSONObject().put("verified", id))
            } finally {
                turn.close()
                delay(250)
            }
        }
        verify(25) {
            val before = graph
            submit("Just show the results, don't open anything")
            check(search?.selectResult == false && search?.play == false && search?.targets?.size == 2)
            check(recorder.read("matchingChoices") == null && recorder.read("selected") == null)
            check(graph == before && calls.length() == 0)
        }
        verify(39) {
            val before = graph
            submit("results are enough, don't open anything")
            check(search?.selectResult == false && search?.play == false && search?.query == "One Piece")
            check(recorder.read("selected") != null && graph == before && calls.length() == 0)
        }
        verify(46) {
            val before = graph
            submit("wait, don’t do that")
            check(button("Resume review") != null && graph == before)
            click("Resume review")
            check(graph == before && evidence().optString("selected") == "Bookmarks")
        }
        verify(44) {
            val before = graph
            submit("just save it")
            check(graph == before && evidence().getString("status").contains("without tapping"))
        }
        verify(56) {
            submit("actually every five seconds", "Apply")
            check(evidence().getInt("intervalSec") == 5 && field.text.isEmpty())
            submit("3", "Apply")
            check(evidence().getInt("retryCount") == 3 && evidence().getLong("interval") == 5000L)
        }
        verify(60) {
            submit("if it’s missing keep scrolling until found but only twice", "Review condition")
            click("Swipe down")
            settle()
            check(evidence().getInt("attempts") == 2)
            click("Yes, save condition")
            settle()
            check(evidence().getInt("retryCount") == 2)
            simulate()
            check(record.getJSONObject("traversal").getInt("taps") == 1)
        }
        verify(49) {
            val send: suspend (RecorderModel, Boolean, String, String) -> String = { _, _, _, _ ->
                throw RecorderReplyFailure(CloudChatIssue.CREDIT)
            }
            requireNotNull(menu.read("session")).write("send", send)
            val prompt = "if absent do something helpful"
            submit(prompt, "Review condition")
            check(field.text.toString() == prompt && button("Retry review") != null)
            check(button("Switch assistant") != null && evidence().getString("status").contains("402"))
        }
        verify(40) {
            val session = requireNotNull(menu.read("session"))
            val slow: suspend (RecorderModel, Boolean, String, String) -> String = { _, _, _, _ -> awaitCancellation() }
            session.write("send", slow)
            val input = "Could you check this screen for me?"
            field.setText(input)
            click("Reply")
            delay(200)
            click("Cancel request")
            settle()
            check(field.text.toString() == input && button("Retry") != null)
            val fail: suspend (RecorderModel, Boolean, String, String) -> String = { _, _, _, _ ->
                throw RecorderReplyFailure(CloudChatIssue.RATE_LIMIT)
            }
            session.write("send", fail)
            click("Retry")
            settle()
            check(evidence().getString("status").contains("429") && field.text.toString() == input)
            click("Switch assistant")
            click("Cancel")
            check(field.text.toString() == input && search?.query == "Example")
        }
    }

    private suspend fun memory() {
        val directions = listOf("SL","LS","SC","CS","LC","CL")
        val controls = listOf(25 to 26, 25 to 27, 25 to 40, 32 to 55, 37 to 38, 52 to 53)
        for ((i, pair) in directions.withIndex()) {
            val source = pair[0].toString()
            val to = pair[1].toString()
            if (available[source] == null || available[to] == null) continue
            val (original, setup) = controls[i]
            test(setup, source, "M0" + (i+1)) {
                change(to)
                runUtterance(prompts.getValue(original))
            }
        }
        for ((i, seq) in listOf("SLC","SCL","LSC","LCS","CSL","CLS").withIndex()) {
            if (seq.any { available[it.toString()] == null }) continue
            test(listOf(37,31,51,49,38,50)[i], seq.first().toString(), "T0" + (i+1)) { chain(i+1,seq) }
        }
        val defaultTag = available.entries.single { it.value == initial }.key
        test(48, defaultTag, "isolation") {
            record.put("fresh", evidence()).put("defaultActive", menu.model == initial)
        }
        for ((i,pair) in directions.withIndex()) {
            if (available[pair[0].toString()] == null || available[pair[1].toString()] == null) continue
            test(70, pair[0].toString(), "R0" + (i+1)) { route(pair[1].toString()) }
        }
    }

    /** Local-only availability and replay checks. Never export a live label or send it to a model. */
    private suspend fun liveSurface(app: String, packageName: String, names: Set<String>, query: String? = null) {
        val result = JSONObject().put("app", app)
        fun failure(e: Exception) = when {
            e.message?.contains("protected", true) == true -> "protected-window"
            e.message?.contains("excluded", true) == true -> "excluded"
            e.message?.contains("different query", true) == true -> "existing-query"
            e.message?.contains("foreground", true) == true -> "not-foreground"
            e.message?.contains("other", true) == true -> "other-window"
            else -> e.javaClass.simpleName
        }
        try {
            val launch = ctx.packageManager.getLaunchIntentForPackage(packageName)
                ?: error("No launch intent")
            result.put("version",ctx.packageManager.getPackageInfo(packageName,0).versionName)
            ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            RecorderWindow.awaitForeground(packageName)
            delay(1600)
            val screen = RecorderWindow.scan(packageName)
            val matches = screen.controls.filter { c -> names.any { c.selector.title.equals(it,true) } }
            val gates = setOf("Log in","Sign in","Get started","Create account","Accept & continue","Allow","Continue with Google","Sign up free")
            result.put("read",true).put("controls",screen.controls.size).put("fields",screen.fields.size)
                .put("matches",matches.size).put("gate",screen.controls.any { it.selector.title in gates })
            if (app == "Clock") {
                val tab = matches.singleOrNull() ?: return
                val node = ScreenMLNode(label = "Stopwatch", mode = ScreenMLMode.UI_ATTRIBUTE,
                    recordedSelector = tab.selector)
                val answer = RecordedTapRunner.run(node, expected = screen.stamp)
                result.put("stopwatchTap",answer == NodeResult.Success)
                delay(800)
                val after = RecorderWindow.scan(packageName)
                result.put("stopwatchSelected", after.selectedItems.any { it.title.contains("Stopwatch",true) })
                    .put("idle",after.controls.any { it.selector.title.equals("Start",true) })
            }
            if (query != null) {
                // Only a verified blank search field on a public catalog. Never tap a result.
                var current = screen
                if (current.fields.none { it.isSearchBox() }) {
                    val opener = matches.filter { !it.isTextField }.singleOrNull() ?: return
                    val node = ScreenMLNode(label = "Search", mode = ScreenMLMode.UI_ATTRIBUTE,
                        recordedSelector = opener.selector)
                    val answer = RecordedTapRunner.run(node, expected = current.stamp)
                    result.put("searchTap", answer == NodeResult.Success)
                    if (answer != NodeResult.Success) return
                    delay(1400)
                    current = RecorderWindow.scan(packageName)
                }
                val target = current.fields.singleOrNull { it.isSearchBox() } ?: return
                result.put("field",true)
                if (target.draft.isNotEmpty() && target.draft != query) {
                    result.put("protectedExisting",true)
                    return
                }
                RecordedTapRunner.submitSearch(current, target.selector, query)
                result.put("submitted",true)
                delay(2900)
                val after = RecorderWindow.scan(packageName)
                result.put("queryVisible",after.fields.any { it.draft.equals(query,true) } ||
                    after.controls.any { it.selector.title.contains(query,true) })
                result.put("candidateCount", after.controls.count { !it.isTextField &&
                    SearchRecording(query,true).matchesResult(it.selector) })
            }
        } catch (e: Exception) { result.put("error", failure(e)) }
        finally { emit(result) }
    }

    private suspend fun dailyApps() {
        liveSurface("Clock", "com.coloros.alarmclock",setOf("Stopwatch"))
        liveSurface("YouTube","com.google.android.youtube",setOf("Search","Search YouTube"),"One Piece")
        liveSurface("Spotify","com.spotify.music",setOf("Search","What do you want to listen to?"),"The Weeknd")
        liveSurface("Play Store","com.android.vending",setOf("Search","Search apps & games"),"VLC")
        liveSurface("Amazon","in.amazon.mShop.android.shopping",setOf("Search","Search Amazon.in","Search Amazon"),"1TB SSD")
        liveSurface("Swiggy","in.swiggy.android",setOf("Search","Search for restaurants and food"))
        liveSurface("Chrome","com.android.chrome",setOf("Search or type URL","Search or type web address"))
        liveSurface("Maps","com.google.android.apps.maps",setOf("Search here","Search"))
        liveSurface("Calendar","com.google.android.calendar",setOf("Create","Create new event","Search"))
        liveSurface("Keep","com.google.android.keep",setOf("Create","New note","Take a note","Search your notes"))
        liveSurface("Gmail","com.google.android.gm",setOf("Search in mail","Search"))
        liveSurface("Files","com.google.android.apps.nbu.files",setOf("Downloads"))
        liveSurface("Instagram","com.instagram.android",setOf("Reels","Reels, tab"))
        liveSurface("ChatsMock","com.applylabs.whatsmock.free",setOf("Chats","Search","New chat"))
        startFixture()
        RecorderWindow.awaitForeground(pkg)
    }

    @Test fun exercise() {
        assumeTrue(args.getString("synthetic") == "true")
        ui.serviceInfo
        if (android.os.Build.MODEL.contains("sdk", true) && args.getString("guidedBackend") == "ollama") {
            RecorderAuthoringTest().configureLoopbackModel()
            awaitRecorderTestService(ui)
        }
        runBlocking(Dispatchers.Main) {
            connect()
            for (stage in args.getString("stages","turns,memory").split(',')) {
                when (stage) {
                    "openings" -> withContext(Dispatchers.IO) { RecorderAmbiguityPass().openings() }
                    "fresh" -> freshTurns()
                    "turns" -> contexts()
                    "regression" -> regressionChecks()
                    "memory" -> memory()
                    "daily" -> dailyApps()
                    "repeatLocal" -> for (number in 1..2) {
                        withContext(Dispatchers.IO) { RecorderAmbiguityPass().runOpenings(number) }
                        for (id in listOf(39,49,51,54,56,58,60)) {
                            for (backend in listOf("S", "L")) {
                                test(id, backend, "repeat$number-A$id") { runUtterance(prompts.getValue(id)) }
                            }
                        }
                    }
                    "compare" -> {
                        check(RecorderFreeComparison.enabled && order == listOf("C"))
                        withContext(Dispatchers.IO) { RecorderAmbiguityPass().openings() }
                    }
                    "routes" -> {
                        check(RecorderFreeComparison.enabled)
                        for ((i, pair) in listOf("SL","LS","SC","CS","LC","CL").withIndex()) {
                            test(70, pair[0].toString(), "R0" + (i + 1)) { route(pair[1].toString()) }
                        }
                        test(40, "S", "M03") { change("C"); runUtterance(prompts.getValue(25)) }
                        test(37, "S", "T01") { chain(1, "SLC") }
                    }
                }
            }
        }
        check(initial == RecorderModel.selected(ctx))
    }
}

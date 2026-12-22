package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.engine.AppearanceGate
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.model.TargetWatch.Mode
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ScreenLessonTest {
    private val start = StartNode()
    private val graph = FlowGraph(name = "Draft", nodes = listOf(start))
    private val tap = ScreenMLNode(recordedSelector = RecordedSelector("player", "Button", "next", "Next", null, null, null))
    private val each = TargetWatch(Mode.EACH)

    @Test fun onlyExplicitRecurrenceCreatesAnAppearanceWatch() {
        for (words in listOf("Can you tap the image above whenever it appears?", "Tap it every time it shows up",
            "tap it once each time it appears", "whenever I see that cover tap it")) {
            assertEquals(words, each, ShownIntent.local(words)?.watch)
        }
        assertNull(ShownIntent.local("Tap it")!!.watch)
        assertNull(ShownIntent.local("Don't tap this"))
        assertNull(ShownIntent.local("If image is missing, swipe down for every 3 seconds"))
        assertNull(ShownIntent.local("tap it twice"))
        assertEquals(Mode.FIRST, ShownIntent.local("Wait until this appears and tap it")?.watch?.mode)
        val original = ShownIntent.local("tap it whenever it appears")
        assertEquals(Mode.FIRST, ShownIntent.local("Actually, only the first time", original)?.watch?.mode)
        assertEquals(3, ShownIntent.local("three times", original)?.watch?.limit)
        assertEquals("Notes", ShownIntent.local("when this disappears, open Notes")?.value)
        assertEquals("down", ShownIntent.local("keep scrolling until you see this")?.value)
        assertEquals("Hello World", ShownIntent.local("type Hello World here")?.value)
        assertEquals(ShownAction.PASTE, ShownIntent.local("put the text from before here")?.action)
    }

    @Test fun timedTapsNeedAnExplicitLimitDecision() {
        val ask = requireNotNull(ShownIntent.local("tap it every 3 seconds while visible"))
        assertTrue(ask.askLimit)
        assertEquals(TargetWatch(Mode.WHILE_VISIBLE, 4, 3), ShownIntent.local("4", ask)?.watch)
        assertEquals(TargetWatch(Mode.WHILE_VISIBLE, 0, 3), ShownIntent.local("until stopped", ask)?.watch)
        val gate = AppearanceGate(TargetWatch(Mode.WHILE_VISIBLE, 2, 3))
        gate.tapped(1000)
        assertFalse(gate.mayTap(3999))
        assertTrue(gate.mayTap(4000))
        gate.tapped(4000)
        assertTrue(gate.complete)
    }

    @Test fun neverRearmOnFlickerOrUnknownFrames() {
        val gate = AppearanceGate(each)
        var count = 0
        listOf(false, true, true, false, null, false, true, false, false, true, true).forEachIndexed { i, hit ->
            if (hit == null) gate.interrupted()
            else if (hit && gate.mayTap(i.toLong())) { count++; gate.tapped(i.toLong()) }
            else gate.observe(hit)
        }
        assertEquals(2, count)
        assertFalse(gate.complete)
        val once = AppearanceGate(TargetWatch(Mode.FIRST))
        once.tapped(0)
        assertTrue(once.complete)
        val gone = AppearanceGate(TargetWatch(Mode.DISAPPEAR))
        assertFalse(gone.mayTap(0))
        repeat(4) { gone.observe(false) }
        assertFalse(gone.complete)
        gone.observe(true)
        gone.observe(false)
        assertFalse(gone.complete)
        gone.observe(false)
        assertTrue(gone.complete)
    }

    @Test fun presenceChecksRequireTwoSeparateMissesBeforeAnotherConfirmedTap() {
        val gate = AppearanceGate(TargetWatch(Mode.EACH, limit = 2))
        assertEquals(WatchCheck.TAP, gate.nextCheck(0))
        gate.tapped(0)
        assertEquals(WatchCheck.PRESENCE, gate.nextCheck(1000))
        gate.observe(false)
        gate.interrupted()
        gate.observe(false)
        assertEquals(WatchCheck.PRESENCE, gate.nextCheck(3000))
        gate.observe(true)
        gate.observe(false)
        assertEquals(WatchCheck.PRESENCE, gate.nextCheck(4000))
        gate.observe(false)
        assertEquals(WatchCheck.TAP, gate.nextCheck(5000))
        gate.tapped(5000)
        assertTrue(gate.complete)
        assertFalse(gate.mayTap(9000))
    }

    @Test fun disappearanceConfirmsTheFirstHitAndTimedTapsStillRequireTheirInterval() {
        val gone = AppearanceGate(TargetWatch(Mode.DISAPPEAR))
        gone.observe(false)
        assertEquals(WatchCheck.CONFIRM, gone.nextCheck(0))
        gone.observe(true)
        assertEquals(WatchCheck.PRESENCE, gone.nextCheck(900))
        gone.observe(false)
        gone.observe(false)
        assertTrue(gone.complete)
        val timed = AppearanceGate(TargetWatch(Mode.WHILE_VISIBLE, intervalSeconds = 3))
        timed.tapped(0)
        repeat(2) { timed.observe(false) }
        assertEquals(WatchCheck.PRESENCE, timed.nextCheck(2999))
        assertEquals(WatchCheck.TAP, timed.nextCheck(3000))
    }

    @Test fun firstApprovalBindsStartAndAppSwitchIsConnected() {
        val first = graph.withDemonstration(start.id, DemonstratedStep("player", tap, true))
        assertNull(graph.findStartNode()?.appPackageName)
        assertTrue(first.findStartNode()!!.confirmOpenScreen)
        assertEquals("player", first.appAt(tap.id))
        val image = VisualTriggerNode(assistedPackage = "notes", watch = each)
        val next = first.withDemonstration(tap.id, DemonstratedStep("notes", image, false))
        assertEquals(4, next.reachableNodes().size)
        assertEquals("player", next.findStartNode()?.appPackageName)
        assertEquals("notes", next.appAt(image.id))
        assertFalse(next.hasOpenSuccessPort(image.id))
        assertTrue(next.branchWarnings().isEmpty())
        val format = Json { encodeDefaults = true }
        assertEquals(next, format.decodeFromString<FlowGraph>(format.encodeToString(FlowGraph.serializer(), next)))
        val repaired = next.replaceRecordedTarget(requireNotNull(next.nodeById(image.id)), tap.copy(id = image.id))
        assertEquals(each, repaired.nodeById(image.id)?.targetWatch)
        assertNull(Json.decodeFromString<ScreenMLNode>("{}").watch)
        assertFalse(Json.decodeFromString<StartNode>("{}").confirmOpenScreen)
    }

    @Test fun aDisappearanceCanContinueIntoAnotherApp() {
        val wait = tap.copy(watch = TargetWatch(Mode.DISAPPEAR))
        val after = LaunchAppNode(appPackageName = "notes")
        val next = graph.withDemonstration(start.id, DemonstratedStep("player", wait, true, after))
        assertEquals("notes", next.appAt(after.id))
        assertTrue(next.branchWarnings().isEmpty())
        assertEquals(wait.id, next.incomingSteps(after.id).single().fromNodeId)
        assertTrue(next.hasOpenSuccessPort(after.id))
        assertThrows(IllegalArgumentException::class.java) {
            graph.withDemonstration(start.id, DemonstratedStep("player", tap.copy(watch = each), true, after))
        }
    }

    @Test fun scrollingForTheTargetPreservesUnlimitedRecovery() {
        val swipe = GestureNode(recordedSwipe = RecordedSwipe("player", "up"))
        val step = DemonstratedStep("player", tap, false, recovery = AssistedBranch(swipe, recheck = true))
        val next = graph.withDemonstration(start.id, step)
        assertEquals(tap.id, next.outgoingEdges(swipe.id).single().toNodeId)
        assertTrue(next.hasOpenSuccessPort(tap.id))
        assertTrue(next.branchWarnings().isEmpty())
        assertNull(next.nodeById(tap.id)?.targetWatch)
    }

    @Test fun phoneActionRepliesAcceptOnlyOneSupportedAction() = runBlocking {
        suspend fun classify(text: String) = RecorderAssistant { system, _ ->
            assertTrue(system.contains("""{"action":"TAP"}"""))
            text
        }.shownAction("Give that button a single ordinary touch", "target")
        assertEquals("TAP", classify("""{"action":"TAP"}"""))
        assertEquals("WAIT_TAP", classify("\"WAIT_TAP\""))
        assertEquals("EACH_APPEARANCE", classify("each_appearance"))
        assertEquals("READ_TEXT", classify("```json\n{\"action\":\"READ_TEXT\"}\n```"))
        for (raw in listOf("""{"action":"TAP","target":"pay"}""", """{"action":["TAP"]}""",
            """{"action":"UNKNOWN"}""", """{"action":"TAP"""", "null", "tap this", """{"action":"LAUNCH_APP"}"""))
            assertNull(raw, classify(raw))
    }

    @Test fun typedFallbackCannotGenerateAClickOrAnApp() = runBlocking {
        val modes = listOf(InferenceMode.LOCAL_SLM, InferenceMode.SERVER_LLM, InferenceMode.CLOUD_API)
        val assistants = modes.map { RecorderModel(it, "fixture", "") }
        val calls = mutableListOf<InferenceMode>()
        val session = RecorderSession(assistants.first()) { model, _, _, input ->
            calls.add(model.mode)
            assertEquals("this one please", input)
            if (model.mode == modes.last()) """{"action":"tap","target":"other"}""" else "EACH_APPEARANCE"
        }
        val lesson = ScreenLesson("", true, { null }, { _, _ -> error("No model may set a limit") }) { error("No model may save a step") }
        lesson.intent = ShownIntent.local("tap it whenever it appears")
        for (assistant in assistants) {
            assertTrue(session.confirmSwitch(assistant, assistant))
            val result = session.assistant.shownAction("this one please", "target")
            if (assistant == assistants.last()) assertNull(result) else assertEquals("EACH_APPEARANCE", result)
            assertEquals(each, lesson.intent?.watch)
        }
        assertEquals(modes, calls)
    }
}

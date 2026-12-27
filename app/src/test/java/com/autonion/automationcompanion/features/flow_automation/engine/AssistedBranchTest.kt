package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.engine.executors.readCurrentClipboardText
import com.autonion.automationcompanion.features.flow_automation.recorder.BranchDescription
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderAssistant
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AssistedBranchTest {
    private val image = VisualTriggerNode(assistedPackage = "sample", outputContextKey = "thumbnail")
    private val notes = LaunchAppNode(appPackageName = "notes")
    private val start = StartNode()
    private val base = FlowGraph(name = "Search", nodes = listOf(start, image),
        edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = image.id)))
    private val miss = NodeResult.NoImageMatch(image.outputContextKey)

    @Test fun tapIfFoundRefersToTheOriginalTargetAndDoesNotAddASecondTap() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> error("No model required") }
        val rule = assistant.interpretBranch("if it's missing, scroll down until found and then tap if found")
        assertTrue(rule.tapWhenFound && rule.recheck)
        assertNull(rule.attempts)
        assertEquals("down", rule.argument)
        assertEquals(rule, assistant.interpretBranch("If it’s missing, scroll down until found, then tap it."))
        assertEquals(rule, assistant.interpretBranch("If missing, scroll down until found or stopped, tap it once found."))
        val timed = assistant.interpretBranch("If missing, scroll down every 3 seconds then tap it when found.")
        assertTrue(timed.tapWhenFound && timed.needsRetryCount)
        assertEquals(3, timed.intervalSeconds)
        assertEquals(2, timed.withRetries(2).attempts)
        val region = """{"id":1,"x":0,"y":0,"width":5,"height":5,"templatePath":"image","color":0}"""
        val single = image.copy(visionPresetJson = """{"name":"target","regions":[$region]}""")
        rule.checkSource(single)
        assertTrue(runCatching { rule.checkSource(single.copy(visionPresetJson =
            """{"name":"targets","regions":[$region,$region]}""")) }.isFailure)
        assertTrue(runCatching { rule.checkSource(InputNode()) }.isFailure)
        val swipe = GestureNode(gestureType = GestureType.SWIPE, recordedSwipe = RecordedSwipe("sample", "down"))
        assertTrue(rule.describe(swipe).contains("Tap the target once when found"))
        val graph = reopen(base.addBranch(image, rule.toBranch(swipe)))
        assertEquals(3, graph.nodes.size)
        var taps = 0
        var swipes = 0
        val result = FlowGraphTraversal(graph, FlowContext(graph), executeNode = { node ->
            when (node) {
                is VisualTriggerNode -> if (swipes < 4) miss else { taps++; NodeResult.Success }
                is GestureNode -> { swipes++; NodeResult.Success }
                else -> error("Unexpected node")
            }
        }).run(image)
        assertEquals(FlowExecutionState.Completed, result)
        assertEquals(4, swipes)
        assertEquals(1, taps)
        for (other in listOf("tap Send if found", "tap another button", "open Notes if found", "tap it twice")) {
            assertTrue(runCatching { assistant.interpretBranch("If missing, scroll down until found and then $other") }
                .exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun recurringSwipeNeedsAnExplicitLimitAndPreservesItsCadence() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> error("Should be understood locally") }
        val prompt = "If image is missing, swipe down for every 3 seconds"
        val rule = assistant.interpretBranch(prompt)
        val swipe = GestureNode(label = "Swipe down", gestureType = GestureType.SWIPE,
            recordedSwipe = RecordedSwipe("sample", "down"))
        assertTrue(rule.needsRetryCount)
        assertTrue(rule.describe(swipe).contains("swipe down every 3 seconds"))
        assertTrue(rule.describe(swipe).contains("How many times"))
        assertTrue(runCatching { rule.toBranch(swipe) }.isFailure)
        assertEquals(rule, rule.copy(attempts = 9).validatedFor(prompt))
        assertEquals(rule, assistant.interpretBranch("If missing, swipe down every three seconds."))
        assertEquals(rule.withRetries(4), assistant.interpretBranch(prompt + " for four times"))
        assertEquals(rule.withRetries(null), assistant.interpretBranch(prompt + " until found"))
        assertTrue(runCatching { assistant.interpretBranch("If missing, swipe up every 0 seconds") }.isFailure)
        assertTrue(assistant.interpretBranch("Check every 2 seconds").needsRetryCount)
        for (count in listOf(4, null)) {
            val answer = rule.withRetries(count)
            assertFalse(answer.needsRetryCount)
            val graph = reopen(base.addBranch(image, answer.toBranch(swipe)))
            val repeat = graph.nodes.filterIsInstance<RepeatNode>().single()
            assertEquals(count ?: 0, repeat.repeatCount)
            assertEquals(3000L, repeat.delayBetweenMs)
            assertTrue(repeat.fixedInterval)
            assertNotNull(graph.recoveryReturn(repeat, image.id))
            assertTrue(graph.nodes.none { it is DelayNode })
            assertTrue(graph.branchWarnings().isEmpty())
        }
    }

    @Test fun swipeIntervalAppliesOnlyToRechecksAndStopsOnTheFirstHit() = runBlocking {
        val swipe = GestureNode(gestureType = GestureType.SWIPE, recordedSwipe = RecordedSwipe("sample", "down"))
        for (limit in listOf(2, null)) {
            val graph = reopen(base.addBranch(image, AssistedBranch(swipe, recheck = true, attempts = limit, intervalMs = 20L)))
            var swipes = 0
            var checks = 0
            val outcome = FlowGraphTraversal(graph, FlowContext(graph), executeNode = { node ->
                val clock = currentCoroutineContext()[RetryInterval]
                assertEquals(node == image && checks > 0, clock != null)
                if (node.id == swipe.id) swipes++
                if (node == image && ++checks <= 2) miss else NodeResult.Success
            }).run(image)
            assertEquals(FlowExecutionState.Completed, outcome)
            assertEquals(2, swipes)
            assertEquals(3, checks)
        }
    }

    @Test fun swipeLimitRunsBackOnlyAfterTwoCleanMissRetries() = runBlocking {
        val rule = RecorderAssistant { _, _ -> error("This clause is explicit") }
            .interpretBranch("Try two swipes. If it still isn’t there, go back and stop.")
        assertEquals(2, rule.attempts)
        assertTrue(rule.backAfterLimit)
        val swipe = GestureNode(recordedSwipe = com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe("sample", rule.argument))
        val graph = reopen(base.addBranch(image, AssistedBranch(swipe, recheck = true, attempts = rule.attempts, backAfterLimit = true)))
        val back = graph.nodes.filterIsInstance<GestureNode>().single { it.recordedBackPackage == "sample" }
        assertEquals(listOf(image.id), visits(graph, NodeResult.Success))
        assertEquals(listOf(image.id), visits(graph, NodeResult.Failure("protected")))
        val order = visits(graph, miss).filterNot { graph.nodeById(it) is RepeatNode }
        assertEquals(listOf(image.id, swipe.id, image.id, swipe.id, image.id, back.id), order)
    }

    @Test fun requestedIntervalsAccountForTheBodyWithoutChangingOldDelays() {
        val repeat = RepeatNode(delayBetweenMs = 2000)
        assertEquals(2000L, repeat.pauseAfter(1470))
        assertEquals(530L, repeat.copy(fixedInterval = true).pauseAfter(1470))
        assertEquals(0L, repeat.copy(fixedInterval = true).pauseAfter(2200))
    }

    private fun reopen(graph: FlowGraph) = Json.decodeFromString<FlowGraph>(Json.encodeToString(graph))

    private suspend fun visits(graph: FlowGraph, result: NodeResult): List<String> {
        val visited = mutableListOf<String>()
        FlowGraphTraversal(graph, FlowContext(graph), executeNode = {
            visited.add(it.id)
            if (it.id == image.id) result else NodeResult.Success
        }).run(image)
        return visited
    }

    @Test fun editingTheOutcomeMovesThePortAndPreservesTheSourceOutput() = runBlocking {
        val missing = reopen(base.addBranch(image, AssistedBranch(notes)))
        val edge = requireNotNull(missing.failureEdge(image.id))
        assertEquals(EdgeCondition.IfNotImageFound("thumbnail"), edge.condition)
        val found = reopen(missing.withEdge(edge.copy(condition = EdgeCondition.IfImageFound("thumbnail"))))
        assertNull(found.failureEdge(image.id))
        assertEquals(listOf(image.id, notes.id), visits(found, NodeResult.Success))
        assertEquals(listOf(image.id), visits(found, miss))
        val restored = reopen(found.withEdge(found.edges.single { it.id == edge.id }.copy(condition = edge.condition)))
        assertEquals(edge, restored.failureEdge(image.id))
        assertEquals(listOf(image.id, notes.id), visits(restored, miss))
        assertEquals(listOf(image.id), visits(restored, NodeResult.Success))
        for (reason in listOf("Ambiguous", "Permission denied")) {
            assertEquals(listOf(image.id), visits(restored, NodeResult.Failure(reason)))
        }
    }

    @Test fun legacyFailureFlagStillRoutesMissAndCanBeChangedToFound() = runBlocking {
        val legacyEdge = FlowEdge(fromNodeId = image.id, toNodeId = notes.id, isFailurePath = true)
        val legacy = reopen(base.withNode(notes).withEdge(legacyEdge))
        assertEquals(listOf(image.id, notes.id), visits(legacy, miss))
        val edited = legacy.withEdge(legacyEdge.copy(condition = EdgeCondition.IfImageFound("thumbnail")))
        assertEquals(listOf(image.id, notes.id), visits(edited, NodeResult.Success))
        assertEquals(listOf(image.id), visits(edited, miss))
    }

    @Test fun foundConsumesTheSuccessPortAndRejectsADeadContinuation() {
        val found = base.addBranch(image, AssistedBranch(notes, BranchWhen.FOUND))
        assertFalse(found.hasOpenSuccessPort(image.id))
        assertTrue(found.hasOpenSuccessPort(notes.id))
        val wait = DelayNode()
        val dead = found.withNode(wait).withEdge(FlowEdge(fromNodeId = image.id, toNodeId = wait.id))
        assertTrue(dead.branchWarnings().single().contains("competing success paths"))
        assertTrue(runCatching {
            base.withNode(wait).withEdge(FlowEdge(fromNodeId = image.id, toNodeId = wait.id))
                .addBranch(image, AssistedBranch(notes, BranchWhen.FOUND))
        }.isFailure)
        val continued = found.withNode(wait).withEdge(FlowEdge(fromNodeId = notes.id, toNodeId = wait.id))
        assertTrue(continued.branchWarnings().isEmpty())
    }

    @Test fun clipboardOnlyTakesTheEmptyBranchAfterAVerifiedEmptyRead() = runBlocking {
        val read = ClipboardNode(operation = ClipboardOperation.READ, requireCurrentText = true)
        val graph = FlowGraph(name = "Text", nodes = listOf(read)).addBranch(read, AssistedBranch(notes))
        for (text in listOf(null, "", "New")) {
            val context = FlowContext(graph)
            context.put(read.contextKey, "Old")
            var openedNotes = false
            val outcome = FlowGraphTraversal(graph, context, executeNode = { node ->
                if (node == read) readCurrentClipboardText(read, context, text)
                else {
                    openedNotes = true
                    NodeResult.Success
                }
            }).run(read)
            assertEquals(text == "", openedNotes)
            assertEquals(text == null, outcome is FlowExecutionState.Error)
            assertEquals(text?.takeIf { it.isNotEmpty() }, context.getString(read.contextKey))
        }
    }

    @Test fun requestedWaitAndRetryLimitsHaveDistinctMeanings() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> error("Common phrases must be interpreted locally") }
        val once = assistant.interpretBranch("If the image is missing, wait 2 seconds")
        assertFalse(once.recheck)
        assertEquals("2", once.argument)
        assertEquals(1, assistant.interpretBranch("If the image is missing, wait 2 seconds and retry").attempts)
        assertEquals(5, assistant.interpretBranch("If the image is missing, retry 5 times").attempts)
        for (request in listOf("Keep checking every 2 seconds until the image appears",
            "If image is missing, swipe up until found", "If the target is missing, wait 1 second and retry forever")) {
            val loop = assistant.interpretBranch(request)
            assertTrue(loop.recheck)
            assertNull(loop.attempts)
        }
        val invented = BranchDescription(BranchWhen.MISSING, "WAIT", "2", recheck = true)
        assertFalse(invented.validatedFor("Wait two seconds if it is missing").recheck)
        assertEquals(1, invented.validatedFor("Wait two seconds and try again").attempts)
        assertTrue(runCatching { assistant.interpretBranch("If the image is missing, open Notes and tap New") }.isFailure)
        assertTrue(runCatching { assistant.interpretBranch("If missing, swipe up. Otherwise tap Continue.") }.isFailure)
    }

    @Test fun waitOnceDoesNotRecheckAndExplicitUnlimitedRetriesSurviveSaving() = runBlocking {
        for ((attempts, expectedChecks) in listOf(0 to 1, 1 to 2, 4 to 5, null to 100)) {
            val graph = reopen(base.addRecovery(image, "sample", MissingTargetAction.WAIT, attempts))
            var checks = 0
            var delays = 0
            val outcome = FlowGraphTraversal(graph, FlowContext(graph), executeNode = { node ->
                when (node) {
                    is VisualTriggerNode -> if (++checks < 100) miss else NodeResult.Success
                    is DelayNode -> { delays++; NodeResult.Success }
                    else -> NodeResult.Success
                }
            }).run(image)
            assertEquals(expectedChecks, checks)
            assertEquals(attempts?.coerceAtLeast(1) ?: 99, delays)
            if (attempts == null || attempts == 0) assertEquals(FlowExecutionState.Completed, outcome)
            else assertTrue(outcome is FlowExecutionState.Error)
        }
    }
}

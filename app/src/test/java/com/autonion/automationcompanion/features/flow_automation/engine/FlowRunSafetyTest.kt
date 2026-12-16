package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.core.vision.MatchResultNative
import com.autonion.automationcompanion.features.flow_automation.engine.executors.assistedImageWaitMs
import com.autonion.automationcompanion.features.flow_automation.engine.executors.missingResult
import com.autonion.automationcompanion.features.flow_automation.engine.executors.regionHit
import com.autonion.automationcompanion.features.flow_automation.engine.executors.requiresRecordedForeground
import com.autonion.automationcompanion.features.flow_automation.engine.executors.withAssistedImageWaitMs
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSelector
import com.autonion.automationcompanion.features.visual_trigger.service.AwaitGestureCompletion
import com.autonion.automationcompanion.features.visual_trigger.service.awaitGestureResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class FlowRunSafetyTest {
    @Test fun stopWaitsForAnAcceptedGestureButNeverDispatchesItsNextAction() = runBlocking {
        val callback = CompletableDeferred<Boolean>()
        var continued = false
        val playback = launch(AwaitGestureCompletion, start = CoroutineStart.UNDISPATCHED) {
            awaitGestureResult(callback, 5_000L)
            continued = true
        }
        playback.cancel()
        yield()
        assertFalse(playback.isCompleted)
        callback.complete(true)
        playback.join()
        assertTrue(playback.isCancelled)
        assertFalse(continued)

        val ordinaryVisionClient = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitGestureResult(CompletableDeferred(), 5_000L)
        }
        ordinaryVisionClient.cancelAndJoin()
        assertTrue(ordinaryVisionClient.isCancelled)
        assertFalse(awaitGestureResult(CompletableDeferred(), 1L))
    }

    @Test fun runClaimsAreExclusiveAndOldCommandsCannotControlReplays() {
        val runs = FlowRunRegistry()
        val first = requireNotNull(runs.reserve("A"))
        assertNull(runs.reserve("B"))
        assertNull(runs.reserve("A"))
        assertTrue(runs.matches("A", first.runId))
        assertFalse(runs.matches("B", first.runId))
        assertFalse(runs.matches("A", null))
        runs.release(first)
        val second = requireNotNull(runs.reserve("A"))
        assertNotEquals(first.runId, second.runId)
        assertFalse(runs.matches("A", first.runId))
        runs.release(first)
        assertEquals(second, runs.activeRun.value)
        runs.release(second)
        assertNull(runs.activeRun.value)
    }

    @Test fun freshConsentAppliesOnlyToTheStoppedRunAndExpiresOnANewStart() {
        val runs = FlowRunRegistry()
        val first = requireNotNull(runs.reserve("A"))
        runs.release(first, allowRecovery = true)
        assertNull(runs.reserve("B", first.runId))
        val recovered = requireNotNull(runs.reserve("A", first.runId))
        assertNotEquals(first, recovered)
        runs.release(recovered, allowRecovery = true)
        val other = requireNotNull(runs.reserve("B"))
        runs.release(other)
        assertNull(runs.reserve("A", recovered.runId))
        assertNull(runs.reserve("A", first.runId))
    }

    @Test fun startUsesRecorderChecksOnlyForAnAssistedSuccessor() {
        val start = StartNode(appPackageName = "video")
        fun awaits(next: FlowNode): Boolean =
            FlowGraph(name = "Sample", nodes = listOf(start, next),
                edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = next.id)))
                .requiresRecordedForeground(start)
        assertFalse(awaits(VisualTriggerNode(templateImagePath = "legacy.png")))
        assertFalse(awaits(VisualTriggerNode(visionPresetJson = "{}")))
        assertFalse(awaits(ScreenMLNode(mode = ScreenMLMode.OCR)))
        assertFalse(awaits(ScreenMLNode(automationStepsJson = "[]")))
        assertFalse(awaits(ClipboardNode(operation = ClipboardOperation.READ)))
        assertTrue(awaits(VisualTriggerNode(assistedPackage = "video")))
        assertTrue(awaits(ScreenMLNode(recordedSelector =
            RecordedSelector("video", "Button", null, "Search", null, null, null))))
    }

    @Test fun missingTextTakesAnExplicitBranchOnlyAfterACleanObservation() {
        val step = ScreenMLNode(mode = ScreenMLMode.OCR, targetLabel = "demo")
        val graph = FlowGraph(name = "Read", nodes = listOf(step))
        assertTrue(step.missingResult(FlowContext(graph)) is NodeResult.Failure)
        val context = FlowContext(graph.addBranch(step, AssistedBranch(DelayNode())))
        val key = step.outputContextKey
        context.put("${key}_target_x", 100)
        assertEquals(NodeResult.NoImageMatch(key), step.missingResult(context))
        assertNull(context.get<Int>("${key}_target_x"))
        val partial = step.missingResult(context, dispatched = true)
        assertTrue(partial is NodeResult.Failure && !partial.allowRecovery)
    }

    @Test fun assistedImageMatchingTreatsDuplicatesAsErrorsAndPreservesAnExplicitWait() {
        val hit = MatchResultNative(id = 3, matched = true)
        val duplicate = hit.copy(x = 25)
        assertNull(arrayOf(hit).regionHit(4, requireUnique = true))
        assertEquals(hit, arrayOf(hit, hit.copy(id = 5)).regionHit(3, requireUnique = true))
        assertEquals(hit, arrayOf(hit, duplicate).regionHit(3, requireUnique = false))
        assertTrue(runCatching { arrayOf(hit, duplicate).regionHit(3, requireUnique = true) }.exceptionOrNull() is IllegalStateException)
        val image = VisualTriggerNode(assistedPackage = "video")
        assertEquals(6_000L, image.assistedImageWaitMs)
        val slower = image.withAssistedImageWaitMs(20_000L)
        assertEquals(20_000L, slower.assistedImageWaitMs)
        assertTrue(slower.timeoutMs > slower.assistedImageWaitMs)
        assertEquals(30_000L, image.withAssistedImageWaitMs(Long.MAX_VALUE).assistedImageWaitMs)
    }

    @Test fun runtimeLabelsNeverExposeTheApprovedPayload() {
        val secret = "private-clipboard-value"
        val steps = listOf(InputNode(label = secret), ClipboardNode(label = secret),
            ScreenMLNode(label = secret), VisualTriggerNode(label = secret))
        for (step in steps) assertFalse(step.executionLabel.contains(secret))
    }
}

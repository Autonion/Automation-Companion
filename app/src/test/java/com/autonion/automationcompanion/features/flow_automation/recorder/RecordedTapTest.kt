package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.engine.*
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RecordedTapTest {
    @Test fun recoveryUsesEditableNodesAndResumesTheOuterRepeat() = runBlocking {
        val target = ScreenMLNode(recordedSelector = RecordedSelector("app", "Button", "id/play", "Play", null, null, null))
        val outer = RepeatNode(repeatCount = 2, delayBetweenMs = 0)
        val next = DelayNode()
        val graph = FlowGraph(name = "Play", nodes = listOf(outer, target, next), edges = listOf(
            FlowEdge(fromNodeId = outer.id, toNodeId = target.id),
            FlowEdge(fromNodeId = target.id, toNodeId = next.id)
        )).addRecovery(target, "app", MissingTargetAction.WAIT, 3)
        val recovery = graph.nodes.filterIsInstance<RepeatNode>().single { it.id != outer.id }
        val edited = Json.decodeFromString<FlowGraph>(Json.encodeToString(graph.withNode(recovery.copy(repeatCount = 12))))
        assertNull((edited.nodeById(target.id) as ScreenMLNode).ifMissing)
        assertEquals(listOf(outer.id), edited.incomingSteps(target.id).map { it.fromNodeId })
        var checks = 0
        var completed = 0
        val result = FlowGraphTraversal(edited, FlowContext(), { node ->
            when (node.id) {
                target.id -> if (++checks % 13 == 0) NodeResult.Success else NodeResult.NoImageMatch(target.outputContextKey)
                next.id -> { completed++; NodeResult.Success }
                else -> NodeResult.Success
            }
        }).run(outer)
        assertEquals(FlowExecutionState.Completed, result)
        assertEquals(26, checks)
        assertEquals(2, completed)
    }

    @Test fun recoveryStopsAtTheRequestedCountAndSkipsActionsOnHardFailure() = runBlocking {
        val node = VisualTriggerNode(assistedPackage = "app")
        val graph = FlowGraph(name = "Image", nodes = listOf(node))
            .addRecovery(node, "app", MissingTargetAction.WAIT, 2)
        assertTrue(graph.hasOpenSuccessPort(node.id))
        for (missing in listOf(false, true)) {
            var waits = 0
            var checks = 0
            val result = FlowGraphTraversal(graph, FlowContext(), { step ->
                if (step.id == node.id) {
                    checks++
                    if (missing) NodeResult.NoImageMatch(node.outputContextKey) else NodeResult.Failure("Protected window")
                } else {
                    if (step is DelayNode) waits++
                    NodeResult.Success
                }
            }).run(node)
            assertTrue(result is FlowExecutionState.Error)
            assertEquals(if (missing) 2 else 0, waits)
            assertEquals(waits + 1, checks)
        }
        val swipe = FlowGraph(name = "Image", nodes = listOf(node))
            .addRecovery(node, "app", MissingTargetAction.SWIPE_UP)
        assertEquals(RecordedSwipe("app", "up"), swipe.nodes.filterIsInstance<GestureNode>().single().recordedSwipe)
    }

    @Test fun uncappedSwipeUsesOnlyTheFailurePortAndReturnsInsideOuterRepeat() = runBlocking {
        val outer = RepeatNode(repeatCount = 2, delayBetweenMs = 0)
        val target = VisualTriggerNode()
        val next = DelayNode()
        val graph = FlowGraph(name = "Search", nodes = listOf(outer, target, next), edges = listOf(
            FlowEdge(fromNodeId = outer.id, toNodeId = target.id), FlowEdge(fromNodeId = target.id, toNodeId = next.id)
        )).addRecovery(target, "reader", MissingTargetAction.SWIPE_UP)
        assertEquals(listOf(outer), graph.nodes.filterIsInstance<RepeatNode>())
        assertEquals(graph.nodes.filterIsInstance<GestureNode>().single().id, graph.failureEdge(target.id)?.toNodeId)
        assertEquals(listOf(outer.id), graph.incomingSteps(target.id).map { it.fromNodeId })
        var checks = 0
        var swipes = 0
        var done = 0
        assertEquals(FlowExecutionState.Completed, FlowGraphTraversal(graph, FlowContext(), { node ->
            when (node) {
                target -> if (++checks % 4 == 0) NodeResult.Success else NodeResult.NoImageMatch(target.outputContextKey)
                is GestureNode -> { swipes++; NodeResult.Success }
                next -> { done++; NodeResult.Success }
                else -> NodeResult.Success
            }
        }).run(outer))
        assertEquals(6, swipes)
        assertEquals(2, done)
    }

    @Test fun customBranchCanLaunchAnotherAppWithoutChangingTheSuccessPath() = runBlocking {
        val request = RecorderAssistant { _, _ -> error("Common phrase should work with any model") }
            .interpretBranch("on image not found, open My Notes")
        assertEquals("My Notes", request.argument)
        val target = VisualTriggerNode()
        val next = DelayNode()
        val app = LaunchAppNode(appPackageName = "fixture.notes")
        val graph = FlowGraph(name = "Branch", nodes = listOf(target, next),
            edges = listOf(FlowEdge(fromNodeId = target.id, toNodeId = next.id)))
            .addBranch(target, AssistedBranch(app, request.whenResult))
        val reopened = Json.decodeFromString<FlowGraph>(Json.encodeToString(graph))
        for ((observation, expected) in listOf(NodeResult.Success to next.id,
            NodeResult.NoImageMatch(target.outputContextKey) to app.id, NodeResult.Failure("Gesture cancelled", false) to null)) {
            val visited = mutableListOf<String>()
            val state = FlowGraphTraversal(reopened, FlowContext(), {
                visited.add(it.id)
                if (it.id == target.id) observation else NodeResult.Success
            }).run(target)
            assertEquals(listOfNotNull(target.id, expected), visited)
            assertEquals(expected == null, state is FlowExecutionState.Error)
        }
    }

    @Test fun describedRetriesAndOutputConditionsUseNativeEdges() = runBlocking {
        val assistant = RecorderAssistant { _, _ ->
            """{"whenResult":"CONTAINS","value":"ready","action":"WAIT","argument":"2"}"""
        }
        val uncapped = assistant.interpretBranch("if the element is missing, scroll down and check again")
        assertNull(uncapped.attempts)
        assertEquals("down", uncapped.argument)
        val capped = assistant.interpretBranch("when image not found wait 2 seconds and retry up to 4 times")
        assertEquals(4, capped.attempts)
        val proposal = assistant.interpretBranch("wait a moment if the text includes ready")
        val source = ScreenMLNode(mode = ScreenMLMode.OCR, outputContextKey = "text")
        val next = DelayNode()
        val wait = DelayNode(delayMs = 2000)
        val graph = FlowGraph(name = "Reader", nodes = listOf(source, next),
            edges = listOf(FlowEdge(fromNodeId = source.id, toNodeId = next.id)))
            .addBranch(source, AssistedBranch(wait, proposal.whenResult, proposal.value))
        val reopened = graph.withNode(source.copy(outputContextKey = "new_text"))
        val routes = reopened.outgoingEdges(source.id)
        assertEquals(listOf(wait.id, next.id), routes.map { it.toNodeId })
        assertEquals(EdgeCondition.IfTextContains("new_text", "ready"), routes.first().condition)
        assertNull(routes.last().condition)
    }

    @Test fun reopenedControlsUseIdentityAndRejectAmbiguity() {
        val search = RecordedSelector("video", "android.widget.Button", "id/search", "Search", null, "id/toolbar", "bar")
        val other = search.copy(text = "Voice search")
        val moved = search.copy(parentId = "id/header", parentRole = "wrapper", resourceId = "new/search",
            role = "android.widget.ImageButton", text = null, description = "Search, tab 2 of 4")
        fun matches(vararg visible: RecordedSelector) = search.resolve(visible.toList()) { it }
        assertEquals(listOf(moved), matches(other, moved))
        assertEquals(listOf(search), matches(moved, search))
        assertEquals(2, matches(moved, moved).size)
        assertTrue(matches(other, moved.copy(packageName = "other")).isEmpty())
        assertEquals(listOf(search.copy(parentId = "other", text = null)),
            search.resolve(listOf(search.copy(parentId = "other", text = null)), field = true) { it })
        val item = search.copy(text = "Video A", description = "Play")
        assertTrue(item.resolve(listOf(item.copy(text = "Video B"))) { it }.isEmpty())
    }

    @Test fun finalConditionEditsTheRecordedNodeInPlace() {
        val field = RecordedSelector("pkg", "EditText", "id/search", "Search", null, null, null)
        val rule = MissingTargetCondition(MissingTargetAction.WAIT, 2)
        val query = ScreenMLNode(recordedSelector = field, recordedSearchQuery = "music")
        val read = ScreenMLNode(recordedTextSource = RecordedTextSource("pkg", "Text", "id/result", null))
        for (node in listOf(query, read, InputNode(recordedField = field), VisualTriggerNode(recordedImage = RecordedImage("pkg", 10, 10)))) {
            val graph = FlowGraph(name = "Final condition", nodes = listOf(node))
            val updated = graph.withNode(node.withMissingTargetCondition(rule))
            val saved = Json.decodeFromString<FlowGraph>(Json.encodeToString(updated)).nodes.single()
            assertEquals(node.id, saved.id)
            assertEquals(rule, saved.missingTargetCondition)
            assertEquals(node, saved.withMissingTargetCondition(null))
        }
        assertNull(DelayNode().conditionTarget)
    }
    @Test fun partialNamesMatchWholeWordPrefixesOnlyDuringAuthoring() {
        assertTrue(RecorderHints.nameMatches(" guru ", "Dr. Guru Rao"))
        assertTrue(RecorderHints.nameMatches("GU R", "Ｇｕｒｕ-Rao"))
        assertFalse(RecorderHints.nameMatches("Guru", "Suguru Rao"))
        assertFalse(RecorderHints.nameMatches("", "Guru Rao"))
        val old = """{"packageName":"pkg","role":"row","resourceId":"id/chat","text":"Guru","description":null,"parentId":null,"parentRole":null}"""
        val selector = Json.decodeFromString<RecordedSelector>(old)
        assertNull(selector.chatRowName)
        val approved = selector.copy(chatRowName = "Guru Rao", text = null)
        assertEquals(approved, Json.decodeFromString<RecordedSelector>(Json.encodeToString(approved)))
    }

    @Test fun localHintsHandleAmbiguityAndRankOnlyObservedControls() {
        val apps = listOf("Podcast" to "audio.app", "Podcast Lite" to "lite.app")
        assertNull(RecorderHints.packageFor("Open Podcast Lite and tap Later", apps))
        assertEquals("audio.app", RecorderHints.packageFor("Open Podcast and tap Later", apps))
        assertEquals("Shorts", RecorderHints.control("Create a flow that opens YouTube and goes to Shorts"))
        val selector = RecordedSelector("audio.app", "Button", null, "Later", null, null, null)
        assertTrue(RecorderHints.score("Later", selector) > RecorderHints.score("Later", selector.copy(text = "Latest")))
        assertNull(RecorderHints.packageFor("Podcasts", apps))
    }

    @Test fun missingAndOverlappingDuplicateCropsFail() {
        val crop = intArrayOf(1,2,1)
        assertEquals(1, ExactCropMatcher.uniqueOrigin(intArrayOf(0,1,2,1,0),5,1,crop,3,1))
        for (pixels in listOf(intArrayOf(1,2,1,2,1), intArrayOf(1,0,1,0,1))) {
            assertTrue(runCatching { ExactCropMatcher.uniqueOrigin(pixels,5,1,crop,3,1) }.isFailure)
        }
        assertTrue(runCatching { ExactCropMatcher.uniqueOrigin(intArrayOf(0,0),2,1,intArrayOf(0),1,1) }.isFailure)
        assertNull(ExactCropMatcher.findUniqueOrigin(intArrayOf(1,0,1,0,1),5,1,crop,3,1))
        assertTrue(runCatching { ExactCropMatcher.findUniqueOrigin(intArrayOf(1,2,1,2,1),5,1,crop,3,1) }.isFailure)
    }

    @Test fun exactSearchAgreesWithExhaustiveTwoDimensionalSearch() {
        val random = kotlin.random.Random(42)
        repeat(200) {
            val width = random.nextInt(2,10)
            val height = random.nextInt(2,9)
            val w = random.nextInt(1,width + 1)
            val h = random.nextInt(1,height + 1)
            val screen = IntArray(width * height) { random.nextInt(4) }
            val selected = random.nextInt(width - w + 1) + width * random.nextInt(height - h + 1)
            val crop = IntArray(w * h) { i -> screen[selected + (i / w) * width + i % w] }
            val hits = (0..height - h).flatMap { y -> (0..width - w).map { x -> y * width + x } }
                .filter { origin -> crop.indices.all { i -> screen[origin + (i / w) * width + i % w] == crop[i] } }
            val expected = hits.singleOrNull()?.takeIf { crop.distinct().size > 1 }
            assertEquals(expected, runCatching {
                ExactCropMatcher.uniqueOrigin(screen,width,height,crop,w,h)
            }.getOrNull())
        }
    }

    @Test fun strictFailureStopsEvenIfGraphHasRetryAndFailureEdges() = runBlocking {
        val recorded = VisualTriggerNode(recordedImage = RecordedImage("pkg", 100,200))
        val downstream = DelayNode()
        val graph = FlowGraph(name = "Test", nodes = listOf(recorded,downstream), edges = listOf(
            FlowEdge(fromNodeId = recorded.id, toNodeId = downstream.id, isFailurePath = true),
            FlowEdge(fromNodeId = recorded.id, toNodeId = downstream.id, condition = EdgeCondition.Retry())
        ))
        var calls = 0
        val result = FlowGraphTraversal(graph, FlowContext(), { calls++; NodeResult.Failure("Missing crop") }).run(recorded)
        assertEquals(1, calls)
        assertEquals(FlowExecutionState.Error(recorded.id, "${recorded.label}: Missing crop"), result)
    }

    @Test fun strictSelectorRoundTripsAndLegacyNodesStayOptOut() {
        val selector = RecordedSelector("pkg", "tab", null, "Library", null, "navigation", "bar")
        val step = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector)
        val graph = FlowGraph(name = "Library", nodes = listOf(step))
        assertEquals(graph, Json.decodeFromString<FlowGraph>(Json.encodeToString(graph)))
        assertNull(Json.decodeFromString<ScreenMLNode>("{}").recordedSelector)
        assertNull(Json.decodeFromString<VisualTriggerNode>("{}").recordedImage)
        assertNull(Json.decodeFromString<ScreenMLNode>("{}").ifMissing)
        assertNull(Json.decodeFromString<VisualTriggerNode>("{}").ifMissing)
        val condition = MissingTargetCondition(MissingTargetAction.SWIPE_UP, 2)
        val configured = step.copy(ifMissing = condition)
        assertEquals(condition, Json.decodeFromString<ScreenMLNode>(Json.encodeToString(configured)).missingTargetCondition)
        assertTrue(runCatching { condition.copy(attempts = 0) }.isFailure)
        assertTrue(runCatching { condition.copy(attempts = 11) }.isFailure)
        assertNull(step.configurationWarning())
        assertFalse(step.needsMediaProjection())
    }
}

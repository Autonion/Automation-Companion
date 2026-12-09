package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.engine.*
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RecordedTapTest {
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
        assertNull(step.configurationWarning())
        assertFalse(step.needsMediaProjection())
    }
}

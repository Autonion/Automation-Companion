package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssistedEditorTest {
    private val original = RecordedSelector("media", "EditText", "input", "Search", null, null, null)
    private val picked = original.copy(resourceId = "toolbar_search")

    @Test fun aVideoRequestDistinguishesTheMediaTypeFromALiteralTitle() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> """{"app":"YouTube","targets":[],"supported":true,"intent":"play","query":"one piece"}""" }
        fun request(title: String) = "Play $title in youtube"
        assertEquals("one piece", assistant.interpret(request("one piece video"), "YouTube").query)
        assertEquals("one piece video", assistant.interpret(request("\"one piece video\""), "YouTube").query)
        assertEquals("one piece song", assistant.interpret(request("one piece song"), "YouTube").query)
    }

    @Test fun insertionChecksTheSelectedPathAndDoesNotMoveLaunchBeforeEarlierSteps() {
        val start = StartNode(appPackageName = "media")
        val tap = ScreenMLNode(recordedSelector = original)
        val notes = LaunchAppNode(appPackageName = "notes")
        val graph = FlowGraph(name = "Either", nodes = listOf(start, tap),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = tap.id)))
            .addBranch(tap, AssistedBranch(notes))
        assertEquals("media", graph.appAt(tap.id))
        assertEquals("notes", graph.appAt(notes.id))
        assertNull(graph.withNode(start.copy(appPackageName = null)).appAt(tap.id))
        assertTrue(graph.validationErrors().isEmpty())
        assertTrue(graph.copy(edges = emptyList()).validationErrors().isNotEmpty())
    }

    @Test fun replacingSearchKeepsTheQueryAndRepairsItsOpener() {
        val start = StartNode(appPackageName = "media")
        val input = InputNode(recordedField = original, submitAfterInput = true,
            inputSource = InputSource.Static("one piece"))
        val graph = FlowGraph(name = "Search", nodes = listOf(start, input),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = input.id))).withLaunchSearchOpener(input)
        val result = graph.replaceRecordedTarget(input, ScreenMLNode(id = input.id, recordedSelector = picked))
        assertEquals(input.copy(recordedField = picked), result.nodeById(input.id))
        assertEquals(picked, result.nodes.filterIsInstance<ScreenMLNode>().single().reopenSearch?.field)
        assertEquals(graph.edges, result.edges)
    }

    @Test fun replacementKeepsMessageGuardsAndUpdatesOnlyTheLinkedSend() {
        val message = RecordedMessage(RecordedChatTitle("Sample", "title", null), original, "test")
        val entry = ScreenMLNode(recordedSelector = original, recordedMessage = message)
        val send = ScreenMLNode(recordedSelector = original.copy(text = "Send"), recordedMessage = message.copy(send = true))
        val other = send.copy(id = "unrelated")
        val graph = FlowGraph(name = "Messages", nodes = listOf(entry, send, other),
            edges = listOf(FlowEdge(fromNodeId = entry.id, toNodeId = send.id)))
        val result = graph.replaceRecordedTarget(entry, ScreenMLNode(id = entry.id, recordedSelector = picked))
        assertEquals(message.copy(field = picked), (result.nodeById(entry.id) as ScreenMLNode).recordedMessage)
        assertEquals(message.copy(field = picked, send = true), (result.nodeById(send.id) as ScreenMLNode).recordedMessage)
        assertEquals(other, result.nodeById(other.id))
        assertFalse(send.needsMediaProjection())
        assertTrue(runCatching { graph.replaceRecordedTarget(entry, VisualTriggerNode(id = entry.id)) }.isFailure)
    }
}

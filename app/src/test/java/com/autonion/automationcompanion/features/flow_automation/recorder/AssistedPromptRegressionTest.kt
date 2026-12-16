package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssistedPromptRegressionTest {
    // Simulate a small model silently dropping everything after the initial action.
    private val partial = RecorderAssistant { _, _ ->
        """{"app":"Clock","targets":[],"supported":true,"intent":"plan","steps":[{"action":"TAP","value":"Stopwatch"},{"action":"WAIT","value":5},{"action":"TAP","value":"Pause"}]}"""
    }

    @Test fun missingControlsAreRestoredOnlyForAnExplicitSequence() = runBlocking {
        assertEquals(listOf("Home"), partial.interpret("Take me back to the YouTube home page.", "YouTube").targets)
        val clock = partial.interpret("Open Clock, start the stopwatch, wait five seconds and pause it.", "Clock")
        assertEquals(listOf("Tap Stopwatch", "Tap Start", "Wait 5 seconds", "Tap Pause"), clock.steps.map { it.description })
        assertNull(explicitInstructions("Open Clock and show me the stopwatch. Don’t start it.", "Clock"))
        val scroll = partial.interpret("Scroll down twice on the YouTube home page, with three seconds between scrolls.", "YouTube")
        assertEquals(listOf("Tap Home", "Swipe up", "Wait 3 seconds", "Swipe up"), scroll.steps.map { it.description })
        assertEquals(GuideAction.SCROLL_TO_END, partial.interpret(
            "Slowly scroll to the bottom of this note. Stop when the page stops moving.").steps.single().action)
    }

    @Test fun toolbarAndQueryLabelsCannotBecomeVideos() {
        val search = SearchRecording("one piece", false, true)
        val label = RecordedSelector("app", "Button", null, "one piece", null, null, null)
        assertFalse(search.matchesResult(label))
        assertFalse(search.matchesResult(label.copy(resourceId = "id/search_query", parentId = "id/results")))
        assertFalse(search.matchesResult(label.copy(text = "one piece song", parentId = "id/suggestions")))
        val card = label.copy(description = "One Piece - Instrumental, 30 views, play Short")
        assertTrue(search.matchesResult(card))
        assertTrue(card.resultTitleVisible(listOf("Playing One Piece - Instrumental")))
        assertFalse(card.resultTitleVisible(listOf("Search", "One Piece - Trailer")))
        val field = label.copy(role = "EditText", text = "Search")
        val opener = ScreenMLNode(recordedSelector = label.copy(resourceId = "id/search_query"))
        val input = InputNode(recordedField = field, inputSource = InputSource.Static("one piece"), submitAfterInput = true)
        val graph = FlowGraph(name = "Replay", nodes = listOf(opener, input),
            edges = listOf(FlowEdge(fromNodeId = opener.id, toNodeId = input.id)))
        assertEquals(field, graph.searchFieldAfter(opener)?.field)
        assertNull(graph.searchFieldAfter(opener.copy(recordedSelector = label)))
        assertEquals(field, graph.searchFieldAfter(opener.copy(recordedSelector = label, recordedSearchOpener = true))?.field)
    }

    @Test fun modelCannotDowngradeAnUnresolvedChatToBareInputAndTaps() = runBlocking {
        val assistant = RecorderAssistant { _, _ ->
            """{"app":"Sample Chat","targets":[],"supported":true,"steps":[{"action":"INPUT_TEXT","value":"Ping"},{"action":"SEND_MESSAGE"}]}"""
        }
        val request = assistant.interpret("Send ‘Ping’ three times in Sample Chat")
        assertEquals("message", request.intent)
        assertEquals("Ping", request.messageText)
        assertTrue(request.steps.isEmpty())
        val gesture = RecorderAssistant { _, _ ->
            """{"app":"Video","targets":[],"supported":true,"steps":[{"action":"SWIPE","value":"UP"}]}"""
        }
        assertEquals("up", gesture.interpret("Swipe up once in Video", "Video").steps.single().value)
    }

    @Test fun constrainedSearchKeepsReviewAndExclusions() = runBlocking {
        val prompts = mapOf(
            "Find the official trailer for One Piece on YouTube. Skip the reaction videos." to ResultRule.TRAILER,
            "Find VLC in the Play Store and open its page. Don’t install anything." to ResultRule.LISTING,
            "Search Google for how to make filter coffee and open the first result that isn’t an ad." to ResultRule.ORGANIC,
            "Search YouTube for one piece and let me choose the thumbnail with Visual Trigger." to ResultRule.IMAGE,
            "Search YouTube for one piece. I’ll choose the video." to ResultRule.ANY
        )
        for ((prompt, rule) in prompts) {
            val request = partial.interpret(prompt)
            assertEquals(prompt, "select", request.intent)
            assertEquals(prompt, rule, request.resultRule)
        }
        val search = SearchRecording("VLC", false, true, ResultRule.LISTING)
        val install = RecordedSelector("store", "Button", null, "Install VLC", null, "results", null)
        assertFalse(search.eligibleResult(install))
        assertFalse(search.copy(rule = ResultRule.ORGANIC).eligibleResult(install.copy(text = "Sponsored VLC")))
    }

    @Test fun transferKeepsTheLiveSourceAndDestinationInOrder() = runBlocking {
        val list = partial.interpret("Make a shopping list in Notes with milk, bread and eggs on separate lines.")
        assertEquals("milk\nbread\neggs", list.steps.last().value)
        val append = partial.interpret("Paste what I copied into the current note, below what’s already there.")
        assertEquals(listOf(GuideAction.READ_CLIPBOARD, GuideAction.APPEND_VALUE), append.steps.map { it.action })
        val maps = partial.interpret("Find Mysore Palace in Maps and put its address in a new note.")
        assertEquals(listOf("Mysore Palace", "Mysore Palace", "address", "Notes", "New Note", ""), maps.steps.map { it.value })
        val notes = partial.interpret("Open the note called ‘Weekend plan’ and search its first line on YouTube.", "YouTube")
        assertEquals("Notes", notes.app)
        assertEquals(listOf(GuideAction.TAP, GuideAction.READ_FIRST_LINE, GuideAction.OPEN_APP, GuideAction.QUERY_VALUE),
            notes.steps.map { it.action })
        val developer = partial.interpret("Search for VLC in the Play Store, copy the developer’s name and look it up in Chrome.")
        assertEquals("developer’s name", developer.steps[2].value)
        assertEquals(GuideAction.QUERY_VALUE, developer.steps.last().action)
        val title = partial.interpret("Look up ‘Android accessibility’ in Chrome, copy the page title into Notes, then go back to the same Chrome tab.")
        assertEquals(GuideStep(GuideAction.OPEN_APP, "Chrome", verifyReturn = true), title.steps.last())
        val trip = partial.interpret("Open Maps, find Mysore Palace, copy its address into a note titled ‘Trip’, then return to Maps.")
        assertEquals("Trip", trip.steps[5].value)
        val watch = partial.interpret("Open ‘Watch later’ in Notes, search YouTube for its first line, and let me pick which video to play.")
        assertEquals(GuideAction.PICK_RESULT, watch.steps.last().action)
    }
}

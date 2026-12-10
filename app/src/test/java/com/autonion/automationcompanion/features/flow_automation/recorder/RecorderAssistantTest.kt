package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecorderAssistantTest {
    @Test fun preservesQuotedMessageWhenTheModelOnlyRecognizesTheApp() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"app":"WhatsApp","targets":[],"supported":true}""" }
        val prompt = """I want to send "L" message to my friend every 2 seconds in WhatsApp"""
        assertEquals(RecorderRequest("WhatsApp", emptyList(), true, "message", "L"), guide.interpret(prompt, "WhatsApp"))
        assertEquals("navigation", guide.interpret("""In WhatsApp tap "Send" """).intent)
    }

    @Test fun neverUsesAQuotedRecipientAsTheMessage() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"app":"Chat","targets":[],"supported":true,"intent":"message","messageText":"L"}""" }
        assertEquals("L", guide.interpret("""In Chat send "Test Friend" the message "L" """).messageText)
    }

    @Test fun unrelatedModelPicksRequireTheUserToIdentifyThem() {
        val control = ControlOption(0, "Bookmarks", "Button", "top", "menu", "savedBookmarks")
        assertFalse(control.supportsName("Archive"))
        assertFalse(control.supportsName("button"))
        assertTrue(control.supportsName("the Bookmarks button"))
        assertTrue(control.supportsName("Saved bookmarks"))
    }

    @Test fun interpretsTheRequestBeforeLookingAtControls() = runBlocking {
        val request = "Open Music, go to Library, then Downloads"
        val guide = RecorderAssistant { _, input ->
            assertEquals(request, input)
            """{"app":"Music","targets":["Library","Downloads"],"supported":true}"""
        }
        assertEquals(RecorderRequest("Music", listOf("Library", "Downloads"), true), guide.interpret(request))
    }

    @Test fun partialPlansCannotDropAQueryOrTurnASwipeIntoATap() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"app":"YouTube","targets":["Search"],"supported":true}""" }
        for ((request, needed) in listOf(
            "Open YouTube Shorts and swipe to the next short every 5 seconds" to "Gesture"
        )) {
            val result = runCatching { guide.interpret(request, "YouTube") }.exceptionOrNull()
            assertTrue(request, result?.message?.contains(needed) == true)
        }
        assertEquals(listOf(GuideStep(GuideAction.SWIPE, "down")),
            guide.interpret("Open YouTube, then scroll down", "YouTube").steps)
        for (request in listOf("Open YouTube and search for acoustic guitar lessons", "In YouTube look up acoustic guitar lessons")) {
            val interpreted = guide.interpret(request, "YouTube")
            assertEquals("search", interpreted.intent)
            assertEquals("acoustic guitar lessons", interpreted.query)
        }
        val play = guide.interpret("play one piece song in youtube", "YouTube")
        assertEquals("play", play.intent)
        val search = SearchRecording(requireNotNull(play.query), true)
        assertEquals("one piece song", search.query)
        assertEquals(3, search.targets.size)
        val card = RecordedSelector("media", "Button", "result", "One Piece – Opening Theme", null, "results", null)
        assertTrue(search.matchesResult(card))
        assertFalse(search.matchesResult(card.copy(text = "Play")))
        assertFalse(search.matchesResult(card.copy(parentId = "search_suggestion")))
        assertEquals(listOf("Search"), guide.interpret("In YouTube tap Search", "YouTube").targets)
        assertEquals("Search for music and swipe left", guide.interpret(
            """In Chat send "Search for music and swipe left" to my friend""", "Chat").messageText)
    }

    @Test fun weakModelStillPreservesTheHandoffAndNativeOperations() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"app":"Google","supported":true,"targets":[]}""" }
        val transfer = guide.interpret("Search for today's quote in Google and paste it in the Notes app")
        assertEquals("Google", transfer.app)
        assertEquals(listOf(GuideAction.QUERY, GuideAction.READ_TEXT, GuideAction.OPEN_APP, GuideAction.INPUT_VALUE),
            transfer.steps.map { it.action })
        assertEquals("Notes", transfer.steps[2].value)
        val plan = guide.interpret("""Open Notes and repeat 3 times then wait 2 seconds then swipe left then type "Hello" then read clipboard then copy "done" to clipboard""", "Notes")
        assertEquals(listOf(GuideAction.REPEAT, GuideAction.WAIT, GuideAction.SWIPE, GuideAction.INPUT_TEXT,
            GuideAction.READ_CLIPBOARD, GuideAction.WRITE_CLIPBOARD), plan.steps.map { it.action })
        assertTrue(runCatching { transfer.copy(steps = listOf(GuideStep(GuideAction.INPUT_VALUE))).checkedPlan() }.isFailure)
    }

    @Test fun navigationUsesScreenEvidenceForNamedControlsAndAsksOnTies() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"app":"YouTube","targets":["Shorts"],"supported":true}""" }
        val target = guide.interpret("In YouTube open the Shorts tab", "YouTube").targets.single()
        assertEquals("Shorts tab", target)
        val navigation = NavigationControls(target)
        val shelf = ControlOption(0, "Shorts", "Button", "middle", "video_shelf")
        val tab = ControlOption(30, "Shorts", "Button", "bottom", "bottomNavigation")
        assertFalse(navigation.eligible(shelf))
        assertEquals(listOf(tab), navigation.exact(listOf(shelf, tab)))
        assertEquals(listOf(tab), NavigationControls("Shorts").exact(listOf(shelf, tab)))
        val duplicate = tab.copy(id = 31, location = "top")
        assertEquals(listOf(tab, duplicate), navigation.exact(listOf(tab, shelf, duplicate)))
        assertTrue(navigation.exact(listOf(shelf, tab.copy(label = "Shorts highlights"))).isEmpty())
        assertEquals(listOf(shelf), NavigationControls("Shorts button").exact(listOf(shelf)))
    }

    @Test fun onlySuppliedControlsCanBeProposed() = runBlocking {
        val options = listOf(ControlOption(4, "Shorts", "Tab", "bottom", "navigation"))
        var response = """{"id":4}"""
        val guide = RecorderAssistant { _, input ->
            assertTrue(input.contains("navigation"))
            response
        }
        assertEquals(4, guide.locate("Shorts", options))
        response = """{"id":null}"""
        assertNull(guide.locate("Shorts", options))
        for (invalid in listOf("""{"id":9}""", """{"id":4,"action":"click"}""", "not JSON")) {
            response = invalid
            assertTrue(runCatching { guide.locate("Shorts", options) }.isFailure)
        }
    }

    @Test fun emptyAndUnsupportedRequestsCannotInventAnAction() = runBlocking {
        val guide = RecorderAssistant { _, _ -> error("No model request expected") }
        assertNull(guide.locate("Shorts", emptyList()))
        assertTrue(runCatching { guide.interpret(" ") }.isFailure)
        val unsupported = RecorderAssistant { _, _ -> """{"app":"","targets":[],"supported":false}""" }
        assertTrue(runCatching { unsupported.interpret("write a message") }.isFailure)
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecorderAssistantTest {
    @Test fun literalAppTapAndPlaybackDoNotNeedAnInference() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> error("Unexpected model request") }
        val tap = assistant.interpret("Open Recorder fixture and tap Bookmarks.", "Recorder fixture")
        assertEquals("Recorder fixture", tap.app)
        assertEquals(listOf("Bookmarks"), tap.targets)
        val play = assistant.interpret("Open Youtube and play one piece", "YouTube")
        assertEquals("play", play.intent)
        assertEquals("one piece", play.query)
    }

    @Test fun directTapExcludesConsequentialActions() {
        assertTrue(RecorderScope.allowsDirectTap("Search"))
        assertTrue(RecorderScope.allowsDirectTap("Home"))
        listOf("Send", "Delete all", "Confirm purchase", "Call Sam", "Pay now", "Upload", "Install",
            "Subscribe", "Log out", "").forEach { assertFalse(it, RecorderScope.allowsDirectTap(it)) }
    }

    @Test fun openingAChatAloneKeepsTheRecipientAndDoesNotAssumeAnInputOrSend() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> """{"app":"Demo","targets":["Send"],"supported":true}""" }
        val request = assistant.interpret("Open Sam’s chat in Demo.", "Demo")
        assertEquals("chat", request.intent)
        assertEquals(listOf("Sam"), request.targets)
        assertEquals(listOf("recipient"), MessageRecording("", 1, 0, draftOnly = true, recipient = "Sam").targets)
        assertTrue("Open Test Chat in Demo.".opensChatOnly("Demo", "Test Chat"))
        assertFalse("Open Test Chat in Demo and type ‘L’.".opensChatOnly("Demo", "Test Chat"))
        assertFalse("Open Sam's chat in Demo, then open Notes.".opensChatOnly("Demo", "Sam"))
    }

    @Test fun followUpDraftExtractsOnlyTheQuotedContent() {
        assertEquals("Hello", draftReply("Now type ‘Hello’ and leave it there."))
        assertEquals("Hello", draftReply("""Type "Hello"."""))
        assertEquals("Meet at 6", draftReply("Meet at 6"))
        assertNull(draftReply("   "))
        assertNull(draftReply("Type ‘’"))
    }

    @Test fun distinguishesMessageDirectionAndChatHeadersWithTheSameName() {
        val arrow = RecordedSelector("demo", "ImageView", "id/ibSendIncoming", null, null, "id/send", null)
        assertEquals(SendControl.INCOMING, arrow.sendControl())
        assertEquals(SendControl.OUTGOING, arrow.copy(resourceId = "id/ibSendOutGoing").sendControl())
        assertEquals(SendControl.SEND, arrow.copy(resourceId = null, description = "Send").sendControl())
        assertEquals(SendControl.UNKNOWN, arrow.copy(resourceId = "id/attach").sendControl())
        val row = arrow.copy(resourceId = "id/list_item", chatRowName = "Test Chat")
        val header = row.copy(resourceId = "id/open_profile")
        assertTrue(row.resolve(listOf(header)) { it }.isEmpty())
        assertEquals(listOf(row), row.resolve(listOf(header, row)) { it })
    }

    @Test fun quotedDraftEndsAtInputEvenWhenTheModelSuggestsSend() = runBlocking {
        val assistant = RecorderAssistant { _, _ ->
            """{"app":"Chat","targets":["Send"],"supported":true}"""
        }
        val prompt = "Open Guru’s chat in Chat and type ‘L’. Leave it unsent."
        val options = messageInstructions(prompt, "Chat")
        assertEquals("Guru", options.recipient)
        assertTrue(options.draftOnly)
        val request = assistant.interpret(prompt, "Chat")
        assertEquals("L", request.messageText)
        assertEquals(listOf("recipient", "message input"), MessageRecording("L",1,0,options.draftOnly).targets)
        assertTrue(messageInstructions("Type ‘On my way’ in this chat, but don’t send it.", "Chat").draftOnly)
        assertTrue(runCatching { assistant.interpret("Go to Test Chat. Don’t send anything.", "Chat") }.isFailure)
    }

    @Test fun literalSendAndTimingSurviveANumericOrMalformedModelPlan() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> "bad plan" }
        for (prompt in listOf("Send ‘Ping’ three times, two seconds apart.", "Send 'Ping' every 2 seconds, 3 times.")) {
            val request = assistant.interpret(prompt, "Chat")
            assertEquals("Ping", request.messageText)
            val options = messageInstructions(prompt, "Chat")
            assertFalse(options.draftOnly)
            assertEquals("3", options.count)
            assertEquals("2", options.seconds)
        }
        assertEquals("Test Chat", messageInstructions("Open Test Chat in Demo once. Send ‘Ping’ twice.", "Demo").recipient)
        assertFalse(messageInstructions("Send ‘do not send’ to my friend", "Demo").draftOnly)
    }

    @Test fun recognizesSimpleRechecksAndRejectsInventedOrForbiddenActions() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> """{"whenResult":"MISSING","action":"SWIPE","argument":"up"}""" }
        val swipe = assistant.interpretBranch("If the image isn’t there, swipe up and look again until you find it.")
        assertTrue(swipe.recheck)
        assertNull(swipe.attempts)
        val wait = assistant.interpretBranch("If it’s missing, wait two seconds and check again. Retry at most three times.")
        assertEquals("WAIT", wait.action)
        assertEquals("2", wait.argument)
        assertEquals(3, wait.attempts)
        assertTrue(runCatching { assistant.interpretBranch("If missing, don't scroll") }.isFailure)
        val plan = RecorderRequest("Notes", emptyList(), true, steps = listOf(GuideStep(GuideAction.INPUT_TEXT, "[Video link]")))
        assertTrue(runCatching { plan.checkInstructions("Paste its link in a note") }.isFailure)
    }

    @Test fun acceptsNumericWaitValueAndKeepsLiteralSearchWords() = runBlocking {
        val assistant = RecorderAssistant { _, _ ->
            """{"app":"Clock","targets":[],"supported":true,"intent":"plan","steps":[{"action":"WAIT","value":5}]}"""
        }
        assertEquals(5, assistant.interpret("Wait five seconds in Clock", "Clock").steps.single().amount)
        val search = RecorderAssistant { _, _ -> """{"app":"Video","supported":true,"targets":[]}""" }
        assertEquals("birds", search.interpret("Look up birds again on Video", "Video").query)
        assertEquals("birds again", search.interpret("Look up ‘birds again’ on Video", "Video").query)
        assertEquals(listOf("Library","Home"), search.interpret("Open Video and go to Library, then come back to Home.", "Video").targets)
    }

    @Test fun preservesResultChoiceAndRefusesToSilentlyPasteUnrelatedClipboardText() = runBlocking {
        val search = RecorderAssistant { _, _ ->
            """{"app":"Maps","targets":[],"intent":"search","query":"museum","supported":true}"""
        }
        assertEquals("select", search.interpret("Find museum in Maps and open its page", "Maps").intent)
        assertEquals("search", search.interpret("Find museum in Maps and just show the results", "Maps").intent)
        val transfer = RecorderRequest("Notes", emptyList(), true, steps = listOf(
            GuideStep(GuideAction.READ_TEXT, "list"), GuideStep(GuideAction.OPEN_APP, "Chat"),
            GuideStep(GuideAction.INPUT_CLIPBOARD)))
        assertTrue(runCatching { transfer.checkInstructions("Copy my list from Notes to Chat") }.isFailure)
        assertTrue(runCatching { search.interpretBranch("When found, wait one second before tapping") }.isFailure)
        assertEquals("", messageInstructions("Send ‘Hi’ zero times", "Chat").count)
    }

    @Test fun fallbackSearchPreservesTheQueryEvenWhenTheModelOnlyKnowsSwipe() = runBlocking {
        val guide = RecorderAssistant { _, _ -> """{"whenResult":"MISSING","action":"SWIPE","argument":"up"}""" }
        val branch = guide.interpretBranch("if image not found, search luffy in the same search box again")
        assertEquals("SEARCH", branch.action)
        assertEquals("luffy", branch.argument)
        assertEquals("Luffy", guide.interpretBranch("if image not found, search Luffy this time").argument)
        assertEquals("Luffy this time", guide.interpretBranch("if image not found, search “Luffy this time”").argument)
        assertEquals("東京 Again", guide.interpretBranch("When the result is missing, look up “東京 Again” using the previous field").argument)
        assertFalse(branch.recheck)
        assertTrue(runCatching { guide.interpretBranch("Whenever there are no matches, do another lookup for Tokyo") }.isFailure)
        assertTrue(runCatching { guide.interpretBranch("If nothing appears, please search for Tokyo instead") }.isFailure)
    }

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
        val request = "Open YouTube Shorts and swipe to the next short every 5 seconds"
        val question = runCatching { guide.interpret(request, "YouTube") }.exceptionOrNull() as OpeningQuestion
        assertEquals(listOf(GuideStep(GuideAction.TAP, "Shorts"), GuideStep(GuideAction.REPEAT, amount = 3),
            GuideStep(GuideAction.WAIT, amount = 5), GuideStep(GuideAction.SWIPE, "up")), question.answer("3").steps)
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

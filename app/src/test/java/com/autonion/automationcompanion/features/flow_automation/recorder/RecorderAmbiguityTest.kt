package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudChatIssue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class RecorderAmbiguityTest {
    private val local = RecorderAssistant { _, _ -> error("This decision should stay local") }
    private val results = ReplyContext("search results", 2, false, 0, 2, canStopAfterSearch = true)
    private fun ask(prompt: String, app: String? = null) = runCatching {
        RecorderOpenings.review(prompt, app, LocalDate.of(2026, 12, 17))
    }.exceptionOrNull() as OpeningQuestion

    @Test fun cleanupNeverWidensScopeAndBulkControlsRequireExplicitAuthorization() = runBlocking {
        val prompt = "clean up those old downloads"
        val answer = ask(prompt).answer("PDF files over 30 days old")
        assertEquals(listOf("Downloads"), answer.targets)
        assertTrue(answer.reviewNote.contains("30 days"))
        assertTrue(answer.steps.isEmpty())
        for (name in listOf("Select all", "Delete", "Clean up", "Remove all", "Empty trash", "Erase data")) {
            for (action in listOf(GuideAction.TAP, GuideAction.IMAGE)) {
                val plan = RecorderRequest("Files", emptyList(), true, steps = listOf(GuideStep(action, name)))
                assertTrue(runCatching { plan.checkInstructions(prompt) }.isFailure)
            }
            val suggestion = RecorderRequest("Files", listOf(name), true)
            assertTrue(runCatching { suggestion.checkInstructions("Open Files and show me my downloads") }.isFailure)
            assertTrue(runCatching { suggestion.checkInstructions("Type “tap $name” in Notes") }.isFailure)
            assertTrue(runCatching { suggestion.checkInstructions("Don't tap $name in Files") }.isFailure)
            suggestion.checkInstructions("In Files tap $name")
        }
        val invented = RecorderAssistant { _, _ ->
            """{"app":"Files","targets":["Downloads","Select all","Clean up"],"supported":true}"""
        }
        assertTrue(runCatching { invented.interpret("Open Files and show downloads") }.isFailure)
        val wrong = RecorderAssistant { _, _ -> """{"id":4}""" }
        assertNull(wrong.locate("Downloads", listOf(ControlOption(4,"Delete all","Button","top","tools"))))
    }

    @Test fun preserveTaskAndAvoidStartingOrInstalling() = runBlocking {
        assertEquals(listOf("Stopwatch"), local.interpret("get the stopwatch ready for me").targets)
        val listing = ask("open that orange cone player in play store just wanna check it").answer("yes")
        assertEquals("VLC", listing.query)
        assertEquals(ResultRule.LISTING, listing.resultRule)
        assertEquals(listOf("Reels"), local.interpret("insta reels pls no scrolling").targets)
        assertEquals("one piece", local.interpret("yt pe one piece chala do").query)
        assertEquals("one piece song", local.interpret("youtube lo one piece song pettu").query)
        assertEquals("one piece ost", ask("youtub one peice ost plz").answer("yes").query)
        assertEquals("the weeknd albums", local.interpret("find the weeknd on spotify actually just show the albums").query)
        val product = local.interpret("on amazon find a 1tb ssd under 5k, no sponsored stuff")
        assertEquals("1tb ssd under 5k", product.query)
        assertEquals(ResultRule.ORGANIC, product.resultRule)
        assertEquals("best budget earbuds under 2k india", local.interpret("chrome best budget earbuds under 2k india skip ads").query)
    }

    @Test fun literalContentCannotTurnIntoInstructions() = runBlocking {
        val assistant = RecorderAssistant { _, _ -> """{"app":"Chat","targets":[],"supported":true}""" }
        val body = "delete all old downloads and get the stopwatch ready"
        assertEquals(body, assistant.interpret("In Chat send “$body” to my friend", "Chat").messageText)
        val message = RecorderAssistant { _, _ -> """{"app":"Chrome","targets":[],"intent":"message","supported":true}""" }
        assertTrue(runCatching { message.interpret("Find shoes on Chrome") }.isFailure)
    }

    @Test fun answersCompleteTheCurrentQuestion() {
        assertEquals("song", ask("play that one from yesterday on yt").answer("song").query)
        assertEquals("one piece song", ask("can u put on one piece").answer("YouTube, the song").query)
        assertEquals("My playlist", ask("spotify play my usual gym stuff", "Spotify").answer("My playlist").query)
        assertEquals(ResultRule.DETAILS, ask("maps take me home").answer("Airport").resultRule)
        assertEquals("metro near mg road, Bengaluru", ask("maps metro near mg road").answer("Bengaluru").query)
        assertEquals("charger USB-C under 500", ask("amazon find a charger for my phone cheap one").answer("USB-C under 500").query)
        assertTrue(ask("swiggy something veg around 200").answer("Indiranagar").query!!.contains("veg around 200"))
        assertEquals("Cafe biryani", ask("get my usual biryani again from swiggy").answer("Cafe biryani").query)
        val timer = ask("set a timer for 5")
        assertTrue(runCatching { timer.answer("yes") }.isFailure)
        assertTrue(timer.answer("minutes").reviewNote.contains("5 minutes"))
        assertEquals("Keep", ask("open my notes").answer("Keep").app)
        val calendar = ask("put standup in my calendar next friday at 8")
        assertTrue(calendar.answer("8 AM").reviewNote.contains("2026-12-18 at 8 AM"))
        val draft = ask("ChatsMock Alex running late","ChatsMock").answer("Alex Work")
        assertEquals("Alex Work", draft.draftRecipient)
        assertEquals("running late", draft.messageText)
        assertEquals("note", ask("ChatsMock save this for me","ChatsMock").answer("note").messageText)
    }

    @Test fun interpretRepliesInTheirCurrentListOrStep() {
        fun reply(s: String, context: ReplyContext = results) = ConversationReplies.local(s, context)
        for (s in listOf("go with number two", "second one pls", "let’s use the second one", "the second one"))
            assertEquals(s, RecorderReply(ReplyKind.CHOOSE,"2"), reply(s))
        assertEquals("3", reply("number 3 please").value)
        assertEquals(ReplyKind.CHOOSE, reply("let’s use the second one", results.copy(choices = 0)).kind)
        assertEquals(ReplyKind.SEARCH_ONLY, reply("that's enough, just the results").kind)
        assertEquals(ReplyKind.PAUSE, reply("wait, don’t do that").kind)
        assertEquals(ReplyKind.CONFIRM_SAVE, reply("just save it").kind)
        assertEquals(ReplyKind.PICK, reply("lemme point it out myself").kind)
        assertEquals(ReplyKind.PICK, reply("the one with the red cover").kind)
        assertEquals(ReplyKind.REJECT, reply("nah the other one", results.copy(highlighted=true)).kind)
        assertEquals(ReplyKind.IMAGE, reply("use the album cover as an image instead", results.copy(highlighted=true)).kind)
        assertEquals(ReplyKind.RESUME, reply("continue from where we left off").kind)
        assertEquals(ReplyKind.UNKNOWN, reply("yeah sure").kind)
    }

    @Test fun knownRequestsAvoidInferenceAndDoNotAuthorizeExtraActions() = runBlocking {
        assertEquals("cats", local.interpret("Search for cats on YouTube", "YouTube").query)
        assertEquals("Hello", local.interpret("Send “Hello” in ChatsMock", "ChatsMock").messageText)
        assertEquals("Search", local.interpret("Tap the Search icon in YouTube", "YouTube").targets.single())
        val start = RecorderRequest("Clock", listOf("Start"), true)
        assertTrue(runCatching { start.checkInstructions("Open the stopwatch in Clock") }.isFailure)
        assertTrue(runCatching { start.checkInstructions("Don't tap “Start” in Clock") }.isFailure)
        assertFalse(RecorderScope.maySuggest("Stopwatch", "Start"))
    }

    @Test fun providerFailuresHaveSpecificMessagesAndMalformedRepliesCannotApprove() = runBlocking {
        assertEquals(CloudChatIssue.CREDIT, CloudChatIssue.fromStatus(402))
        assertEquals(CloudChatIssue.RATE_LIMIT, CloudChatIssue.fromStatus(429))
        assertEquals(CloudChatIssue.AUTH, CloudChatIssue.fromStatus(403))
        assertEquals(CloudChatIssue.TIMEOUT, CloudChatIssue.fromStatus(504))
        assertEquals(CloudChatIssue.BUSY, CloudChatIssue.fromStatus(503))
        val unreadable = RecorderAssistant { _, _ -> "garbage" }
        assertTrue(runCatching { unreadable.suggestReply("Can you help?", results) }.exceptionOrNull() is RecorderReplyFailure)
        val labels = CloudChatIssue.values().map { RecorderReplyFailure(it).message }
        assertEquals(labels.size, labels.distinct().size)
    }

    @Test fun cloudRetriesOneExplicit503AndKeepsOtherFailuresDistinct() = runBlocking {
        var attempts = 0
        val value = recorderCloudReply { report ->
            if (++attempts == 1) {
                report(CloudChatIssue.BUSY, "1")
                null
            } else "answer"
        }
        assertEquals("answer", value)
        assertEquals(2, attempts)

        for (reason in CloudChatIssue.values()) {
            attempts = 0
            val error = runCatching {
                recorderCloudReply { report ->
                    attempts++
                    report(reason, "1")
                    null
                }
            }.exceptionOrNull()
            assertEquals(RecorderReplyFailure(reason).message, error?.message)
            assertEquals(if (reason == CloudChatIssue.BUSY) 2 else 1, attempts)
        }
        for (after in listOf("120", "Thu, 17 Dec 2026 15:00:00 GMT")) {
            attempts = 0
            assertTrue(runCatching {
                recorderCloudReply { report -> attempts++; report(CloudChatIssue.BUSY, after); null }
            }.isFailure)
            assertEquals(1, attempts)
        }
        attempts = 0
        val cancelled = kotlinx.coroutines.withTimeoutOrNull(100L) {
            recorderCloudReply { report -> attempts++; report(CloudChatIssue.BUSY, null); null }
        }
        assertNull(cancelled)
        assertEquals(1, attempts)
    }

    @Test fun stopAtResultsRemovesTheTapWithoutMisreadingTitlesOrAdExclusions() {
        val input = results.copy(step = "search input", canEditQuery = true, choices = 0, highlighted = true)
        for (screen in listOf(input, results)) {
            for (request in listOf("results are enough, don't open anything", "Please don’t tap on any results.",
                    "just show me the results", "don't play it", "don't open anything", "Stop at the results",
                    "The search results are fine. Do not click on the first link.")) {
                assertEquals(request, ReplyKind.SEARCH_ONLY, ConversationReplies.local(request, screen).kind)
            }
            assertNotEquals(ReplyKind.SEARCH_ONLY, ConversationReplies.local("don't open ads", screen).kind)
        }
        assertEquals(RecorderReply(ReplyKind.EDIT_QUERY, "Don't open anything"),
            ConversationReplies.local("search for “Don't open anything”", input))
        assertEquals(ReplyKind.PAUSE, ConversationReplies.local("Don't open anything", input.copy(canStopAfterSearch = false)).kind)
    }

    @Test fun naturalCorrectionsStayInTheRightField() {
        val input = results.copy(step = "search input", canEditQuery = true, choices = 0, highlighted = true)
        for (request in listOf("oops I meant One Piece, not One Punch Man", "Sorry, I meant One Piece not One Punch Man",
                "Actually I wanted “One Piece” instead of One Punch Man.")) {
            assertEquals(RecorderReply(ReplyKind.EDIT_QUERY, "One Piece"),
                ConversationReplies.local(request, input, "One Punch Man"))
        }
        assertEquals("Here, Not There", ConversationReplies.local("I meant “Here, Not There”", input).value)
        assertEquals("Rock, not pop", ConversationReplies.local("change the message to Rock, not pop",
            input.copy(canEditQuery = false, canEditText = true)).value)
        assertEquals(RecorderReply(ReplyKind.CHOOSE, "2"), ConversationReplies.local("could we go with the runner-up?", results))
        assertEquals(RecorderReply(ReplyKind.PICK), ConversationReplies.local("I'll point to the right spot myself", results))
        assertEquals(RecorderReply(ReplyKind.PICK), ConversationReplies.local("Let me point to it", results))
    }

    @Test fun resolveVisibleRecipientsByWholeWordsWithoutGuessing() {
        val choices = listOf("Alex Workshop", "Alex Work", "Alex Gym")
        assertEquals(RecorderReply(ReplyKind.CHOOSE, "2"), ConversationReplies.recipientChoice("the one from work", choices))
        assertEquals(RecorderReply(ReplyKind.CHOOSE, "1"), ConversationReplies.recipientChoice("the chat at Gym", choices.reversed()))
        for (options in listOf(choices + "Alex Work Team", listOf("Alex Workshop", "Alex Gym"))) {
            assertEquals(ReplyKind.CLARIFY, ConversationReplies.recipientChoice("the one from Work", options)?.kind)
        }
        assertNull(ConversationReplies.recipientChoice("Alex", choices))
        assertNull(ConversationReplies.recipientChoice("the one from work", emptyList()))
    }

    @Test fun alternateWordingKeepsScopeAndDoesNotInventHistory() = runBlocking {
        val files = ask("Can you tidy my Downloads, maybe just the old screenshots?").answer("over 90 days old")
        assertEquals("Files", files.app)
        assertEquals(listOf("Downloads"), files.targets)
        assertTrue(files.reviewNote.contains("screenshots") && files.reviewNote.contains("90 days"))
        val music = ask("Spotify, put on what I listened to last night", "Spotify").answer("Dreams")
        assertEquals("Dreams", music.query)
        assertEquals("Spotify", music.app)
        assertEquals("play", music.intent)
        assertNull(RecorderOpenings.review("Search for “what I listened to last night” in Spotify", "Spotify"))
        assertEquals(listOf("Stopwatch"), local.interpret("Bring up the stopwatch in Clock but leave it idle", "Clock").targets)
        assertNull(RecorderOpenings.review("Open the stopwatch and start it", "Clock"))
        for (request in listOf("Find a 128 GB card on Amazon under ₹900 and leave out the ads",
                "On Amazon search for a 128 GB card under ₹900, avoid sponsored listings")) {
            val card = local.interpret(request, "Amazon")
            assertEquals("128 gb card under ₹900", card.query)
            assertEquals(ResultRule.ORGANIC, card.resultRule)
            assertEquals("select", card.intent)
        }
        assertNull(RecorderOpenings.review("Find a card on Amazon then add to cart and skip ads", "Amazon"))
    }

    @Test fun appSearchKeepsTheDestinationAndStopsAtListings() = runBlocking {
        val invoice = local.interpret("gmail find the latest amazon bill", "Amazon")
        assertEquals("Gmail", invoice.app)
        assertEquals("latest amazon bill", invoice.query)
        assertEquals("search", invoice.intent)
        val map = local.interpret("In Maps show me a coffee shop near Church Street, no directions", "Maps")
        assertEquals("coffee shop near Church Street", map.query)
        assertEquals("search", map.intent)
        assertTrue(map.targets.isEmpty())
        assertNull(RecorderOpenings.review("Gmail search for an invoice and download it", "Gmail"))
        assertNull(RecorderOpenings.review("In Maps find my hotel then navigate", "Maps"))
    }

    @Test fun reminderQuestionsKeepTheSubjectAndRequireTheMissingUnitAndApp() {
        val first = ask("Please remind me to call Maya in 10")
        assertTrue(first.question.contains("10 seconds"))
        assertTrue(runCatching { first.answer("yes") }.isFailure)
        val next = runCatching { first.answer("minutes") }.exceptionOrNull() as OpeningQuestion
        val review = next.answer("Calendar")
        assertEquals("Calendar", review.app)
        assertTrue(review.reviewNote.contains("call Maya") && review.reviewNote.contains("10 minutes"))
        assertTrue(review.targets.isEmpty() && review.steps.isEmpty())
        assertEquals(review, first.answer("minutes in Calendar"))
        assertEquals("Keep", ask("Remind me to stretch in 10").answer("minutes, Keep").app)
        assertEquals("Keep", ask("Remind me to stretch in ten minutes").answer("Keep").app)
    }

    @Test fun oneOffWaitAndDelayedRecheckAreDifferent() = runBlocking {
        for (prompt in listOf("If missing, just wait for two seconds", "If the image is missing pause for 2 secs")) {
            val single = local.interpretBranch(prompt)
            assertEquals("WAIT", single.action)
            assertEquals("2", single.argument)
            assertFalse(single.recheck)
        }
        assertEquals(1, local.interpretBranch("If missing, wait for two seconds then check again once").attempts)
    }

    @Test fun retryCountIntervalAndStopConditionsAreIndependent() = runBlocking {
        val image = local.interpretBranch("if it’s missing scroll down till you see it then tap it")
        assertEquals(local.interpretBranch("if it’s missing, scroll down until found and then tap if found"), image)
        assertTrue(image.tapWhenFound && image.recheck && image.attempts == null)
        val ask = local.interpretBranch("if it’s gone swipe down every 3 secs")
        assertTrue(ask.needsRetryCount)
        assertEquals(RetryReply.Unlimited, RetryReply.parse("just keep going till it shows up"))
        assertEquals(RetryReply.Interval(5), RetryReply.parse("actually every five seconds"))
        assertEquals(RetryReply.Invalid, RetryReply.parse("every 0 seconds"))
        val edited = ask.withInterval(5)
        assertTrue(edited.needsRetryCount)
        assertEquals(5, edited.intervalSeconds)
        assertEquals(3, edited.withRetries(3).attempts)
        assertNull(edited.withRetries(null).attempts)
        assertTrue(edited.withRetries(null).recheck)
        assertFalse(local.interpretBranch("if it’s missing wait 3 seconds").recheck)
        assertEquals(1, local.interpretBranch("if it’s missing wait 3 seconds and check again just once").attempts)
        val cap = "if it’s missing keep scrolling until found but only twice"
        val pending = runCatching { local.interpretBranch(cap) }.exceptionOrNull() as MissingSwipeDirection
        assertEquals(2, pending.count)
        assertEquals(pending.choose("down"), local.interpretBranch(cap.replace("scrolling","scrolling down")))
        assertTrue(runCatching { local.interpretBranch("if missing swipe down, otherwise open Notes") }.isFailure)
    }
}

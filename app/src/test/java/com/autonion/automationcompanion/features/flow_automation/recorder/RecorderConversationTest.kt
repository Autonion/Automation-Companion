package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecorderConversationTest {
    private val finding = ReplyContext("navigation", 1, true, 0, 0)
    private val query = finding.copy(step = "search input", canEditQuery = true)

    @Test fun wordsReferToTheOpenQuestion() {
        assertEquals(RetryReply.Count(3), RetryReply.parse("Three times."))
        assertEquals(RetryReply.Count(4), RetryReply.parse("Retry 4 times"))
        assertEquals(RetryReply.Count(1), RetryReply.parse("once"))
        assertEquals(RetryReply.Count(2), RetryReply.parse("twice"))
        for (answer in listOf("Until found", "until I stop", "unlimited", "Keep trying until it appears"))
            assertEquals(answer, RetryReply.Unlimited, RetryReply.parse(answer))
        for (answer in listOf("", "0", "-1", "2147483648", "three seconds", "3.2", "until", "try 3 times or forever", "yes"))
            assertEquals(answer, RetryReply.Invalid, RetryReply.parse(answer))
        assertEquals(ReplyKind.UNKNOWN, ConversationReplies.local("3", finding).kind)
        assertEquals(RecorderReply(ReplyKind.CHOOSE, "3"), ConversationReplies.local("third", finding.copy(choices = 4)))
    }

    @Test fun correctionsStayWithTheCurrentStep() {
        val correction = "Actually, make that one punch man."
        assertEquals(RecorderReply(ReplyKind.EDIT_QUERY, "one punch man"), ConversationReplies.local(correction, query))
        assertEquals(ReplyKind.UNKNOWN, ConversationReplies.local(correction, finding).kind)
        assertEquals(RecorderReply(ReplyKind.EDIT_QUERY, "One Piece opening songs"),
            ConversationReplies.local("Actually, search for One Piece opening songs", query))
        assertEquals(RecorderReply(ReplyKind.EDIT_TEXT, "Meet @ 5:30 — bring ₹250 😊"),
            ConversationReplies.local("Type “Meet @ 5:30 — bring ₹250 😊”", finding.copy(canEditText = true)))
        for (answer in listOf("No, that’s voice search. Try again.", "Wrong control", "No", "Not this one", "No, the other Guru.")) {
            assertEquals(answer, ReplyKind.REJECT, ConversationReplies.local(answer, finding).kind)
        }
        assertEquals(ReplyKind.RESCAN, ConversationReplies.local("Try again", finding).kind)
        assertEquals(ReplyKind.SAVE_ONLY, ConversationReplies.local("Save only", finding).kind)
        assertEquals(ReplyKind.UNDO, ConversationReplies.local("Undo", finding).kind)
    }

    @Test fun incompleteGoalsDoNotBecomeGuesses() = runBlocking {
        var calls = 0
        val assistant = RecorderAssistant { _, _ -> calls++; """{"app":"Gallery","targets":["picture"],"supported":true}""" }
        for (prompt in listOf("Tap the lower one of these two identical pictures.", "Let me select it as an image.",
            "Tap the little blue bookmark icon. I can show you what it looks like.", "Search for jaguar.")) {
            val failure = runCatching { assistant.interpret(prompt) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains("Which app"))
        }
        assertEquals(0, calls)
        val clarification = runCatching { assistant.interpret("Play something on YouTube.", "YouTube") }
            .exceptionOrNull() as MissingSearchQuery
        assertEquals("YouTube", clarification.app)
        assertEquals("play", clarification.intent)
        assertEquals("Something", assistant.interpret("Play ‘Something’ on YouTube", "YouTube").query)
    }

    @Test fun followingUpCanNarrowTheGoalOrLeaveAnUnsentDraft() {
        val narrow = "Don’t pick a video. Save just the steps up to the search."
        assertEquals(ReplyKind.SEARCH_ONLY, ConversationReplies.local(narrow, query.copy(canStopAfterSearch = true)).kind)
        assertEquals(ReplyKind.UNKNOWN, ConversationReplies.local(narrow, finding).kind)
        val instruction = "Now type ‘Hello’ and leave it there."
        assertEquals(RecorderReply(ReplyKind.ADD_DRAFT, "Hello"),
            ConversationReplies.local(instruction, finding.copy(canAddDraft = true)))
        assertEquals(ReplyKind.UNKNOWN, ConversationReplies.local(instruction, finding).kind)
    }

    @Test fun pickersAndConditionsAreExplicit() {
        for (answer in listOf("Use an image instead", "Let me select it as an image.", "I want to pick that image again.", "Visual Trigger", "Image Match"))
            assertEquals(answer, ReplyKind.IMAGE, ConversationReplies.local(answer, finding).kind)
        for (answer in listOf("Show me", "Let me show you.", "Let me pick the chat myself.", "Let me select"))
            assertEquals(answer, RecorderReply(ReplyKind.PICK), ConversationReplies.local(answer, finding))
        for (answer in listOf("Screen Understanding", "Use a UI element instead"))
            assertEquals(answer, RecorderReply(ReplyKind.PICK, "element"), ConversationReplies.local(answer, finding))
        val rule = "If image is missing, swipe down for every 3 seconds"
        assertEquals(RecorderReply(ReplyKind.CONDITION, rule), ConversationReplies.local(rule, finding))
        assertEquals(ReplyKind.CONDITION, ConversationReplies.local("On image not found, open Notes.", finding).kind)
        assertEquals("Notes", BranchDescription.common("If it’s missing, open Notes.")?.argument)
        assertEquals(ReplyKind.UNKNOWN, ConversationReplies.local("Do not use an image", finding).kind)
    }

    @Test fun changingProvidersReusesTheStepWithoutForwardingAHistoryOrAllowingDispatch() = runBlocking {
        var answer = "REJECT"
        val inputs = mutableListOf<String>()
        val small = RecorderModel(InferenceMode.LOCAL_SLM, "phone.task", "")
        val local = RecorderModel(InferenceMode.SERVER_LLM, "local", "http://localhost")
        val cloud = RecorderModel(InferenceMode.CLOUD_API, "cloud", "https://example.invalid")
        val requests = mutableListOf<Pair<RecorderModel, Boolean>>()
        val session = RecorderSession(small) { destination, explicit, _, input ->
            requests.add(destination to explicit)
            inputs.add(input)
            """{"kind":"$answer"}"""
        }
        val assistant = session.assistant
        val step = query.copy(rejected = 1, completed = 2)
        assertEquals(ReplyKind.REJECT, assistant.suggestReply("That's the microphone", step))
        answer = "PICK"
        assertTrue(session.confirmSwitch(local, local))
        assertEquals(ReplyKind.PICK, assistant.suggestReply("I'll point it out", step))
        assertFalse(session.confirmSwitch(cloud, cloud.copy(endpoint = "https://changed.invalid")))
        assertEquals(local, session.model)
        assertTrue(session.confirmSwitch(cloud, cloud))
        assertEquals(ReplyKind.PICK, assistant.suggestReply("Let me indicate it", step))
        assertFalse(inputs.last().contains("microphone") || inputs.last().contains("point it out"))
        assertTrue(session.confirmSwitch(small, small))
        assertEquals(ReplyKind.PICK, assistant.suggestReply("It's over here", step))
        assertEquals(listOf(small to false, local to true, cloud to true, small to true), requests)
        assertTrue(inputs.all { it.contains("search input") && it.contains("\"rejected\":1") })
        for (invalid in listOf("SEND", "SAVE_ONLY", "UNDO", "EDIT_QUERY", "FINISH", "CONDITION")) {
            answer = invalid
            assertEquals(ReplyKind.UNKNOWN, assistant.suggestReply("whatever", step))
        }
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RecurringActionsTest {
    private val local = RecorderAssistant { _, prompt -> error("Unexpected model request for $prompt") }
    private fun tap(label: String) = GuideStep(GuideAction.TAP, label)
    private fun swipe(value: String) = GuideStep(GuideAction.SWIPE, value)
    private fun waitFor(seconds: Int) = GuideStep(GuideAction.WAIT, amount = seconds)
    private fun repeatSteps(count: Int) = GuideStep(GuideAction.REPEAT, amount = count)
    private fun ask(prompt: String, app: String? = "YouTube"): OpeningQuestion =
        assertThrows(OpeningQuestion::class.java) { runBlocking { local.interpret(prompt, app) } }

    @Test fun shortsAsksBeforeRepeatingOnlyTheGesture() {
        val question = ask("Play YouTube shorts, scroll every 10 seconds")
        assertTrue(question.repeatCount)
        assertTrue(question.question.contains("10 seconds"))
        for (answer in listOf("0", "-1", "1.2", "until found", "every 10 seconds", "yes", "999999999999")) {
            assertThrows(IllegalArgumentException::class.java) { question.answer(answer) }
        }
        assertEquals(listOf(tap("Shorts"), repeatSteps(0), waitFor(10), swipe("up")),
            question.answer("Until stopped").steps)
        assertEquals(listOf(tap("Shorts"), repeatSteps(4), waitFor(10), swipe("up")),
            question.answer("four times").steps)
    }

    @Test fun preservesSetupAndExplicitLimits() = runBlocking {
        val cases = mapOf(
            "Open YouTube and tap Shorts, swipe up every 10 seconds for 3 times" to
                listOf(tap("Shorts"), repeatSteps(3), waitFor(10), swipe("up")),
            "In YouTube, tap Refresh twice" to listOf(repeatSteps(2), tap("Refresh")),
            "Swipe left every 3s until I stop" to listOf(repeatSteps(0), waitFor(3), swipe("left")),
            "Every minute, tap Refresh 5 times" to listOf(repeatSteps(5), waitFor(60), tap("Refresh")),
            "Tap Refresh every second, 3 times" to listOf(repeatSteps(3), waitFor(1), tap("Refresh")),
            "Open YouTube, keep scrolling up until stopped" to listOf(repeatSteps(0), swipe("up"))
        )
        for ((prompt, expected) in cases) assertEquals(prompt, expected, local.interpret(prompt, "YouTube").steps)
    }

    @Test fun incompleteDirectionAndIntervalAreSeparateFromTheCount() {
        val direction = ask("In YouTube, scroll every few seconds")
        assertFalse(direction.repeatCount)
        val period = assertThrows(OpeningQuestion::class.java) { direction.answer("right") }
        assertThrows(IllegalArgumentException::class.java) { period.answer("0") }
        val times = assertThrows(OpeningQuestion::class.java) { period.answer("seven") }
        assertEquals(listOf(repeatSteps(2), waitFor(7), swipe("right")), times.answer("twice").steps)
        assertEquals(listOf(waitFor(3), tap("Play")), ask("tap Play every three seconds").answer("once").steps)
    }

    @Test fun literalsAndClipboardKeepTheirExactContents() {
        val literal = "one, two and three every 5 seconds"
        val question = ask("In Notes, type \"$literal\" every 2 seconds", "Notes")
        assertEquals(listOf(repeatSteps(2), waitFor(2), GuideStep(GuideAction.INPUT_TEXT, literal)),
            question.answer("2").steps)
        assertEquals(listOf(repeatSteps(5), waitFor(30), GuideStep(GuideAction.INPUT_CLIPBOARD)),
            ask("Paste every 30 seconds in Notes", "Notes").answer("5").steps)
        assertEquals(listOf(GuideStep(GuideAction.INPUT_TEXT, "every 5 seconds")),
            runBlocking { local.interpret("In Notes, type \"every 5 seconds\"", "Notes") }.steps)
    }

    @Test fun modelCanDescribeOnePassButCannotChooseItsOwnLoopOrCount() = runBlocking {
        val guide = RecorderAssistant { _, prompt ->
            assertFalse(prompt.contains("every"))
            """{"app":"Notes","targets":[],"supported":true,"intent":"plan","steps":[{"action":"REPEAT","amount":100},{"action":"IMAGE","value":"thumbnail"},{"action":"REPEAT","amount":0}]}"""
        }
        val question = runCatching { guide.interpret("In Notes pick the thumbnail every 8 seconds", "Notes") }
            .exceptionOrNull() as OpeningQuestion
        assertEquals(listOf(repeatSteps(3), waitFor(8), GuideStep(GuideAction.IMAGE, "thumbnail")),
            question.answer("3").steps)
    }

    @Test fun multiStepSuggestionsNeedExplicitLoopScope() = runBlocking {
        val guide = RecorderAssistant { _, _ ->
            """{"app":"Notes","targets":["Folder","Refresh"],"supported":true}"""
        }
        val q = runCatching { guide.interpret("In Notes refresh the folder every 3s until stopped", "Notes") }
            .exceptionOrNull() as OpeningQuestion
        assertThrows(IllegalArgumentException::class.java) { q.answer("0") }
        assertEquals(listOf(tap("Folder"), repeatSteps(0), waitFor(3), tap("Refresh")), q.answer("2").steps)
    }

    @Test fun conflictingInstructionsAreNotSilentlyRepeated() {
        for (prompt in listOf("Tap Refresh every 2 seconds and then swipe up", "Tap Refresh every 2s and tap Home every 5s",
            "Don't tap anything every 5 seconds", "Swipe right every 3 seconds until found",
            "Tap Refresh every 5 seconds 4 times until stopped")) {
            val problem = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { local.interpret(prompt, "YouTube") }
            }
            assertFalse(prompt, problem is OpeningQuestion)
        }
    }

    @Test fun clarificationKeepsTheEarlierAppAndAction() {
        val app = ask("Tap it every 5 seconds", null)
        val target = assertThrows(OpeningQuestion::class.java) { app.answer("YouTube") }
        val times = assertThrows(OpeningQuestion::class.java) { target.answer("Library") }
        val result = times.answer("twice")
        assertEquals("YouTube", result.app)
        assertEquals(listOf(repeatSteps(2), waitFor(5), tap("Library")), result.steps)
        assertThrows(IllegalArgumentException::class.java) { target.answer("Delete all") }
    }

    @Test fun recurringControlIsNotAQueryAndBareControlsDoNotInventCounts() {
        val search = ask("In YouTube use the search icon every twelve seconds")
        assertTrue(search.repeatCount)
        assertEquals(listOf(repeatSteps(3), waitFor(12), tap("search")), search.answer("3").steps)
        assertEquals(listOf(repeatSteps(0), waitFor(300), GuideStep(GuideAction.OPEN_APP, "Notes")),
            ask("Open Notes every five minutes", "Notes").answer("until I stop").steps)
        assertEquals(listOf(repeatSteps(2), waitFor(15), tap("Bookmarks"), swipe("down")),
            ask("Every fifteen seconds, tap Bookmarks and swipe down").answer("2").steps)
    }

    @Test fun validQueriesCanStillBeScheduled() = runBlocking {
        val plan = local.interpret("Search for funny cats on YouTube every minute until stopped", "YouTube")
        assertEquals(listOf(repeatSteps(0), waitFor(60), GuideStep(GuideAction.QUERY, "funny cats")), plan.steps)
    }

    @Test fun repeatCountIsNeverInferredFromAnInvalidIntervalOrCount() {
        val unknownPeriod = ask("Tap Refresh every 0 seconds, 3 times")
        assertFalse(unknownPeriod.repeatCount)
        assertEquals(listOf(repeatSteps(3), waitFor(6), tap("Refresh")), unknownPeriod.answer("6").steps)
        assertTrue(ask("Tap Refresh every 2 seconds for 0 times").repeatCount)
        assertTrue(ask("Tap Refresh every 2 seconds for 2.5 times").repeatCount)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { local.interpret("Tap Refresh -3 times", "YouTube") }
        }
    }

    @Test fun missingTitleDoesNotLoseTheIntervalOrInventAResult() {
        val title = ask("Play something on YouTube every minute")
        val times = assertThrows(OpeningQuestion::class.java) { title.answer("Rain sounds") }
        assertTrue(times.repeatCount)
        assertEquals(listOf(repeatSteps(2), waitFor(60), GuideStep(GuideAction.QUERY, "Rain sounds"),
            GuideStep(GuideAction.PICK_RESULT)), times.answer("twice").steps)
    }

    @Test fun onlyTheUserCanSupplyARepeatCount() {
        val arbitrary = RecorderRequest("YouTube", emptyList(), true, steps = listOf(repeatSteps(10), swipe("up")))
        for (prompt in listOf("Swipe up every 10 seconds", "Swipe up three times", "Swipe up until stopped")) {
            assertThrows(IllegalArgumentException::class.java) { arbitrary.checkInstructions(prompt) }
        }
        assertEquals(arbitrary, arbitrary.checkInstructions("Swipe up ten times"))
    }
}

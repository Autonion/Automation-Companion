package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.model.TargetWatch.Mode
import java.util.UUID

internal enum class ShownAction { TAP, TYPE, READ, PASTE, DISAPPEAR, FIND }

/** Language edits the pending action. The app, target and match method are always chosen locally. */
internal data class ShownIntent(
    val action: ShownAction = ShownAction.TAP,
    val watch: TargetWatch? = null,
    val value: String = "",
    val askLimit: Boolean = false,
    val firstLine: Boolean = false
) {
    val description get() = when (action) {
        ShownAction.TAP -> watch?.description ?: "Tap once"
        ShownAction.TYPE -> "Enter “$value” without submitting"
        ShownAction.PASTE -> if (firstLine) "Enter the first line of the selected text" else "Enter the previously selected text"
        ShownAction.READ -> if (firstLine) "Read the first line" else "Read the selected text"
        ShownAction.DISAPPEAR -> "Wait for it to appear and disappear" + if (value.isEmpty()) "" else ", then open $value"
        ShownAction.FIND -> "Scroll $value until found, then tap once"
    }

    companion object {
        private val repeated = Regex("""\b(whenever|each time|every time|everytime|reappears|comes back|on each appearance)\b""")
        private val first = Regex("""\b(only (?:the )?first time|just once|only once|one time|once only|one time only)\b""")
        private val tap = Regex("""\b(tap|click|press|hit|select)\b""")
        private val limit = Regex("""\b(?:up to |at most |stop after |only )?(\d+|one|two|three|four|five|six|seven|eight|nine|ten) (times?|taps?)\b""")
        private val interval = Regex("""\bevery (\d+|one|two|three|four|five|six|seven|eight|nine|ten) (?:seconds?|secs?|s)\b""")
        private val literal = Regex("""(?i)^(?:please )?(?:type|enter|put|write|input) (.+?)(?: (?:here|in (?:this|that)(?: field)?))?$""")
        private val negative = Regex("""\b(don't|dont|never|do not|avoid|instead of|except|unless|otherwise|without|not|stop tapping)\b""")

        fun local(value: String, previous: ShownIntent? = null): ShownIntent? {
            val raw = value.trim()
            val words = raw.lowercase().replace('’', '\'').trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ")
            val takeFirst = words.contains("first line")
            if (Regex("""\b(paste|put|enter|use|type)\b""").containsMatchIn(words) &&
                Regex("""\b(previous|earlier|from before|before|last text|selected text|first line|copied text)\b""").containsMatchIn(words) &&
                !negative.containsMatchIn(words)) return ShownIntent(ShownAction.PASTE, firstLine = takeFirst)
            literal.matchEntire(raw)?.let {
                val text = it.groupValues[1].trim().removeSurrounding("\"").removeSurrounding("“", "”")
                if (text.isBlank() || words.contains(" then ") || words.contains(" and send")) return null
                return ShownIntent(ShownAction.TYPE, value = text)
            }
            if (negative.containsMatchIn(words)) return null
            if (Regex("""^(read|copy|remember|take|use) (?:the |this |that )?(?:text|first line|note)\b""").containsMatchIn(words))
                return ShownIntent(ShownAction.READ, firstLine = takeFirst)
            if (Regex("""\b(disappears?|goes away|is gone)\b""").containsMatchIn(words)) {
                val destination = Regex("""(?i)\b(?:open|launch) (.+)$""").find(raw)?.groupValues?.get(1)?.trimEnd('.').orEmpty()
                if (tap.containsMatchIn(words) || destination.contains(" then ", true)) return null
                return ShownIntent(ShownAction.DISAPPEAR, TargetWatch(Mode.DISAPPEAR), destination)
            }
            val scroll = Regex("""\bscroll(?:ing)?(?: (up|down))? until\b""").find(words)
            if (scroll != null && !words.contains("every ") && !words.contains(" times"))
                return ShownIntent(ShownAction.FIND, value = scroll.groupValues[1].ifBlank { "down" })
            if (words.contains("missing") || words.contains(" and then ") || words.contains(" then ") ||
                words.contains("swipe") || words.contains("scroll") || words.contains("long press")) return null
            val prior = previous?.watch
            val times = limit.find(words)?.let { numberText(it.groupValues[1]).toIntOrNull() }
            if (prior?.continuous == true && !tap.containsMatchIn(words) && !first.containsMatchIn(words)) {
                val count = when (val parsed = RetryReply.parse(words)) {
                    is RetryReply.Count -> parsed.count
                    RetryReply.Unlimited -> 0
                    else -> times ?: words.toIntOrNull()
                }
                if (count != null && count >= 0) return previous.copy(watch = prior.copy(limit = count), askLimit = false)
            }
            if (first.containsMatchIn(words) || words in setOf("once", "actually once", "just the first time"))
                return ShownIntent(watch = TargetWatch(Mode.FIRST))
            if (!tap.containsMatchIn(words) && !repeated.containsMatchIn(words) &&
                !(previous?.action == ShownAction.TAP && interval.containsMatchIn(words))) return null
            val seconds = interval.find(words)?.let { numberText(it.groupValues[1]).toIntOrNull() }
            if (seconds != null) {
                if (seconds !in 1..86400) return null
                return ShownIntent(watch = TargetWatch(Mode.WHILE_VISIBLE, times ?: 0, seconds),
                    askLimit = times == null && !words.contains("until stopped") && !words.contains("until i stop"))
            }
            if (repeated.containsMatchIn(words)) return ShownIntent(watch = TargetWatch(Mode.EACH, times ?: 0))
            if (times != null && times != 1 || words.contains("every ") || words.contains("twice")) return null
            if (Regex("""\b(wait|until|shows up|appears|is visible|when|as soon as)\b""").containsMatchIn(words))
                return ShownIntent(watch = TargetWatch(Mode.FIRST))
            return ShownIntent()
        }

        fun suggestion(code: String?): ShownIntent? = when (code) {
            "TAP" -> ShownIntent()
            "WAIT_TAP" -> ShownIntent(watch = TargetWatch(Mode.FIRST))
            "EACH_APPEARANCE" -> ShownIntent(watch = TargetWatch(Mode.EACH))
            "READ_TEXT" -> ShownIntent(ShownAction.READ)
            else -> null
        }
    }
}

internal data class ShownTarget(val pkg: String, val stamp: WindowStamp,
    val control: RecorderControl? = null, val image: VisualTriggerNode? = null,
    val text: VisibleText? = null, val elementApproved: Boolean = false, val ocr: RecordedOcr? = null) {
    val name get() = ocr?.text ?: image?.let { "Selected image" } ?: text?.let { "Selected text" } ?: control?.selector?.title?.take(96).orEmpty()
}

internal data class PendingScreen(val target: ShownTarget, val intent: ShownIntent, val instruction: String)

/** Lives for one orb session across model switches. Never serialize window snapshots or raw replies. */
internal class ScreenLesson(
    val partial: String,
    val emptyFlow: Boolean,
    val currentApp: () -> String?,
    val setLimit: (FlowNode, Int) -> FlowNode,
    val append: (DemonstratedStep) -> FlowNode
) {
    var target: ShownTarget? = null
    var intent: ShownIntent? = null
    var instruction = ""
    var route: PendingScreen? = null
    var returning: PendingScreen? = null
    var sourceKey: String? = null
    var lastSourceKey: String? = null
    var lastStep: FlowNode? = null
    var test: Pair<FlowNode, WindowStamp>? = null
    var orbY = 0
    var modelQuestion: String? = null
    var routeQuestion = false
    var count = 0
    var endingWatch = false
    val closedPath get() = lastStep?.targetWatch?.untilStopped == true
    val askStart get() = emptyFlow && count == 0 && route == null

    fun forgetTarget() {
        target = null
        test = null
        routeQuestion = false
    }

    fun clearStep() {
        forgetTarget()
        endingWatch = false
        intent = null
        instruction = ""
        modelQuestion = null
    }

    fun save(step: DemonstratedStep, stamp: WindowStamp) {
        val stored = append(step)
        count++
        lastSourceKey = sourceKey
        if (stored is ScreenMLNode && stored.recordedTextSource != null) sourceKey = stored.outputContextKey
        lastStep = stored
        clearStep()
        if ((stored.isRecordedTap() && stored.targetWatch?.mode != Mode.DISAPPEAR) ||
            stored is InputNode && stored.inputSource is InputSource.Static) test = stored to stamp
    }

    fun makeStep(chosen: ShownTarget, request: ShownIntent, prepared: Boolean, after: LaunchAppNode?): DemonstratedStep {
        if (request.action == ShownAction.TAP || request.action == ShownAction.FIND) {
            chosen.control?.let { RecorderScope.check(instruction, listOf(it.selector.title)) }
            chosen.ocr?.let { RecorderScope.check(instruction, listOf(it.text)) }
        }
        val node = when (request.action) {
            ShownAction.READ -> ScreenMLNode(label = request.description, mode = ScreenMLMode.UI_ATTRIBUTE,
                recordedTextSource = requireNotNull(chosen.text).source,
                outputContextKey = "shown_" + UUID.randomUUID(), firstLineOnly = request.firstLine)
            ShownAction.PASTE, ShownAction.TYPE -> InputNode(label = if (request.firstLine) "Enter first line" else "Enter text",
                recordedField = requireNotNull(chosen.control).selector, firstLineOnly = request.firstLine,
                inputSource = if (request.action == ShownAction.PASTE)
                    InputSource.FromContext(checkNotNull(sourceKey) { "Show me the text to read first." })
                else InputSource.Static(request.value))
            else -> chosen.image?.copy(watch = request.watch, label = request.description) ?:
                chosen.ocr?.let { ScreenMLNode(label = request.description + " · OCR", mode = ScreenMLMode.OCR,
                    recordedOcr = it, watch = request.watch) } ?:
                ScreenMLNode(label = request.description + " · " + chosen.name.take(34), mode = ScreenMLMode.UI_ATTRIBUTE,
                    recordedSelector = requireNotNull(chosen.control).selector, watch = request.watch)
        }
        val branch = if (request.action == ShownAction.FIND) {
            val swipe = if (request.value == "down") "up" else "down"
            AssistedBranch(GestureNode(label = "Scroll " + request.value, gestureType = GestureType.SWIPE,
                recordedSwipe = RecordedSwipe(chosen.pkg, swipe)), recheck = true)
        } else null
        return DemonstratedStep(chosen.pkg, node, prepared, after, branch)
    }
}

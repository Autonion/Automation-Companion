package com.autonion.automationcompanion.features.flow_automation.recorder

import com.autonion.automationcompanion.features.flow_automation.engine.PlaybackBar
import com.autonion.automationcompanion.features.flow_automation.engine.playbackBar
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.FlowCaptureFrames
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
import com.autonion.automationcompanion.features.flow_automation.model.*
import kotlinx.coroutines.*
import com.autonion.automationcompanion.features.visual_trigger.service.AwaitGestureCompletion
import com.autonion.automationcompanion.features.visual_trigger.service.VisionActionExecutor

internal object RecordedTapRunner {
    internal class MissingTarget(val pkg: String, val stamp: WindowStamp, message: String) : IllegalStateException(message)

    suspend fun run(node: FlowNode, frames: FlowCaptureFrames? = null, expected: WindowStamp? = null,
                    afterMs: Long = 0L, chatAfterTap: RecordedMessage? = null,
                    context: FlowContext? = null, missKey: String? = null): NodeResult = withContext(Dispatchers.Main.immediate) {
        try {
            whenMissing(node.missingTargetCondition, expected, afterMs) { stamp, freshAfter ->
                performOnce(node, frames, stamp, freshAfter, chatAfterTap, context)
            }
            NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: MissingTarget) {
            missKey?.let { NodeResult.NoImageMatch(it) } ?: NodeResult.Failure(e.message.orEmpty())
        } catch (e: Exception) {
            NodeResult.Failure(e.message ?: "The target could not be verified.")
        }
    }

    private suspend fun <T> whenMissing(condition: MissingTargetCondition?, expected: WindowStamp?,
                                        afterMs: Long, checkTarget: suspend (WindowStamp?, Long) -> T): T {
        var stamp = expected
        var freshAfter = afterMs
        var attempts = 0
        while (true) {
            try {
                return checkTarget(stamp, freshAfter)
            } catch (missing: MissingTarget) {
                if (condition == null) throw missing
                if (attempts == condition.attempts) {
                    val unit = if (condition.action == MissingTargetAction.SWIPE_UP) {
                        if (attempts == 1) "swipe" else "swipes"
                    } else if (attempts == 1) "retry" else "retries"
                    error("${missing.message} Stopped after $attempts $unit.")
                }
                stamp = missing.stamp
                RecorderWindow.verify(missing.pkg, missing.stamp)
                currentCoroutineContext().ensureActive()
                if (condition.action == MissingTargetAction.SWIPE_UP) swipeUp(missing.pkg, missing.stamp)
                attempts++
                delay(1000)
                freshAfter = android.os.SystemClock.uptimeMillis()
            }
        }
    }

    /** Only discovery is retried. Input, submission and other effects run after this returns. */
    suspend fun <T> findTarget(pkg: String, condition: MissingTargetCondition?, readText: Boolean = false,
                               matches: (RecorderSnapshot) -> List<T>): Pair<RecorderSnapshot, T> =
        withContext(Dispatchers.Main.immediate) {
            whenMissing(condition, null, 0L) { stamp, _ ->
                val scan = RecorderWindow.scan(pkg, stamp, readText = readText)
                val hits = matches(scan)
                if (hits.isEmpty()) throw MissingTarget(pkg, scan.stamp, "The recorded element is missing.")
                check(hits.size == 1) { "More than one element matches." }
                scan to hits.single()
            }
        }

    private suspend fun performOnce(node: FlowNode, frames: FlowCaptureFrames?, expected: WindowStamp?,
                                    afterMs: Long, chatAfterTap: RecordedMessage?, context: FlowContext?) {
        when (node) {
            is GestureNode -> {
                node.recordedBackPackage?.let { pkg ->
                    val stamp = RecorderWindow.scan(pkg, expected).stamp
                    RecorderWindow.verify(pkg, stamp)
                    currentCoroutineContext().ensureActive()
                    check(AccessibilityRouter.getService()?.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) == true) { "Android declined Back." }
                    return
                }
                val swipe = requireNotNull(node.recordedSwipe)
                if (swipe.untilEnd) return scrollToEnd(swipe.packageName, expected)
                val stamp = RecorderWindow.scan(swipe.packageName, expected).stamp
                swipe(swipe.packageName, stamp, swipe.direction)
            }
            is ScreenMLNode -> {
                node.recordedOcr?.let { target ->
                    val stamp = RecorderWindow.scan(target.packageName, expected).stamp
                    val provider = checkNotNull(frames) { "Share the screen to find the selected text." }
                    // Live Updates may compact Stop while the first frame arrives.
                    // Only a pre-tap mismatch of our own Stop window can restart the
                    // two reads. Keep the original app stamp and discard both frames.
                    val found = try {
                        TraceOcr.observe(target, provider, stamp, WatchCheck.TAP) {}
                    } catch (_: StopPlacementChanged) {
                        delay(150)
                        RecorderWindow.verify(target.packageName, stamp)
                        TraceOcr.observe(target, provider, stamp, WatchCheck.TAP) {}
                    }
                    if (!found) {
                        throw MissingTarget(target.packageName, stamp, "The selected text is missing.")
                    }
                    return
                }
                val selector = requireNotNull(node.recordedSelector)
                check(selector.identifiable) { "Choose a control with a stable label or ID." }
                val searchToOpen = context?.graph?.searchFieldAfter(node) ?: node.reopenSearch
                searchToOpen?.let { search ->
                    require(search.field.packageName == selector.packageName)
                    val fallback = context?.graph?.fallbackForReplay(node)
                    val openedWindow = reopenSearch(selector, search, expected, fallback, node.recordedSearchOpener)
                    if (fallback != null && openedWindow != null) context.rememberOpenedFallback(fallback, openedWindow)
                    return
                }
                val message = node.recordedMessage
                val destination = chatAfterTap?.takeIf { expected == null && message == null && !it.send &&
                    it.field.packageName == selector.packageName && it.title.label == selector.chatRowName }
                var scan = RecorderWindow.scan(selector.packageName, expected, (message ?: destination)?.title?.label)
                val searchControl = node.recordedSearchQuery != null ||
                    selector.title.equals("Search", ignoreCase = true)
                fun stillLoading() = if (node.recordedSearchQuery != null) scan.searchFields(selector).isEmpty()
                    else scan.matchingControls(selector).isEmpty()
                if ((node.recordedSearchResult || searchControl) && node.ifMissing == null && expected == null) {
                    val deadline = android.os.SystemClock.elapsedRealtime() + 6000L
                    while (stillLoading() && android.os.SystemClock.elapsedRealtime() < deadline) {
                        delay(400)
                        scan = RecorderWindow.scan(selector.packageName)
                    }
                }
                if (node.recordedSearchQuery != null) {
                    check(message == null) { "The recorded step has conflicting actions." }
                    if (scan.searchFields(selector).isEmpty()) throw MissingTarget(selector.packageName, scan.stamp, "The search field is missing.")
                    submitSearch(scan, selector, node.recordedSearchQuery)
                } else if (message != null && !message.send) {
                    check(selector == message.field) { "The recorded text entry field is inconsistent." }
                    check(scan.titles.count { it == message.title } == 1) { "The recorded chat title is missing or ambiguous." }
                    if (scan.matchingFields(selector).isEmpty()) throw MissingTarget(selector.packageName, scan.stamp, "The message field is missing.")
                    enterText(scan, message)
                    android.util.Log.d("RecorderGuide", "Verified approved text in the selected chat")
                } else {
                    if (message != null) check(RecordedEditor.draft(scan, message) == MessageDraft.APPROVED) {
                        "The selected chat does not contain the approved draft."
                    }
                    // A clickable conversation header can carry exactly the same name and role
                    // as the list row. Tapping it would leave the chat for its profile.
                    if (destination != null && scan.titles.count { it == destination.title } == 1 &&
                        scan.field(destination.field) != null) {
                        android.util.Log.d("RecorderGuide", "Verified that the recorded conversation is already open")
                        return
                    }
                    val matches = scan.matchingControls(selector)
                    if (expected == null && message == null && !node.recordedSearchResult &&
                        selector.isActiveTab(scan.selectedItems)) {
                        check(matches.none { it.selector.resourceId == selector.resourceId }) { "More than one tab matches." }
                        RecorderWindow.verify(selector.packageName, scan.stamp)
                        android.util.Log.d("RecorderGuide", "Verified that the recorded navigation tab is already selected")
                        return
                    }
                    if (matches.isEmpty()) throw MissingTarget(selector.packageName, scan.stamp,
                        if (selector.chatRowName != null) "The recorded chat row is missing. Open the list where you selected the chat and run again."
                        else "The recorded control is missing.")
                    check(matches.size == 1) { "More than one control matches." }
                    if (node.recordedSearchResult) check(!selector.isSearchChrome() && !matches.single().isTextField) {
                        "This is a search control. Select a result from the results list."
                    }
                    RecorderWindow.verify(selector.packageName, scan.stamp)
                    currentCoroutineContext().ensureActive()
                    check(matches.single().node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "The control declined the tap." }
                    if (node.recordedSearchResult) awaitOpenedResult(selector.packageName, selector)
                }
            }
            is VisualTriggerNode -> imageTap(node, checkNotNull(frames) { "Screen sharing is required." }, expected, afterMs)
            else -> error("Choose a recorded tap.")
        }
    }

    /** Observation only. Once a tap is accepted, uncertainty must never retry that tap
     * or route to a fallback meant for a missing target. */
    internal suspend fun awaitOpenedResult(pkg: String, selected: RecordedSelector?,
                                           previous: Set<RecordedSelector> = emptySet()) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 6_000L
        var stable = false
        do {
            delay(350)
            val scan = try { RecorderWindow.scan(pkg, readText = true) }
            catch (_: RecorderWindowChanged) { stable = false; continue }
            val opened = scan.fields.none { it.node.isFocused } &&
                if (selected != null) scan.matchingControls(selected).isEmpty() &&
                    selected.resultTitleVisible(scan.texts.map { it.text })
                else {
                    val controls = scan.controls.map { it.selector }.toSet()
                    // A manual crop may have no accessible title. Require a transition
                    // away from the results screen before reporting a successful tap.
                    scan.texts.isNotEmpty() && previous.isNotEmpty() &&
                        controls.intersect(previous).size * 2 < previous.size &&
                        controls.none { it.description.equals("Edit search", true) }
                }
            if (opened && stable) return
            stable = opened
        } while (android.os.SystemClock.elapsedRealtime() < deadline)
        error("The tap was accepted, but I couldn’t verify the selected result opened. Check the result and record it again.")
    }

    /** On a results page the search affordance may display the last submitted query.
     * Prefer the recorded opener. A matching query in a search control or toolbar can also reopen it. */
    private suspend fun reopenSearch(opener: RecordedSelector, search: RecordedSearchField, expected: WindowStamp?,
                                     fallback: SearchFallback?, approvedOpener: Boolean): Int? {
        val pkg = opener.packageName
        val previousResults = fallback?.let { search.copy(previousQuery = it.query) }
        val deadline = android.os.SystemClock.elapsedRealtime() + 4_000L
        while (true) {
            val scan = RecorderWindow.scan(pkg, expected)
            val fields = scan.searchFields(search.field)
            check(fields.size <= 1) { "More than one search field matches." }
            if (fields.isNotEmpty()) return null
            val buttons = scan.controls.filterNot { it.isTextField }
            val recorded = if (opener == search.field) emptyList() else scan.matchingControls(opener).filterNot { it.isTextField }
            val controls = recorded.ifEmpty {
                buttons.filter { search.matchesQueryBar(it.selector) || previousResults?.matchesQueryBar(it.selector) == true }
            }
            val matches = controls.ifEmpty {
                if (opener != search.field && !approvedOpener) emptyList() else {
                    val options = buttons.mapIndexed { i, button ->
                        val s = button.selector
                        ControlOption(i, s.title, s.role, "", s.parentId.orEmpty(), s.resourceId.orEmpty())
                    }
                    NavigationControls("Search").exact(options).map { buttons[it.id] }.ifEmpty {
                        buttons.filter { it.selector.hasSearchActionId() }
                    }
                }
            }
            check(matches.size <= 1) { "More than one search control matches. Open the recorded field or select its opening tap in Flow Builder." }
            matches.singleOrNull()?.let {
                RecorderWindow.verify(pkg, scan.stamp)
                currentCoroutineContext().ensureActive()
                check(it.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "The search control declined the tap." }
                // After Android accepts the tap, only observe. A missing-target branch must never repeat this tap.
                val opened = try {
                    awaitSearchField(search.field, null, 6_000L)
                } catch (_: MissingTarget) {
                    error("Tapped Search, but the recorded field did not appear. Check which field opens on this screen.")
                }
                // Only a click on that exact result bar can authorize one replacement in the
                // corresponding editor. Never use this path for an already open draft.
                return if (previousResults?.matchesQueryBar(it.selector) == true) opened.stamp.id else null
            }
            if (android.os.SystemClock.elapsedRealtime() >= deadline) throw MissingTarget(pkg, scan.stamp, "Could not find the recorded search field or its Search button in this app. Record the tap that opens search from this screen.")
            delay(200)
        }
    }

    internal suspend fun awaitSearchField(selector: RecordedSelector, condition: MissingTargetCondition?,
                                          waitMs: Long): RecorderSnapshot = withContext(Dispatchers.Main.immediate) {
        whenMissing(condition, null, 0L) { stamp, _ ->
            val deadline = android.os.SystemClock.elapsedRealtime() + waitMs
            var scan = RecorderWindow.scan(selector.packageName, stamp)
            while (scan.searchFields(selector).isEmpty() && android.os.SystemClock.elapsedRealtime() < deadline) {
                delay(200)
                scan = RecorderWindow.scan(selector.packageName, stamp)
            }
            val fields = scan.searchFields(selector)
            if (fields.isEmpty()) throw MissingTarget(selector.packageName, scan.stamp,
                "The recorded search field did not appear. Check the step that opens search in this app.")
            check(fields.size == 1) { "More than one editable field matches the recorded search field." }
            scan
        }
    }

    internal suspend fun submitSearch(initial: RecorderSnapshot, target: RecordedSelector, query: String, previousQuery: String? = null) {
        require(query.isNotBlank() && query.length <= 200) { "Review the recorded search query." }
        val pkg = target.packageName
        suspend fun refresh(): RecorderSnapshot {
            delay(180)
            return RecorderWindow.scan(pkg).also {
                check(it.stamp.id == initial.stamp.id) { "The search window changed." }
            }
        }
        fun field(scan: RecorderSnapshot) = checkNotNull(scan.searchFields(target).singleOrNull()) { "The recorded search field is missing or ambiguous." }
        var scan = initial
        if (!field(scan).node.isFocused) {
            field(scan).node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            scan = refresh()
        }
        val input = field(scan)
        check(input.node.isFocused) { "Focus the recorded search field and retry." }
        val draft = input.draft
        check(draft.isEmpty() || draft == query || draft == previousQuery) { "The search field already contains a different query. Review it before retrying." }
        if (draft != query) {
            RecorderWindow.verify(pkg, scan.stamp)
            currentCoroutineContext().ensureActive()
            val arguments = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
            }
            check(input.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) { "The search field declined text entry." }
            scan = refresh()
        }
        val typed = field(scan)
        check(typed.node.isFocused && typed.draft == query) { "The search field did not show the approved query." }
        RecorderWindow.verify(pkg, scan.stamp)
        val submit = AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
        currentCoroutineContext().ensureActive()
        check(typed.node.actionList.any { it.id == submit } && typed.node.performAction(submit)) {
            "The query is entered. This field did not accept the keyboard Search action."
        }
    }

    private suspend fun enterText(initial: RecorderSnapshot, message: RecordedMessage) {
        val pkg = message.field.packageName
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message.text)
        }
        suspend fun readBack(): RecorderSnapshot {
            delay(180)
            return RecorderWindow.scan(pkg, chatTitle = message.title.label).also {
                check(it.stamp.id == initial.stamp.id) { "The chat window changed during text entry." }
            }
        }
        var scan = initial
        var requestedFocus = false
        var openedKeyboard = false
        var refreshed = 0
        var writes = 0
        while (true) {
            val field = scan.messageField(message)
            val draft = try {
                RecordedEditor.draft(scan, message).also { RecorderWindow.verify(pkg, scan.stamp) }
            } catch (changed: RecorderWindowChanged) {
                // The keyboard can resize the chat while Android binds the editor. Recheck the
                // same window, title and field before any write. Keep the original write count.
                if (++refreshed > 2) throw changed
                scan = readBack()
                continue
            }
            currentCoroutineContext().ensureActive()
            when (draft) {
                MessageDraft.APPROVED -> return
                MessageDraft.DIFFERENT -> error("This chat has a different unsent draft. Review it before retrying.")
                MessageDraft.UNAVAILABLE -> {
                    if (!field.node.isFocused && !requestedFocus) {
                        requestedFocus = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    } else {
                        check(!openedKeyboard && field.node.isClickable) { "Android couldn’t verify this message box. Open its keyboard and retry." }
                        openedKeyboard = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
                MessageDraft.EMPTY -> {
                    check(writes < 2) { "I couldn’t verify the approved text in the selected chat’s message field." }
                    if (writes == 1 && !field.node.isFocused && !requestedFocus) {
                        requestedFocus = true
                        field.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    } else {
                        writes++
                        field.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        android.util.Log.d("RecorderGuide", "Requested text entry in the verified empty editor")
                    }
                }
            }
            scan = readBack()
        }
    }

    suspend fun appFrame(frames: FlowCaptureFrames, pkg: String, stamp: WindowStamp,
                         area: Rect, afterMs: Long, bar: PlaybackBar? = null): Bitmap {
        // A new projection can briefly produce a blank buffer on older Android.
        // Only retry the read in the same approved window. Never classify a blank
        // frame as a missing image or run a recovery gesture for it.
        var since = afterMs
        repeat(2) {
            try { return verifiedFrame(frames, pkg, stamp, area, since, bar) }
            catch (_: DisplayFrameGuard.Unreadable) {
                RecorderWindow.verify(pkg, stamp)
                check(frames.isActive()) { "Screen sharing stopped." }
                delay(150)
                since = android.os.SystemClock.uptimeMillis()
            }
        }
        return verifiedFrame(frames, pkg, stamp, area, since, bar)
    }

    private suspend fun verifiedFrame(frames: FlowCaptureFrames, pkg: String, stamp: WindowStamp,
                                      area: Rect, afterMs: Long, bar: PlaybackBar?): Bitmap {
        check(RecorderWindow.imageBounds(pkg, stamp, bar).contains(area)) { "The recorded search area is covered." }
        val behindStop = bar != null && Rect.intersects(bar.bounds, area)
        val display = AssistedRecording.displayCapture
        val frame = withContext(Dispatchers.Default) {
            withTimeoutOrNull(3500L) {
                var projected: Bitmap? = null
                while (true) {
                    // A stationary display can stop producing frames after the first buffer.
                    // Re-arm the capture within the original deadline if that buffer is stale
                    // or never arrives. A missing frame cannot establish a missing target.
                    frames.requestFreshFrame()
                    val fresh = frames.withLatestFrame(timeoutMs = 500L) { frame ->
                        if (frame.width == stamp.width && frame.height == stamp.height && frame.observedAtMs >= afterMs) {
                            if (!behindStop || display) projected = frame.toBitmap()
                            true
                        } else false
                    }
                    if (fresh == true) break
                    RecorderWindow.verify(pkg, stamp)
                    delay(50)
                }
                // Still require a fresh, full-size shared frame. When Stop overlaps,
                // sample the same approved app window alone, so controls neither
                // hide a second match nor become a target themselves.
                val full = projected ?: run {
                    currentCoroutineContext().ensureActive()
                    check(frames.isActive()) { "Screen sharing stopped." }
                    RecorderWindow.windowBitmap(pkg, stamp)
                }
                var crop: Bitmap? = null
                try {
                    if (display) {
                        val bounds = RecorderWindow.imageBounds(pkg, stamp, bar)
                        if (!bounds.contains(area)) throw RecorderWindowChanged()
                        val visible = android.graphics.Region(bounds)
                        if (bar != null) visible.op(bar.bounds, android.graphics.Region.Op.DIFFERENCE)
                        DisplayFrameGuard.checkReadable(full, visible)
                        if (behindStop) revealBehindStop(frames, pkg, stamp, area, requireNotNull(bar), full)
                    }
                    crop = Bitmap.createBitmap(full, area.left, area.top, area.width(), area.height())
                    crop
                } finally {
                    if (crop !== full) full.recycle()
                }
            }
        }
        if (frame == null) RecorderWindow.verify(pkg, stamp)
        checkNotNull(frame) { "No current full-display frame. Check screen sharing and try again." }
        try {
            currentCoroutineContext().ensureActive()
            check(frames.isActive()) { "Screen sharing stopped." }
            if (!RecorderWindow.imageBounds(pkg, stamp, bar).contains(area)) throw RecorderWindowChanged()
            return frame
        } catch (e: Exception) {
            frame.recycle()
            throw e
        }
    }

    /** Display capture includes Stop on API 30–33. Keep it touchable and move it to
     * expose the covered strip. Only use fresh pixels from the same approved app. */
    private suspend fun revealBehindStop(frames: FlowCaptureFrames, pkg: String, stamp: WindowStamp,
                                         area: Rect, bar: PlaybackBar, full: Bitmap) {
        val old = Rect(bar.bounds)
        bar.expose(old)
        check(!Rect.intersects(old, bar.bounds)) { "Move Stop away from the search area." }
        val afterMove = android.os.SystemClock.uptimeMillis()
        while (true) {
            if (!RecorderWindow.imageBounds(pkg, stamp, bar).contains(area)) throw RecorderWindowChanged()
            check(frames.isActive()) { "Screen sharing stopped." }
            frames.requestFreshFrame()
            val done = frames.withLatestFrame(500L) { frame ->
                if (frame.observedAtMs <= afterMove || frame.width != stamp.width || frame.height != stamp.height)
                    return@withLatestFrame false
                val fresh = frame.toBitmap()
                try {
                    val visible = android.graphics.Region(RecorderWindow.imageBounds(pkg, stamp, bar))
                    visible.op(bar.bounds, android.graphics.Region.Op.DIFFERENCE)
                    DisplayFrameGuard.checkReadable(fresh, visible)
                    android.graphics.Canvas(full).drawBitmap(fresh, old, old, null)
                    true
                } finally { fresh.recycle() }
            }
            if (done == true) return
            delay(32)
        }
    }

    /** Keep native editor and match coordinates display-relative, masking pixels outside the approved app. */
    suspend fun displayFrame(frames: FlowCaptureFrames, pkg: String, stamp: WindowStamp, area: Rect, afterMs: Long,
                             bar: PlaybackBar? = null): Bitmap {
        val frame = appFrame(frames, pkg, stamp, area, afterMs, bar)
        return try {
            Bitmap.createBitmap(stamp.width, stamp.height, Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).drawBitmap(frame, area.left.toFloat(), area.top.toFloat(), null)
            }
        } finally { frame.recycle() }
    }

    private fun findOrigin(frame: Bitmap, template: Bitmap): Int? {
        fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
        return ExactCropMatcher.findUniqueOrigin(pixels(frame), frame.width, frame.height,
            pixels(template), template.width, template.height)
    }

    private suspend fun imageTap(node: VisualTriggerNode, frames: FlowCaptureFrames, expected: WindowStamp?, afterMs: Long) {
        val bar = playbackBar()
        val image = requireNotNull(node.recordedImage)
        val stamp = RecorderWindow.scan(image.packageName, expected).stamp
        check(stamp.width == image.displayWidth && stamp.height == image.displayHeight) { "Display size changed. Re-record this crop." }
        val area = Rect(node.searchRegionX, node.searchRegionY, node.searchRegionX + node.searchRegionWidth,
            node.searchRegionY + node.searchRegionHeight)
        check(!area.isEmpty) { "The saved search area is invalid." }
        val frame = appFrame(frames, image.packageName, stamp, area,
            maxOf(afterMs, AccessibilityRouter.lastWindowChangeMs, android.os.SystemClock.uptimeMillis()), bar)
        val center = try {
            withContext(Dispatchers.Default) {
                val template = checkNotNull(BitmapFactory.decodeFile(node.templateImagePath)) { "The saved crop is missing." }
                try {
                    val offset = findOrigin(frame, template) ?: throw MissingTarget(image.packageName, stamp, "The recorded image is missing.")
                    Pair(area.left + offset % frame.width + template.width / 2f,
                        area.top + offset / frame.width + template.height / 2f)
                } finally { template.recycle() }
            }
        } finally { frame.recycle() }
        bar?.avoid(listOf(android.graphics.PointF(center.first, center.second)))
        check(RecorderWindow.imageBounds(image.packageName, stamp, bar).contains(area)) { "The target window changed." }
        currentCoroutineContext().ensureActive()
        val path = Path().apply { moveTo(center.first, center.second) }
        dispatch(path, 50L, "The tap was interrupted.")
    }

    private suspend fun scrollToEnd(pkg: String, expected: WindowStamp?) {
        var scan = RecorderWindow.scan(pkg, expected)
        val window = scan.stamp.id
        val deadline = android.os.SystemClock.elapsedRealtime() + 115_000L
        while (true) {
            check(android.os.SystemClock.elapsedRealtime() < deadline) { "The app did not report the end of the page." }
            val area = checkNotNull(scan.scrollAreas.singleOrNull()) { "Choose a screen with one scrollable area." }
            val actions = area.actionList.map { it.id }
            if (AccessibilityNodeInfo.ACTION_SCROLL_FORWARD !in actions) {
                check(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD in actions) { "The app did not expose a scroll position." }
                return
            }
            RecorderWindow.verify(pkg, scan.stamp)
            currentCoroutineContext().ensureActive()
            check(area.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) { "The app declined the scroll." }
            delay(900)
            scan = RecorderWindow.scan(pkg)
            check(scan.stamp.id == window) { "The page changed while scrolling." }
        }
    }

    private suspend fun swipeUp(pkg: String, stamp: WindowStamp) {
        swipe(pkg, stamp, "up")
    }

    private suspend fun swipe(pkg: String, stamp: WindowStamp, direction: String) {
        val bar = playbackBar()
        val area = RecorderWindow.imageBounds(pkg, stamp, bar)
        val dx = when (direction) { "right" -> 0.24f; "left" -> -0.24f; else -> 0f } * area.width()
        val dy = when (direction) { "down" -> 0.24f; "up" -> -0.24f; else -> 0f } * area.height()
        require(dx != 0f || dy != 0f) { "Unknown swipe direction." }
        bar?.avoid(listOf(android.graphics.PointF(area.exactCenterX() - dx, area.exactCenterY() - dy),
            android.graphics.PointF(area.exactCenterX() + dx, area.exactCenterY() + dy)))
        if (bar != null && area != RecorderWindow.imageBounds(pkg, stamp, bar)) throw RecorderWindowChanged()
        val path = Path().apply {
            moveTo(area.exactCenterX() - dx, area.exactCenterY() - dy)
            lineTo(area.exactCenterX() + dx, area.exactCenterY() + dy)
        }
        dispatch(path, 350L, "The swipe was interrupted.")
    }

    internal suspend fun tapText(x: Float, y: Float) {
        dispatch(Path().apply { moveTo(x, y) }, 50L, "The tap on the selected text was interrupted.")
    }

    private suspend fun dispatch(path: Path, duration: Long, failure: String) {
        currentCoroutineContext().ensureActive()
        val completed = withContext(AwaitGestureCompletion) { VisionActionExecutor.dispatchPath(path, duration) }
        check(completed) { failure }
    }
}

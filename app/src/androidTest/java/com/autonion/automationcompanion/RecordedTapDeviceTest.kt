package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.Intent
import com.autonion.automationcompanion.features.flow_automation.engine.FlowCaptureFrames
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
import com.autonion.automationcompanion.features.flow_automation.engine.executors.VisualTriggerNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.executors.imageWaitFor
import com.autonion.automationcompanion.features.visual_trigger.core.VisionFrame
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import com.autonion.automationcompanion.features.visual_trigger.models.VisionRegion
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.features.flow_automation.engine.PlaybackArea
import com.autonion.automationcompanion.features.flow_automation.engine.playbackBar
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.FlowGraphTraversal
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.engine.executors.ScreenMLNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecordedTapDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val target = inst.targetContext
    private val pkg = inst.context.packageName
    private val automation by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).apply {
        serviceInfo = serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
    } }
    private val fixtureRoot get() = automation.windows.firstOrNull { it.isFocused && it.root?.packageName == pkg }?.root

    private fun open(count: Int = 1, secure: Boolean = false, revealAfterSwipes: Int? = null) {
        val previousWindow = fixtureRoot?.windowId
        target.startActivity(Intent().setClassName(pkg, RecorderFixtureActivity::class.java.name)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("count", count).putExtra("secure", secure).apply {
                if (revealAfterSwipes != null) putExtra("revealAfterSwipes", revealAfterSwipes)
            })
        await { fixtureRoot?.let { it.windowId != previousWindow } == true && taps(0) }
        // The fixture tree can appear before Android delivers the final window event
        // for its launch animation. A pre-transition snapshot must be rejected.
        automation.waitForIdle(750, 6000)
        await { SystemClock.uptimeMillis() - AccessibilityRouter.lastWindowChangeMs >= 750 && taps(0) }
    }

    private fun await(timeoutMs: Long = 6000L, condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        fail("Fixture did not reach expected state: ${automation.windows.map { it.title }}")
    }

    private fun taps(value: Int) = fixtureRoot?.findAccessibilityNodeInfosByText("Taps $value")?.isNotEmpty() == true

    @Test fun collapsedEdgeHandlesAreExcludedFromTheImageAndTapArea() {
        val app = Rect(0, 140, 1264, 2780)
        assertTrue(RecorderWindow.trimSideHandle(app, Rect(1236, 279, 1264, 547), 1264))
        assertEquals(Rect(0, 140, 1236, 2780), app)
        assertTrue(RecorderWindow.trimSideHandle(app, Rect(0, 340, 28, 620), 1264))
        assertFalse(RecorderWindow.trimSideHandle(app, Rect(450, 300, 478, 620), 1264))
        assertFalse(RecorderWindow.trimSideHandle(app, Rect(720, 140, 1264, 2000), 1264))
        assertEquals(Rect(28, 140, 1236, 2780), app)
    }

    @Test fun missingTargetConditionRechecksOnlyUntilTheFirstMatchOrLimit() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        fun swipes(value: Int) = fixtureRoot?.findAccessibilityNodeInfosByText("Swipes $value")?.isNotEmpty() == true
        open(revealAfterSwipes = 0)
        val selector = RecorderWindow.scan(pkg).controls.single { it.selector.text.equals("Bookmarks", true) }.selector
        val node = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector,
            ifMissing = MissingTargetCondition(MissingTargetAction.SWIPE_UP, 3))
        val executor = ScreenMLNodeExecutor(target)
        suspend fun run(step: ScreenMLNode = node) = executor.execute(step, FlowContext())

        assertEquals(NodeResult.Success, run())
        await { taps(1) && swipes(0) }
        open(revealAfterSwipes = 2)
        assertEquals(NodeResult.Success, run())
        await { taps(1) && swipes(2) }
        open(revealAfterSwipes = 3)
        val capped = run(node.copy(ifMissing = MissingTargetCondition(MissingTargetAction.SWIPE_UP, 2)))
        assertTrue(capped.toString(), capped is NodeResult.Failure && capped.reason.contains("Stopped after 2 swipes"))
        assertTrue(taps(0) && swipes(2))
        val waitOnly = run(node.copy(ifMissing = MissingTargetCondition(MissingTargetAction.WAIT, 1)))
        assertTrue(waitOnly.toString(), waitOnly is NodeResult.Failure && waitOnly.reason.contains("Stopped after 1 retry"))
        assertTrue(taps(0) && swipes(2))
    }

    @Test fun manualImageTapRechecksMovedTargetAndReportsInterruptedDispatch() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open()
        val bounds = RecorderWindow.scan(pkg).controls.single { it.selector.title.equals("Bookmarks", true) }.bounds
        // Simulate a scrolling target's first position. The stable frame places it
        // on the real fixture button, so a stale tap cannot satisfy the counter.
        val file = File.createTempFile("tap-template", ".png", target.cacheDir)
        val template = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64)
            template.setPixel(x, y, android.graphics.Color.rgb(x * 4, y * 4, (x xor y) * 4))
        val left = bounds.centerX() - 32
        val top = bounds.centerY() - 32
        val w = left + 96
        val h = top + 360
        var captures = 0
        val frames = object : FlowCaptureFrames {
            override suspend fun captureFrame(timeoutMs: Long): Bitmap {
                val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                result.eraseColor(android.graphics.Color.WHITE)
                val y = if (captures++ == 0) top + 210 else top
                android.graphics.Canvas(result).drawBitmap(template, null, android.graphics.Rect(left, y, left + 64, y + 64), null)
                return result
            }
            override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? = null
        }
        try {
            file.outputStream().use { template.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val region = VisionRegion(1, left, top, 64, 64, file.path, color = 0,
                searchX = 0, searchY = 0, searchWidth = w, searchHeight = h)
            val preset = VisionPreset(name = "Moving list", regions = listOf(region))
            val node = VisualTriggerNode(visionPresetJson = kotlinx.serialization.json.Json.encodeToString(preset))
            val executor = VisualTriggerNodeExecutor(frames)
            assertEquals(NodeResult.Success, executor.execute(node, FlowContext()))
            await { taps(1) }
            withRecorderServiceDisabled(automation) {
                await { !AccessibilityRouter.isServiceConnected() }
                val result = runBlocking { executor.execute(node, FlowContext()) }
                assertTrue(result.toString(), result is NodeResult.Failure && !result.allowRecovery)
                assertTrue(taps(1))
            }
        } finally { file.delete(); template.recycle() }
    }

    @Test fun assistedCaptureRequestsANewBufferAfterSilenceAndAStaleFrame() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open()
        val stamp = RecorderWindow.scan(pkg).stamp
        val area = RecorderWindow.imageBounds(pkg, stamp)
        val reader = android.media.ImageReader.newInstance(stamp.width, stamp.height, android.graphics.PixelFormat.RGBA_8888, 2)
        var requests = 0
        val frames = object : FlowCaptureFrames {
            override fun requestFreshFrame() { requests++ }
            override suspend fun captureFrame(timeoutMs: Long): Bitmap? = error("Expected an app-bound frame")
            override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? {
                if (requests == 1) return null
                val stale = requests == 2
                val canvas = reader.surface.lockCanvas(null)
                canvas.drawColor(if (stale) android.graphics.Color.RED else android.graphics.Color.GREEN)
                reader.surface.unlockCanvasAndPost(canvas)
                val image = requireNotNull(reader.acquireNextImage())
                val acquired = if (stale) 0L else SystemClock.uptimeMillis()
                return VisionFrame(image, acquired, requests, image::close).use(block)
            }
        }
        try {
            val frame = RecordedTapRunner.appFrame(frames, pkg, stamp, area, SystemClock.uptimeMillis())
            try {
                assertEquals(3, requests)
                assertEquals(android.graphics.Color.GREEN, frame.getPixel(0, 0))
            } finally { frame.recycle() }
            assertTrue(taps(0))
        } finally { reader.close() }
    }

    @Test fun assistedImageReacquiresAChangedWindowOnlyBeforeDispatch() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open()
        val scan = RecorderWindow.scan(pkg)
        val bounds = scan.controls.single { it.selector.title.equals("Bookmarks", true) }.bounds
        val rect = android.graphics.Rect(0, 0, 48, 48).apply { offset(bounds.centerX() - 24, bounds.centerY() - 24) }
        val file = File.createTempFile("results-image", ".png", target.cacheDir)
        val template = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        for (y in 0 until 48) for (x in 0 until 48) template.setPixel(x, y, android.graphics.Color.rgb(x * 5, y * 5, (x xor y) * 4))
        val reader = android.media.ImageReader.newInstance(scan.stamp.width, scan.stamp.height, android.graphics.PixelFormat.RGBA_8888, 2)
        var observations = 0
        var afterFirstAction = false
        var transitioned = false
        val frames = object : FlowCaptureFrames {
            override suspend fun captureFrame(timeoutMs: Long): Bitmap? = error("Expected an app-bound frame")
            override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? {
                observations++
                // Settling can require several frames. In the sequential case, signal a
                // window change only once the fixture has received the first action.
                val ready = if (afterFirstAction) {
                    automation.clearCache()
                    taps(2)
                } else observations == 2
                if (!transitioned && ready) withContext(Dispatchers.Main) {
                    transitioned = true
                    val transition = android.view.accessibility.AccessibilityEvent.obtain(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                    transition.packageName = pkg
                    AccessibilityRouter.onEvent(requireNotNull(AccessibilityRouter.getService()), transition)
                    transition.recycle()
                }
                val canvas = reader.surface.lockCanvas(null)
                canvas.drawColor(android.graphics.Color.BLACK)
                canvas.drawBitmap(template, null, rect, null)
                reader.surface.unlockCanvasAndPost(canvas)
                val image = requireNotNull(reader.acquireNextImage())
                return VisionFrame(image, SystemClock.uptimeMillis(), 0, image::close).use(block)
            }
        }
        try {
            file.outputStream().use { template.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val region = VisionRegion(1, rect.left, rect.top, rect.width(), rect.height(), file.path, color = 0)
            val preset = VisionPreset(name = "Result", regions = listOf(region))
            val node = VisualTriggerNode(assistedPackage = pkg, visionPresetJson = kotlinx.serialization.json.Json.encodeToString(preset))
            val executor = VisualTriggerNodeExecutor(frames)
            // Between appearances one verified frame must return immediately,
            // even if the next frame would change under us during settling.
            assertTrue(executor.observeImage(node, scan.stamp, WatchCheck.PRESENCE) {
                error("Presence checks must never send gestures")
            })
            assertEquals(1, observations)
            assertTrue(taps(0))
            observations = 0
            val result = executor.execute(node, FlowContext())
            assertEquals(result.toString(), NodeResult.Success, result)
            assertTrue(transitioned)
            await { taps(1) }
            afterFirstAction = true
            transitioned = false
            val sequential = preset.copy(regions = listOf(region, region.copy(id = 2)),
                executionMode = com.autonion.automationcompanion.features.visual_trigger.models.ExecutionMode.MANDATORY_SEQUENTIAL)
            val stopped = executor.execute(node.copy(visionPresetJson = kotlinx.serialization.json.Json.encodeToString(sequential)), FlowContext())
            assertTrue(transitioned)
            assertTrue(stopped.toString(), stopped is NodeResult.Failure && !stopped.allowRecovery)
            await { taps(2) }
        } finally { reader.close(); template.recycle(); file.delete() }
    }

    @Test fun youtubeReopensAndSubmitsTheAlternativeQuery() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && Build.MODEL.contains("sdk", true) &&
            InstrumentationRegistry.getArguments().getString("youtube") == "true")
        awaitRecorderTestService(automation)
        val youtube = "com.google.android.youtube"
        target.startActivity(requireNotNull(target.packageManager.getLaunchIntentForPackage(youtube))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        await(15000L) {
            automation.windows.firstOrNull { it.isFocused }?.root?.let { root ->
                root.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_deny_button")
                    .firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                root.packageName == youtube
            } == true
        }
        RecorderWindow.awaitForeground(youtube)
        val opener = kotlinx.coroutines.withTimeout(12_000L) {
            var button: RecorderControl? = null
            while (button == null) {
                val screen = RecorderWindow.scan(youtube)
                button = screen.controls.singleOrNull { !it.isTextField && it.selector.title.equals("Search", true) }
                if (button == null) kotlinx.coroutines.delay(250)
            }
            button
        }
        val open = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = opener.selector)
        val ml = ScreenMLNodeExecutor(target)
        assertEquals(NodeResult.Success, ml.execute(open, FlowContext()))
        RecorderWindow.awaitForeground(youtube)
        val field = RecorderWindow.scan(youtube).fields.single { it.isSearchBox() || it.draft == "one piece" }
        val input = InputNode(inputSource = InputSource.Static("one piece"), recordedField = field.selector, submitAfterInput = true)
        val inputExecutor = com.autonion.automationcompanion.features.flow_automation.engine.executors.InputExecutor()
        // This v1 graph represents an assistant recording that began with the editor already open.
        val start = StartNode(appPackageName = youtube, launchFlags = Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val recordedInput = input.copy(label = "Enter and submit search")
        val legacy = FlowGraph(name = "Recorded search", nodes = listOf(start, recordedInput),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = input.id)))
        val repo = FlowRepository(target)
        try {
            repo.save(legacy)
            val saved = requireNotNull(repo.load(legacy.id))
            val engine = com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionEngine(target)
            engine.execute(saved, this)
            val result = kotlinx.coroutines.withTimeout(30000L) {
                engine.state.first { it is FlowExecutionState.Error || it == FlowExecutionState.Completed }
            }
            assertEquals(result.toString(), FlowExecutionState.Completed, result)
        } finally { repo.delete(legacy.id) }
        RecorderWindow.awaitForeground(youtube)
        val image = VisualTriggerNode(assistedPackage = youtube)
        val graph = FlowGraph(name = "Alternative query", nodes = listOf(open, input, image), edges = listOf(
            FlowEdge(fromNodeId = open.id, toNodeId = input.id), FlowEdge(fromNodeId = input.id, toNodeId = image.id)))
        val (reopen, alternate) = graph.searchBranchSteps(image.id, youtube, "luffy")
        assertEquals(NodeResult.Success, ml.execute(reopen, FlowContext()))
        assertEquals(NodeResult.Success, inputExecutor.execute(alternate, FlowContext()))
        // InputExecutor checks the exact accessibility field contents before IME submission.
        // Confirm YouTube left the editor, including when its server cannot deliver videos.
        RecorderWindow.awaitForeground(youtube)
        assertNull(RecorderWindow.scan(youtube).field(field.selector))
    }

    @Test fun imageMatchKeepsStopVisibleButStillRejectsAnotherWindow() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && target.packageName.endsWith(".lanpreview"))
        awaitRecorderTestService(automation)
        open()
        val service = requireNotNull(AccessibilityRouter.getService())
        val wm = service.getSystemService(WindowManager::class.java)
        fun bar() = LiveControls(service, image = false, stop = {}).apply {
            flow("Image Match", compact = false)
            wm.addView(this, params)
        }
        lateinit var stop: LiveControls
        var other: LiveControls? = null
        fun visibleId(view: View): Int {
            var id = -1
            await {
                inst.runOnMainSync { id = view.createAccessibilityNodeInfo().windowId }
                service.clearCache()
                id >= 0 && service.windows.any { it.id == id }
            }
            return id
        }
        inst.runOnMainSync { stop = bar() }
        try {
            runBlocking(PlaybackArea { stop }) {
                val stamp = RecorderWindow.scan(pkg).stamp
                val id = visibleId(stop)
                val bar = requireNotNull(playbackBar())
                assertEquals(id, bar.id)
                assertFalse(RecorderWindow.imageBounds(pkg, stamp, bar).isEmpty)
                assertTrue(service.windows.any { it.id == id })
                assertTrue(runCatching { RecorderWindow.imageBounds(pkg, stamp) }.isFailure)
                inst.runOnMainSync { other = bar() }
                val cover = visibleId(requireNotNull(other))
                val covered = RecorderWindow.scan(pkg).stamp
                assertTrue(service.windows.any { it.id == cover })
                val error = runCatching { RecorderWindow.imageBounds(pkg, covered, bar) }.exceptionOrNull()
                assertTrue(error?.message.orEmpty().contains("covering the target app"))
                inst.runOnMainSync {
                    assertTrue(stop.isShown)
                    wm.removeViewImmediate(requireNotNull(other))
                    other = null
                }
                visibleId(stop)
                assertTrue(taps(0))
            }
        } finally {
            inst.runOnMainSync {
                other?.let(wm::removeViewImmediate)
                wm.removeViewImmediate(stop)
            }
        }
    }

    @Test fun imageUnderStopIsVerifiedAgainAfterMovingTheSameTouchableBar() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && target.packageName.endsWith(".lanpreview"))
        awaitRecorderTestService(automation)
        open()
        val scan = runBlocking { RecorderWindow.scan(pkg) }
        val button = scan.controls.single { it.selector.title.equals("Bookmarks", true) }.bounds
        val x = button.centerX()
        val y = button.centerY()
        val raw = runBlocking { RecorderWindow.editorBitmap(pkg, scan.stamp) }
        val template = Bitmap.createBitmap(raw, x - 60, y - 24, 120, 48)
        raw.recycle()
        val service = requireNotNull(AccessibilityRouter.getService())
        val wm = service.getSystemService(WindowManager::class.java)
        val file = File.createTempFile("behind-stop", ".png", target.cacheDir)
        val reader = android.media.ImageReader.newInstance(scan.stamp.width, scan.stamp.height,
            android.graphics.PixelFormat.RGBA_8888, 2)
        var stopped = false
        lateinit var stop: LiveControls
        inst.runOnMainSync {
            stop = LiveControls(service, image = false, stop = { stopped = true })
            stop.flow("Image Match", compact = false)
            wm.addView(stop, stop.params)
        }
        try {
            file.outputStream().use { template.compress(Bitmap.CompressFormat.PNG, 100, it) }
            await { stop.width > 0 && stop.isLaidOut }
            inst.waitForIdleSync()
            inst.runOnMainSync {
                val xy = IntArray(2)
                stop.getLocationOnScreen(xy)
                stop.params.x += x - stop.width / 2 - xy[0]
                stop.params.y = 0
                wm.updateViewLayout(stop, stop.params)
            }
            automation.waitForIdle(500, 4000)
            runBlocking(PlaybackArea { stop }) {
                val bar = requireNotNull(playbackBar())
                assertTrue(bar.bounds.toString(), bar.bounds.contains(x, y))
                var captures = 0
                val frames = object : FlowCaptureFrames {
                    override suspend fun captureFrame(timeoutMs: Long): Bitmap? = error("Expected shared frame")
                    override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? {
                        val current = requireNotNull(playbackBar())
                        assertEquals(bar.id, current.id)
                        if (captures++ > 0) assertFalse(current.bounds.contains(x, y))
                        val canvas = reader.surface.lockCanvas(null)
                        canvas.drawColor(android.graphics.Color.BLACK)
                        reader.surface.unlockCanvasAndPost(canvas)
                        val image = requireNotNull(reader.acquireNextImage())
                        return VisionFrame(image, SystemClock.uptimeMillis(), 0, image::close).use(block)
                    }
                }
                val region = VisionRegion(1, x - 60, y - 24, 120, 48, file.path, color = 0)
                val preset = VisionPreset(name = "Under Stop", regions = listOf(region))
                val node = VisualTriggerNode(assistedPackage = pkg, visionPresetJson = kotlinx.serialization.json.Json.encodeToString(preset))
                val result = VisualTriggerNodeExecutor(frames).execute(node, FlowContext())
                assertEquals(result.toString(), NodeResult.Success, result)
                assertTrue(captures >= 3)
                assertFalse(stopped)
                await { taps(1) }
            }
        } finally {
            inst.runOnMainSync { wm.removeViewImmediate(stop) }
            reader.close()
            file.delete()
            template.recycle()
        }
    }

    @Test fun reverseRecordedSwipePreservesTimingAndTracksTheEffectiveSearchWait() {
        val raw = """[{"id":1,"type":"SWIPE","points":[{"x":101,"y":1179},{"x":104,"y":1718}],"duration":318,"delayAfter":725}]"""
        val gesture = GestureNode(gestureType = GestureType.SWIPE, recordedActionsJson = raw)
        val reversed = gesture.reversedSwipe()
        val swipe = requireNotNull(reversed.singleRecordedSwipe())
        assertEquals(1718f, swipe.points.first().y)
        assertEquals(1179f, reversed.swipeEndY)
        assertEquals(318L, swipe.duration)
        assertEquals(725L, swipe.delayAfter)
        assertEquals(1718f, reversed.reversedSwipe().swipeEndY)
        val image = VisualTriggerNode(assistedPackage = pkg)
        val graph = FlowGraph(name = "Search", nodes = listOf(image, reversed), edges = listOf(
            FlowEdge(fromNodeId = image.id, toNodeId = reversed.id, isFailurePath = true),
            FlowEdge(fromNodeId = reversed.id, toNodeId = image.id)))
        assertEquals(1000L, image.imageWaitFor(graph))
    }

    @Test fun assistedSwipeKeepsTheStopBarDuringDispatch() {
        assumeTrue(Build.VERSION.SDK_INT >= 34 && target.packageName.endsWith(".lanpreview"))
        awaitRecorderTestService(automation)
        val start = StartNode()
        val swipe = GestureNode(recordedSwipe = RecordedSwipe(pkg, "up"))
        val delay = DelayNode(delayMs = 45000L, timeoutMs = 60000L)
        val graph = FlowGraph(name = "Playback clearance", nodes = listOf(start, swipe, delay),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = swipe.id),
                FlowEdge(fromNodeId = swipe.id, toNodeId = delay.id)))
        val repository = FlowRepository(target)
        val service = com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
        repository.save(graph)
        try {
            open(revealAfterSwipes = 2)
            assertTrue(service.start(target, graph.id))
            await(12000) {
                fixtureRoot?.findAccessibilityNodeInfosByText("Swipes 1")?.isNotEmpty() == true
            }
            await {
                var stopped = false
                inst.runOnMainSync {
                    val controls = android.view.inspector.WindowInspector.getGlobalWindowViews()
                        .filterIsInstance<com.autonion.automationcompanion.core.ui.LiveControls>()
                        .singleOrNull { it.isShown } ?: return@runOnMainSync
                    val button = controls.getChildAt(controls.childCount - 1)
                    if (button.contentDescription == "Stop flow") stopped = button.performClick()
                }
                stopped
            }
            await { service.activeRun.value == null }
            assertTrue(taps(0))
        } finally {
            service.stop(target, graph.id)
            repository.delete(graph.id)
        }
    }

    @Test fun editableSwipeBranchRechecksTheScreenAndTapsOnce() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open(revealAfterSwipes = 0)
        val selector = RecorderWindow.scan(pkg).controls.single { it.selector.text.equals("Bookmarks", true) }.selector
        val check = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector)
        val graph = FlowGraph(name = "Swipe to Bookmarks", nodes = listOf(check))
            .addRecovery(check, pkg, MissingTargetAction.SWIPE_UP)
        val context = FlowContext(graph)
        open(revealAfterSwipes = 2)
        val ml = ScreenMLNodeExecutor(target)
        val gesture = com.autonion.automationcompanion.features.flow_automation.engine.executors.GestureNodeExecutor()
        val result = FlowGraphTraversal(graph, context, { node ->
            when (node) {
                is ScreenMLNode -> ml.execute(node, context)
                is GestureNode -> gesture.execute(node, context)
                is RepeatNode -> NodeResult.Success
                else -> error("Unexpected recovery node: $node")
            }
        }).run(check)
        assertEquals(FlowExecutionState.Completed, result)
        await { taps(1) && fixtureRoot?.findAccessibilityNodeInfosByText("Swipes 2")?.isNotEmpty() == true }
    }

    @Test fun realWindowDispatchIsUniqueAndBoundToTheSnapshot() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open()
        val scan = withContext(Dispatchers.Main) { RecorderWindow.scan(pkg) }
        val selector = scan.controls.single { it.selector.text.equals("Bookmarks", true) }.selector
        val node = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = selector)
        assertTrue(taps(0))
        assertEquals(NodeResult.Success, RecordedTapRunner.run(node, expected = scan.stamp))
        await { taps(1) }
        open(2)
        assertTrue(RecordedTapRunner.run(node) is NodeResult.Failure)
        assertTrue(taps(0))
        // A legacy UI-attribute step still uses its original first-match rule on the same duplicate screen.
        val legacyStep = """[{"id":"legacy","orderIndex":0,"label":"Bookmarks","actionType":"CLICK",
            "anchor":{"id":"button","label":"Button","confidence":1.0,"text":"Bookmarks",
            "bounds":{"left":0,"top":0,"right":100,"bottom":60},"source":"accessibility"}}]"""
        val legacy = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, automationStepsJson = legacyStep)
        val original = FlowGraph(name = "Legacy UI fixture", nodes = listOf(legacy))
        val repo = FlowRepository(target)
        try {
            repo.save(original)
            val restored = requireNotNull(repo.load(original.id)).nodes.single()
            val executor = com.autonion.automationcompanion.features.flow_automation.engine.executors.ScreenMLNodeExecutor(target)
            assertEquals(NodeResult.Success, executor.execute(restored,FlowContext()))
            await { taps(1) }
        } finally { repo.delete(original.id) }
        open(0)
        assertTrue(RecordedTapRunner.run(node) is NodeResult.Failure)
        assertTrue(taps(0))
        open()
        assertTrue(RecordedTapRunner.run(node, expected = scan.stamp) is NodeResult.Failure)
        assertTrue(taps(0))
        automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        await { fixtureRoot == null }
        assertTrue(RecordedTapRunner.run(node) is NodeResult.Failure)
        open(secure = true)
        val protected = RecordedTapRunner.run(node)
        assertTrue(protected.toString(), protected is NodeResult.Failure && protected.reason.contains("protected"))
        assertTrue(taps(0))
    }

    @Test fun savedMessageLoopResumesInTheVerifiedChatAndPreservesADifferentDraft() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open(-1)
        val name = "Fixture self chat"
        val list = RecorderWindow.scan(pkg)
        val row = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedSelector = list.controls.single { it.rowName == name }.rowSelector())
        val wrongRow = row.copy(recordedSelector = list.controls.single { it.rowName == "Guru Rao" }.rowSelector())
        assertEquals(NodeResult.Success, RecordedTapRunner.run(row))
        val chat = RecorderWindow.scan(pkg, chatTitle = name)
        val field = chat.fields.single()
        assertEquals("Message", field.draft)
        val message = RecordedMessage(chat.titles.single(), field.selector, "L")
        val enter = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = field.selector, recordedMessage = message)
        val send = ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedSelector = chat.controls.single { it.selector.text.equals("Send", true) }.selector,
            recordedMessage = message.copy(send = true))
        val loop = RepeatNode(repeatCount = 10, delayBetweenMs = 1000)
        val graph = FlowGraph(name = "Saved chat replay", nodes = listOf(row, loop, enter, send), edges = listOf(
            FlowEdge(fromNodeId = row.id, toNodeId = loop.id, condition = EdgeCondition.WaitSeconds(1f)),
            FlowEdge(fromNodeId = loop.id, toNodeId = enter.id),
            FlowEdge(fromNodeId = enter.id, toNodeId = send.id)))
        val executor = ScreenMLNodeExecutor(target)
        val context = FlowContext(graph)
        val editorFlag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
        val service = requireNotNull(AccessibilityRouter.getService())
        val originalFlag = service.serviceInfo.flags and editorFlag
        field.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val focused = RecorderWindow.scan(pkg, chatTitle = name)
        assertTrue(focused.messageField(message).node.isFocused)
        assertEquals("Message", focused.messageField(message).draft)
        // Recorder preview and saved replay both need to type when a focused, empty editor says "Message".
        assertEquals(NodeResult.Success, RecordedTapRunner.run(enter, expected = focused.stamp))
        assertEquals(originalFlag, service.serviceInfo.flags and editorFlag)
        assertEquals("L", RecorderWindow.scan(pkg, chatTitle = name).messageField(message).draft)
        // Start inside the selected chat, with the same edges as an exported recording.
        val result = FlowGraphTraversal(graph, context, { node ->
            if (node is RepeatNode) NodeResult.Success else executor.execute(node, context)
        }).run(row)
        assertEquals(FlowExecutionState.Completed, result)
        await { taps(10) }

        val restore = RecorderWindow.scan(pkg).controls.single { it.selector.text == "Restore an unsent draft" }
        assertTrue(restore.node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertEquals("Message", RecorderWindow.scan(pkg, chatTitle = name).messageField(message).draft)
        val blocked = executor.execute(enter, context)
        assertTrue(blocked.toString(), blocked is NodeResult.Failure && blocked.reason.contains("different unsent draft"))
        assertEquals(originalFlag, service.serviceInfo.flags and editorFlag)
        assertTrue(executor.execute(send, context) is NodeResult.Failure)
        assertEquals("Message", RecorderWindow.scan(pkg, chatTitle = name).messageField(message).draft)
        assertTrue(taps(10))
        open(-1)
        assertEquals(NodeResult.Success, RecordedTapRunner.run(wrongRow))
        assertTrue(executor.execute(row, context) is NodeResult.Failure)
        assertTrue(taps(0))
    }

    @Test fun acknowledgedTextEntryWithAnEmptyDraftFails() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        open(-1)
        val row = RecorderWindow.scan(pkg).controls.single { it.rowName == "Guru Kumar" }
        assertEquals(NodeResult.Success, RecordedTapRunner.run(ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE,
            recordedSelector = row.rowSelector())))
        val chat = RecorderWindow.scan(pkg, chatTitle = "Guru Kumar")
        val field = chat.fields.single().selector
        val message = RecordedMessage(chat.titles.single(), field, "L")
        val result = RecordedTapRunner.run(ScreenMLNode(mode = ScreenMLMode.UI_ATTRIBUTE, recordedSelector = field, recordedMessage = message))
        assertTrue(result.toString(), result is NodeResult.Failure && result.reason.contains("verify the approved text"))
        assertEquals("", RecorderWindow.scan(pkg, chatTitle = "Guru Kumar").messageField(message).draft)
        assertTrue(taps(0))
    }

    @Test fun approvedAssetSurvivesArchiveAndDraftRecovery() {
        val repo = FlowRepository(target)
        val original = FlowGraph(name = "Recorded crop test")
        val dir = File(target.filesDir, "flow_assets/recorded_${original.id}").apply { mkdirs() }
        val asset = File(dir,"crop.png")
        val bitmap = Bitmap.createBitmap(4,3,Bitmap.Config.ARGB_8888)
        bitmap.setPixel(1,1,android.graphics.Color.CYAN)
        asset.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
        val node = VisualTriggerNode(templateImagePath = asset.path, recordedImage = RecordedImage(pkg,1080,2400),
            threshold = 1f, searchRegionWidth = 1080, searchRegionHeight = 2400,
            ifMissing = MissingTargetCondition(MissingTargetAction.WAIT, 4))
        val start = StartNode(appPackageName = pkg)
        val graph = original.withNode(start).withNode(node).withEdge(FlowEdge(fromNodeId=start.id,toNodeId=node.id))
        val archive = File(target.cacheDir, "${original.id}.zip")
        var imported: FlowGraph? = null
        try {
            repo.checkpoint(graph)
            assertEquals(graph, repo.draft(graph.id))
            repo.save(graph)
            assertTrue(repo.exportToUri(graph.id, Uri.fromFile(archive)))
            imported = repo.importFromUri(Uri.fromFile(archive))
            val restored = requireNotNull(imported).nodes.filterIsInstance<VisualTriggerNode>().single()
            assertEquals(node.recordedImage, restored.recordedImage)
            assertEquals(node.ifMissing, restored.ifMissing)
            assertArrayEquals(asset.readBytes(), File(restored.templateImagePath).readBytes())
            assertNotEquals(asset.path, restored.templateImagePath)
        } finally {
            repo.delete(graph.id)
            imported?.let { repo.delete(it.id) }
            archive.delete()
        }
    }
}

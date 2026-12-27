package com.autonion.automationcompanion

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.autonion.automationcompanion.ui.components.HomeGlyph
import com.autonion.automationcompanion.ui.components.PresetPreviewCard
import android.app.UiAutomation
import com.autonion.automationcompanion.core.ui.PlaybackPreferences
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.graphics.Rect
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.children
import java.util.concurrent.atomic.AtomicInteger
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.onboarding.OnboardingPreferences
import com.autonion.automationcompanion.features.gesture_recording_playback.GestureRecordingScreen
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.PresetManager
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.SettingsManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.OverlayService
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.RecorderToolbar
import com.autonion.automationcompanion.features.gesture_recording_playback.views.ActionMarker
import com.autonion.automationcompanion.features.gesture_recording_playback.views.MarkerLayer
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.ui.theme.AppTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Opt in on a disposable preview installation. Playback requires separate opt-in on the synthetic test target. */
@SdkSuppress(minSdkVersion = 31)
class GestureRecordingDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val ui by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }

    @Before fun requireIsolatedPreview() {
        assumeTrue(app.packageName.endsWith(".lanpreview") &&
            InstrumentationRegistry.getArguments().getString("gesturePreview") == "true")
    }

    private fun await(description: String, timeoutMs: Long = 25000, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (ready()) return
            SystemClock.sleep(80)
        }
        fail("Timed out waiting for $description")
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
        fun visit(node: AccessibilityNodeInfo) {
            if (node.packageName != app.packageName) return
            if (android.os.Build.VERSION.SDK_INT < 33 && !node.refresh()) return
            add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        ui.rootInActiveWindow?.let(::visit)
    }

    private fun clickText(label: String) = await(label) {
        val node = nodes().firstOrNull { it.text?.toString() == label } ?: return@await false
        generateSequence(node) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
            ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    @Test fun createDialogKeepsSlashNameAfterStorageErrorAndRetries() {
        val dir = File(app.filesDir, "presets")
        assumeTrue(!dir.exists() || dir.isDirectory && dir.listFiles()?.isEmpty() == true)
        OnboardingPreferences.getInstance(app).markTipSeen("gesture_recording")
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { activity ->
            activity.onActivity { it.setContent { AppTheme { GestureRecordingScreen() } } }
            clickText("New preset")
            val data = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "/x/y")
            }
            await("editable preset name") {
                nodes().firstOrNull { it.isEditable }?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data) == true
            }
            // Occupy the directory path with a file only in this empty preview.
            if (dir.exists()) check(dir.delete())
            check(dir.createNewFile())
            try {
                clickText("Create")
                await("inline storage error") { nodes().any { it.text?.contains("available storage") == true } }
                assertTrue(nodes().any { it.isEditable && it.text?.contains("/x/y") == true })
            } finally {
                check(dir.isFile && dir.delete())
            }
            try {
                clickText("Create")
                await("saved preset") { PresetManager.presetExists(app, "/x/y") }
                await("closed create dialog") { nodes().none { it.text?.toString() == "New Automation" } }
            } finally {
                PresetManager.deletePreset(app, "/x/y")
            }
        }
    }

    private fun clickControl(id: Int) = await(app.resources.getResourceEntryName(id)) {
        var clicked = false
        inst.runOnMainSync {
            val view = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull { it.findViewById<View>(id) }
            if (view != null && view.isShown && view.isEnabled) clicked = view.performClick()
        }
        clicked
    }

    @Test fun mixMarkersInOneAddSessionInBothToolbarSizes() {
        assumeTrue(Settings.canDrawOverlays(app))
        val intent = Intent(app, OverlayService::class.java).putExtra(OverlayService.EXTRA_PRESET_NAME, "/")
        val original = SettingsManager.isCompactMode(app)
        check(PresetManager.createPreset(app, "/"))
        try {
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { activity ->
                activity.onActivity { it.startService(intent) }
                clickControl(R.id.btnAdd)
                val tools = listOf(R.id.btnAddClick, R.id.btnAddLongClick, R.id.btnAddSwipe, R.id.btnAddClick)
                repeat(2) { pass ->
                    tools.forEachIndexed { index, id ->
                        clickControl(id)
                        await("marker committed") {
                            var count = 0
                            inst.runOnMainSync { count = ActionManager.getActions().size }
                            count == pass * tools.size + index + 1
                        }
                    }
                    clickControl(R.id.btnBack)
                    clickControl(R.id.btnSave)
                    if (pass == 0) {
                        clickControl(R.id.btnRecorderMore)
                        clickControl(R.id.btnToggleLayout)
                        clickControl(R.id.btnAdd)
                    }
                }
                val saved = PresetManager.loadPreset(app, "/")
                val sequence = listOf(ActionType.CLICK, ActionType.LONG_CLICK, ActionType.SWIPE, ActionType.CLICK)
                assertEquals(sequence + sequence, saved.map { it.type })
                val points = saved.flatMap { it.points }
                assertEquals(10, points.size)
                assertEquals(points.size, points.distinct().size)
                tap(R.id.btnClose)
                awaitRecorderClosed()
            }
        } finally {
            app.stopService(intent)
            SettingsManager.saveCompactMode(app, original)
            PresetManager.deletePreset(app, "/")
        }
    }

    private fun visible(id: Int): View? = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull {
        it.findViewById<View>(id)?.takeIf { v -> v.isShown && v.isLaidOut && v.width > 0 && v.height > 0 }
    }

    private fun control(id: Int, block: (View) -> Unit = {}) {
        await(app.resources.getResourceEntryName(id)) {
            var found = false
            inst.runOnMainSync {
                visible(id)?.let {
                    found = true
                    block(it)
                }
            }
            found
        }
    }

    private fun capture(label: String) {
        if (InstrumentationRegistry.getArguments().getString("screens") != "true") return
        SystemClock.sleep(320)
        val shot = checkNotNull(ui.takeScreenshot())
        val width = minOf(810, shot.width, 1140 * shot.width / shot.height)
        val scaled = Bitmap.createScaledBitmap(shot, width, width * shot.height / shot.width, true)
        File(app.externalCacheDir, "$label.png").outputStream().use {
            scaled.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        scaled.recycle()
        if (shot !== scaled) shot.recycle()
    }

    private fun tap(id: Int) {
        // A toolbar can be laid out before WindowManager has committed its new
        // touch region, especially just after closing a full-screen editor.
        val frame = java.util.concurrent.CountDownLatch(1)
        control(id) { view ->
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
            if (view.isHardwareAccelerated) {
                view.viewTreeObserver.registerFrameCommitCallback { frame.countDown() }
                view.invalidate()
            } else view.postOnAnimation { frame.countDown() }
        }
        assertTrue("Toolbar frame was not presented", frame.await(15, java.util.concurrent.TimeUnit.SECONDS))
        val rect = Rect()
        control(id) { view ->
            val pos = IntArray(2)
            view.getLocationOnScreen(pos)
            rect.set(pos[0], pos[1], pos[0] + view.width, pos[1] + view.height)
        }
        inst.sendPointerSync(MotionEvent.obtain(0, SystemClock.uptimeMillis(), MotionEvent.ACTION_DOWN,
            rect.exactCenterX(), rect.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN })
        inst.sendPointerSync(MotionEvent.obtain(0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
            rect.exactCenterX(), rect.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN })
        inst.waitForIdleSync()
    }

    private fun onFixture(body: (AtomicInteger) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
        check(Settings.canDrawOverlays(app))
        val intent = Intent(app, OverlayService::class.java).putExtra(OverlayService.EXTRA_PRESET_NAME, "Test / overlay")
        val prefs = app.getSharedPreferences("AutomationSettings", Context.MODE_PRIVATE)
        val before = prefs.all
        check(PresetManager.createPreset(app, "Test / overlay"))
        prefs.edit().remove("compact_mode").remove("show_previous_gestures").putInt("loop_count", 1).commit()
        val taps = AtomicInteger()
        try {
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { activity ->
                activity.onActivity {
                    it.setContentView(TextView(it).apply {
                        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                        text = "Gesture test"
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(0, 140, 0, 0)
                        setBackgroundColor(if (dark) 0xff101121.toInt() else 0xfff6f3ed.toInt())
                        setTextColor(if (dark) Color.WHITE else Color.BLACK)
                        setOnClickListener { taps.incrementAndGet() }
                    })
                    it.startService(intent)
                }
                control(R.id.btnAdd)
                body(taps)
            }
        } finally {
            app.stopService(intent)
            inst.waitForIdleSync()
            PresetManager.deletePreset(app, "Test / overlay")
            val restore = prefs.edit()
            for (key in listOf("compact_mode", "show_previous_gestures", "loop_count")) {
                when (val value = before[key]) {
                    is Int -> restore.putInt(key, value)
                    is Boolean -> restore.putBoolean(key, value)
                    else -> restore.remove(key)
                }
            }
            restore.commit()
        }
    }

    private fun awaitRecorderClosed() = await("recorder to close") {
        var closed = false
        inst.runOnMainSync {
            closed = WindowInspector.getGlobalWindowViews().none {
                it.findViewById<View>(R.id.controlPanel) != null
            }
        }
        closed
    }

    @Test fun exitControlsStayPinnedWhenGestureToolsScroll() {
        inst.runOnMainSync {
            val toolbar = RecorderToolbar(app) {}
            val wrap = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            for (dock in listOf(false, true)) for (adding in listOf(false, true)) {
                for (size in listOf(104, 190, 260, 360, 480, 840)) {
                    val available = toolbar.dp(size)
                    val panel = toolbar.tools(dock, available, 1, 1, adding, true, true, null, true, true) as ViewGroup
                    panel.measure(wrap, wrap)
                    panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
                    assertTrue((if (dock) panel.width else panel.height) <= available)
                    val scroll = panel.findViewById<ViewGroup>(R.id.toolScroll)
                    val first = (scroll.getChildAt(0) as ViewGroup).getChildAt(0)
                    assertEquals(0, if (dock) scroll.width % first.width else scroll.height % first.height)
                    fun bounds(id: Int): Rect {
                        val button = panel.findViewById<View>(id)
                        assertTrue(button.width >= toolbar.dp(48) && button.height >= toolbar.dp(48))
                        val rect = Rect(0, 0, button.width, button.height)
                        panel.offsetDescendantRectToMyCoords(button, rect)
                        assertTrue(Rect(0, 0, panel.width, panel.height).contains(rect))
                        return rect
                    }
                    val minimize = bounds(R.id.btnMinimizeOverlay)
                    val close = bounds(R.id.btnClose)
                    assertFalse(Rect.intersects(minimize, close))
                    scroll.scrollTo(panel.width * 8, panel.height * 8)
                    if (size <= 360) assertTrue(scroll.scrollX > 0 || scroll.scrollY > 0)
                    assertEquals(minimize, bounds(R.id.btnMinimizeOverlay))
                    assertEquals(close, bounds(R.id.btnClose))
                }
            }
        }
    }

    @Test fun closeWhileAddingCanKeepEditingAndSaveWithoutLosingMarkers() = onFixture {
        tap(R.id.btnAdd)
        tap(R.id.btnAddClick)
        val markers = ActionManager.getActions()
        assertEquals(1, markers.size)
        tap(R.id.btnMinimizeOverlay)
        tap(R.id.btnMinimizedOverlay)
        control(R.id.btnAddSwipe)
        capture("exit-adding")
        tap(R.id.btnClose)
        control(R.id.btnCancel) { assertEquals("Keep editing", it.contentDescription) }
        capture("exit-options")
        tap(R.id.btnCancel)
        control(R.id.btnAddSwipe)
        assertEquals(markers, ActionManager.getActions())
        assertTrue(PresetManager.loadPreset(app, "Test / overlay").isEmpty())
        tap(R.id.btnAddSwipe)
        tap(R.id.btnClose)
        tap(R.id.btnConfirm)
        awaitRecorderClosed()
        assertEquals(listOf(ActionType.CLICK, ActionType.SWIPE),
            PresetManager.loadPreset(app, "Test / overlay").map { it.type })
    }

    private fun assertMarkerWindow(visible: Boolean) {
        inst.runOnMainSync {
            val canvases = WindowInspector.getGlobalWindowViews().filterIsInstance<MarkerLayer>()
            val count = if (visible) ActionManager.getActions().sumOf { it.points.size } else 0
            assertEquals(count, canvases.size)
            for (canvas in canvases) {
                val params = canvas.layoutParams as android.view.WindowManager.LayoutParams
                val limit = 59 * canvas.resources.displayMetrics.density
                assertEquals(1, canvas.childCount)
                assertTrue(params.width > 0 && params.width <= limit)
                assertTrue(params.height > 0 && params.height <= limit)
                assertEquals(1f, params.alpha, 0f)
            }
        }
    }

    @Test fun markerWindowOnlyExistsWhileEditing() = onFixture {
        assertMarkerWindow(false)
        tap(R.id.btnAdd)
        control(R.id.btnAddClick)
        assertMarkerWindow(false)
        tap(R.id.btnAddClick)
        control(R.id.btnUndoMarker)
        assertMarkerWindow(true)
        tap(R.id.btnBack)
        control(R.id.btnToggleInput)
        tap(R.id.btnToggleInput)
        assertMarkerWindow(false)
        tap(R.id.btnToggleInput)
        assertMarkerWindow(true)
        tap(R.id.btnMinimizeOverlay)
        control(R.id.btnMinimizedOverlay)
        assertMarkerWindow(false)
        tap(R.id.btnMinimizedOverlay)
        control(R.id.btnSave)
        assertMarkerWindow(true)
        tap(R.id.btnSave)
        await("saved preset") { PresetManager.loadPreset(app, "Test / overlay").size == 1 }
        app.startService(Intent(app, OverlayService::class.java).putExtra(OverlayService.EXTRA_PRESET_NAME, "Test / overlay"))
        await("saved preset in interact mode") {
            var attached = true
            inst.runOnMainSync { attached = WindowInspector.getGlobalWindowViews().any { it is MarkerLayer } }
            !attached
        }
        control(R.id.btnPlay)
        assertMarkerWindow(false)
    }

    @Test fun swipeGuidesNeverCaptureTouchesAndDialogsStayBounded() = onFixture {
        clickControl(R.id.btnAdd)
        clickControl(R.id.btnAddSwipe)
        clickControl(R.id.btnAddLongClick)
        assertMarkerWindow(true)
        fun windows(title: String) = WindowInspector.getGlobalWindowViews().mapNotNull {
            it.layoutParams as? android.view.WindowManager.LayoutParams
        }.filter { it.title == "Gesture recorder $title" }
        inst.runOnMainSync {
            val guide = windows("guide").single()
            assertTrue(guide.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        }
        clickControl(R.id.btnBack)
        clickControl(R.id.layoutLoopCount)
        control(R.id.etLoopCount)
        assertMarkerWindow(false)
        inst.runOnMainSync {
            assertTrue(windows("guide").isEmpty())
            val panel = windows("editor").single()
            assertTrue(panel.width > 0 && panel.height > 0)
        }
        clickControl(R.id.btnCancel)
        assertMarkerWindow(true)
    }

    @Test fun recorderOnCurrentDisplay() = onFixture {
        capture("welcome")
        tap(R.id.btnAdd)
        tap(R.id.btnAddClick)
        tap(R.id.btnAddLongClick)
        tap(R.id.btnAddSwipe)
        control(R.id.btnUndoMarker)
        capture("mixed")
        assertEquals(3, ActionManager.getActions().size)
        clickControl(R.id.btnUndoMarker)
        assertEquals(2, ActionManager.getActions().size)
        clickControl(R.id.btnAddSwipe)
        clickControl(R.id.btnMinimizeOverlay)
        control(R.id.btnMinimizedOverlay)
        capture("mini")
        tap(R.id.btnMinimizedOverlay)
        clickControl(R.id.btnBack)
        control(R.id.layoutLoopCount)
        capture("toolbar")
        val hold = ActionManager.getActions()[1].points.single()
        inst.runOnMainSync {
            val marker = WindowInspector.getGlobalWindowViews().filterIsInstance<ViewGroup>()
                .flatMap { it.children.toList() }.first { it.contentDescription == "Long tap 2" }
            assertTrue(marker.performLongClick())
        }
        control(R.id.etActionDuration)
        capture("editor")
        tap(R.id.etActionDuration)
        control(R.id.recorderPadDone)
        capture("pad")
        control(R.id.etActionDuration) { (it as EditText).selectAll() }
        for (digit in listOf("1", "0", "2", "3", "Delete", "0")) {
            inst.runOnMainSync {
                val pad = checkNotNull(visible(R.id.recorderPadDone)).parent.parent as ViewGroup
                val key = pad.children.filterIsInstance<ViewGroup>().flatMap { it.children }
                    .first { it.contentDescription == digit }
                assertTrue(key.performClick())
            }
        }
        control(R.id.etActionDuration) { assertEquals("1020", (it as EditText).text.toString()) }
        control(R.id.etDelaySec) { (it as EditText).setText("3") }
        clickControl(R.id.recorderPadDone)
        clickControl(R.id.btnConfirm)
        assertEquals(1020L, ActionManager.getActions()[1].duration)
        assertEquals(3500L, ActionManager.getActions()[1].delayAfter)
        assertEquals(hold, ActionManager.getActions()[1].points.single())
        tap(R.id.layoutLoopCount)
        control(R.id.etLoopCount) { (it as EditText).setText("0") }
        clickControl(R.id.btnConfirm)
        control(R.id.etLoopCount)
        assertEquals(1, SettingsManager.getLoopCount(app))
        clickControl(R.id.recorderPlus)
        clickControl(R.id.cbInfinite)
        control(R.id.btnConfirm)
        capture("infinite")
        clickControl(R.id.btnConfirm)
        assertEquals(0, SettingsManager.getLoopCount(app))
        tap(R.id.btnRecorderMore)
        control(R.id.btnToggleGestures)
        capture("options")
        clickControl(R.id.btnToggleGestures)
        tap(R.id.btnToggleInput)
        clickControl(R.id.btnSave)
        assertEquals(3, PresetManager.loadPreset(app, "Test / overlay").size)
        clickControl(R.id.btnRecorderMore)
        clickControl(R.id.btnClear)
        clickControl(R.id.btnConfirm)
        assertTrue(ActionManager.getActions().isEmpty())
        tap(R.id.btnClose)
        control(R.id.btnDiscardChanges)
        capture("discard")
        tap(R.id.btnDiscardChanges)
        awaitRecorderClosed()
        assertEquals(3, PresetManager.loadPreset(app, "Test / overlay").size)
    }

    @Test @SdkSuppress(minSdkVersion = 36)
    fun playbackPreferenceInMoreIsSharedWithSettings() {
        val previous = PlaybackPreferences.enabled(app)
        try {
            onFixture {
                clickControl(R.id.btnRecorderMore)
                clickControl(R.id.btnLivePlayback)
                assertEquals(!previous, PlaybackPreferences.enabled(app))
                control(R.id.btnLivePlayback) {
                    assertTrue(it.contentDescription.endsWith(if (previous) "off" else "on"))
                }
                capture("more-live")
                clickControl(R.id.btnLivePlayback)
                assertEquals(previous, PlaybackPreferences.enabled(app))
            }
        } finally {
            PlaybackPreferences.setEnabled(app, previous)
        }
    }

    @Test fun presetCardsKeepRunAndDeleteReachable() {
        val clicks = AtomicInteger()
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                host.setContent {
                    AppTheme {
                        Column(Modifier.padding(16.dp, 52.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            listOf(HomeGlyph.Gesture, HomeGlyph.Recognition, HomeGlyph.Visual).forEachIndexed { index, glyph ->
                                PresetPreviewCard(
                                    listOf("Morning routine", "Find the next article", "Open when the image appears")[index],
                                    listOf("3 gestures", "2 targets · Follow a sequence", "1 region · Detect only")[index],
                                    null, glyph, { clicks.addAndGet(100) }, { clicks.incrementAndGet() }, { clicks.addAndGet(10) }
                                )
                            }
                        }
                    }
                }
            }
            await("preset controls") { nodes().count { it.contentDescription == "Delete preset" } == 3 }
            capture("preset-cards")
            for (label in listOf("Play preset", "Delete preset")) {
                await(label) {
                    val node = nodes().firstOrNull { it.contentDescription == label } ?: return@await false
                    generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
            }
            await("independent actions") { clicks.get() == 11 }
        }
    }

    @Test @SdkSuppress(minSdkVersion = 36)
    fun gestureLiveUpdateKeepsStopAndRespondsToOptOut() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixturePlayback") == "true")
        awaitRecorderTestService(ui)
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        val previous = PlaybackPreferences.enabled(app)
        try {
            PlaybackPreferences.setEnabled(app, true)
            onFixture {
                clickControl(R.id.btnAdd)
                clickControl(R.id.btnAddClick)
                clickControl(R.id.btnBack)
                // Use only a wait. The notification must stop the run without dispatching any taps.
                inst.runOnMainSync {
                    val action = ActionManager.getActions().single()
                    ActionManager.loadActions(listOf(action.copy(type = ActionType.WAIT, duration = 20000)))
                }
                clickControl(R.id.btnPlay)
                control(R.id.btnStop)
                fun notification() = manager.activeNotifications.map { it.notification }.singleOrNull {
                    it.extras.getString(android.app.Notification.EXTRA_TITLE) == "Gesture playback"
                }
                await("gesture notification") { notification() != null }
                SystemClock.sleep(1100)
                val posted = requireNotNull(notification())
                val promoted = posted.flags and android.app.Notification.FLAG_PROMOTED_ONGOING != 0
                android.util.Log.i("PlaybackTest", "Android promoted gesture = $promoted")
                control(R.id.btnStop) { assertEquals(!promoted, visible(R.id.recorderLoop) != null) }
                assertMarkerWindow(false)
                capture("gesture-promoted")
                PlaybackPreferences.setEnabled(app, false)
                control(R.id.recorderLoop)
                control(R.id.btnStop)
                posted.actions.single { it.title == "Stop" }.actionIntent.send()
                control(R.id.btnPlay)
                await("gesture notification cleared") { notification() == null }
            }
        } finally {
            PlaybackPreferences.setEnabled(app, previous)
        }
    }

    @Test fun playOnSyntheticTargetAndStopInfiniteLoop() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixturePlayback") == "true")
        val automation = ui
        if (android.os.Build.MODEL.contains("sdk", ignoreCase = true)) awaitRecorderTestService(automation)
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        if (!AccessibilityRouter.isConnected.value &&
            InstrumentationRegistry.getArguments().getString("waitForService") == "true") {
            app.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("preview Accessibility", timeoutMs = 180000) { AccessibilityRouter.isConnected.value }
            SystemClock.sleep(750)
        }
        onFixture { taps ->
            await("connected test service") { AccessibilityRouter.isConnected.value }
            clickControl(R.id.btnAdd)
            clickControl(R.id.btnAddClick)
            clickControl(R.id.btnBack)
            clickControl(R.id.btnPlay)
            control(R.id.btnStop)
            capture("playing")
            await("one real tap and automatic stop") {
                var done = false
                inst.runOnMainSync { done = visible(R.id.btnPlay) != null }
                done && taps.get() == 1
            }
            capture("completed")
            clickControl(R.id.layoutLoopCount)
            clickControl(R.id.cbInfinite)
            clickControl(R.id.btnConfirm)
            clickControl(R.id.btnPlay)
            await("two more real taps") { taps.get() >= 3 }
            control(R.id.recorderLoop)
            tap(R.id.btnStop)
            control(R.id.btnPlay)
            val count = taps.get()
            SystemClock.sleep(950)
            assertEquals(count, taps.get())

            // A malformed duration is rejected by Android's builder. Never advance
            // to the second tap or repeat the failed step in an infinite preset.
            inst.runOnMainSync {
                val action = ActionManager.getActions().single()
                ActionManager.loadActions(listOf(action.copy(duration = 120000), action.copy(id = 2)))
            }
            clickControl(R.id.btnPlay)
            control(R.id.btnStop)
            control(R.id.btnPlay)
            SystemClock.sleep(900)
            assertEquals(count, taps.get())
        }
    }

    @Test fun timingSurvivesResizeWithReviewBeforePlayback() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("resize") == "true")
        if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
        onFixture {
            clickControl(R.id.btnAdd)
            clickControl(R.id.btnAddLongClick)
            clickControl(R.id.btnBack)
            val before = ActionManager.getActions().single()
            inst.runOnMainSync {
                val marker = WindowInspector.getGlobalWindowViews().filterIsInstance<ViewGroup>()
                    .flatMap { it.children.toList() }.first { it.contentDescription == "Long tap 1" }
                marker.performLongClick()
            }
            control(R.id.etActionDuration) { (it as EditText).setText("2450") }
            val device = InstrumentationRegistry.getArguments().getString("posture")
            val locked = Settings.System.getInt(app.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 0
            val rotation = Settings.System.getInt(app.contentResolver, Settings.System.USER_ROTATION, 0)
            fun shell(command: String) = ui.executeShellCommand(command).use {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            try {
                if (device == "cover") shell("cmd device_state state 0")
                else shell("wm user-rotation lock 1")
                // Some foldable emulators lock several seconds after the posture request.
                // Wait for the actual transition instead of assuming a fixed wake-up time.
                val power = app.getSystemService(android.os.PowerManager::class.java)
                val keyguard = app.getSystemService(android.app.KeyguardManager::class.java)
                await("display size changed", timeoutMs = 60000) {
                    if (device == "cover" && (!power.isInteractive || keyguard.isKeyguardLocked)) {
                        shell("input keyevent KEYCODE_WAKEUP")
                        shell("wm dismiss-keyguard")
                        SystemClock.sleep(500)
                        return@await false
                    }
                    var resized = false
                    inst.runOnMainSync { resized = ActionManager.getActions().single().screen != before.screen }
                    resized
                }
                control(R.id.etActionDuration) { assertEquals("2450", (it as EditText).text.toString()) }
                clickControl(R.id.btnConfirm)
                control(R.id.btnConfirm) { assertEquals("Review", it.contentDescription) }
                capture("review")
                clickControl(R.id.btnCancel)
                clickControl(R.id.btnMinimizedOverlay)
                clickControl(R.id.btnConfirm)
                control(R.id.btnPlay)
                assertEquals(2450L, ActionManager.getActions().single().duration)
                val after = ActionManager.getActions().single()
                assertEquals(after.screen!!.fit(before).points, after.points)
            } finally {
                if (device == "cover") shell("cmd device_state state reset")
                else if (locked) shell("wm user-rotation lock $rotation")
                else shell("wm user-rotation free")
            }
        }
    }

    @Test fun markerAndToolbarDragKeepTheNewPositions() = checkDrag(0)

    @Test fun pacedMarkerAndToolbarDragKeepTheNewPositions() = checkDrag(35)

    @Test fun toolbarCanDockWithCoalescedMoves() = checkDrag(0, releaseOnly = true)

    @Test fun markerReleasePreservesGrabOffsetAndIgnoresCancelCoordinates() {
        inst.runOnMainSync {
            val unit = app.resources.displayMetrics.density
            for ((type, end) in listOf(ActionType.CLICK to false, ActionType.LONG_CLICK to false,
                    ActionType.SWIPE to false, ActionType.SWIPE to true)) {
                val moves = mutableListOf<PointF?>()
                var clicks = 0
                val marker = ActionMarker(app, type, 1, end, true) { moves.add(it) }.apply {
                    layout(0, 0, 160, 160)
                    setOnClickListener { clicks++ }
                }
                fun touch(action: Int, delta: Float = 0f) {
                    val now = SystemClock.uptimeMillis()
                    val event = MotionEvent.obtain(now, now, action, 88f + delta, 74f + delta, 0)
                    try { assertTrue(marker.onTouchEvent(event)) } finally { event.recycle() }
                }
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_UP, 1f)
                assertEquals(1, clicks)
                assertTrue(moves.isEmpty())

                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_MOVE, 70f * unit)
                touch(MotionEvent.ACTION_UP, 60f * unit)
                val expected = 80f + 60f * unit
                assertEquals(PointF(expected, expected), moves.last { it != null })
                assertNull(moves.last())

                moves.clear()
                touch(MotionEvent.ACTION_DOWN)
                touch(MotionEvent.ACTION_MOVE, 60f * unit)
                touch(MotionEvent.ACTION_CANCEL, 90f * unit)
                assertEquals(listOf(PointF(expected, expected), null), moves)
                assertEquals(1, clicks)
            }
        }
    }

    private fun checkDrag(interval: Long, releaseOnly: Boolean = false) = onFixture {
        fun drag(fromX: Float, fromY: Float, dx: Float, dy: Float, releaseOnly: Boolean = false) {
            val time = SystemClock.uptimeMillis()
            for (i in 0..5) {
                if (releaseOnly && i in 1..4) continue
                if (interval > 0 && i > 0) SystemClock.sleep(interval)
                val action = when (i) { 0 -> MotionEvent.ACTION_DOWN; 5 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action,
                    fromX + dx * minOf(i, 4) / 4f, fromY + dy * minOf(i, 4) / 4f, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                inst.sendPointerSync(event)
                event.recycle()
            }
            inst.waitForIdleSync()
        }
        clickControl(R.id.btnAdd)
        clickControl(R.id.btnAddClick)
        control(R.id.btnUndoMarker)
        val original = ActionManager.getActions().single().points.single()
        val delta = -60 * app.resources.displayMetrics.density
        // Observe only the synthetic marker. Some phones resample the last MOVE.
        var lastMove = PointF()
        var release = PointF()
        inst.runOnMainSync {
            val marker = WindowInspector.getGlobalWindowViews().filterIsInstance<ViewGroup>()
                .flatMap { it.children.toList() }.first { it.contentDescription == "Tap 1" }
            marker.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_MOVE -> lastMove = PointF(event.rawX, event.rawY)
                    MotionEvent.ACTION_UP -> release = PointF(event.rawX, event.rawY)
                }
                false
            }
        }
        drag(original.x, original.y, delta, delta)
        val moved = ActionManager.getActions().single().points.single()
        val trace = "interval=$interval ms, last move=$lastMove, release=$release, recorded=$moved"
        assertEquals(trace, original.x + delta, release.x, 3f)
        assertEquals(trace, original.y + delta, release.y, 3f)
        assertEquals(trace, release.x, moved.x, 3f)
        assertEquals(trace, release.y, moved.y, 3f)
        val grip = IntArray(2)
        control(R.id.ivDragHandle) { it.getLocationOnScreen(grip) }
        val oldX = grip[0]
        val w = app.resources.displayMetrics.widthPixels
        if (oldX > w / 2) {
            val unit = app.resources.displayMetrics.density
            drag(oldX + 24 * unit, grip[1] + 17 * unit, -oldX.toFloat(), 0f, releaseOnly = releaseOnly)
            await("docked left") {
                inst.runOnMainSync { visible(R.id.ivDragHandle)?.getLocationOnScreen(grip) }
                grip[0] < w / 2
            }
        }
        clickControl(R.id.btnBack)
        clickControl(R.id.btnSave)
        assertEquals(moved, PresetManager.loadPreset(app, "Test / overlay").single().points.single())
    }

    @Test fun flowResultContainsAllStepsAndPreservesDelay() {
        if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
        val contract = com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
        val intent = Intent(app, OverlayService::class.java)
            .putExtra(contract.EXTRA_FLOW_MODE, true)
            .putExtra(contract.EXTRA_FLOW_NODE_ID, "test-gesture-node")
        val received = java.util.concurrent.atomic.AtomicReference<String>()
        val bus = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(app)
        val listener = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                assertEquals("test-gesture-node", intent.getStringExtra(contract.EXTRA_RESULT_NODE_ID))
                val file = File(checkNotNull(intent.getStringExtra(contract.EXTRA_RESULT_FILE_PATH)))
                received.set(file.readText())
                file.delete()
            }
        }
        bus.registerReceiver(listener, android.content.IntentFilter(contract.ACTION_FLOW_GESTURE_DONE))
        try {
            ActivityScenario.launch(LocationSlotsActivity::class.java).use { activity ->
                activity.onActivity { it.startService(intent) }
                clickControl(R.id.btnAdd)
                clickControl(R.id.btnAddSwipe)
                clickControl(R.id.btnAddClick)
                clickControl(R.id.btnClose)
                clickControl(R.id.btnCancel)
                control(R.id.btnAddClick)
                assertNull(received.get())
                clickControl(R.id.btnBack)
                clickControl(R.id.btnSave)
                clickControl(R.id.btnCancel)
                assertNull(received.get())
                val actions = ActionManager.getActions()
                clickControl(R.id.btnSave)
                clickControl(R.id.btnConfirm)
                await("flow result") { received.get() != null }
                assertEquals(kotlinx.serialization.json.Json.encodeToString(actions), received.get())
            }
        } finally {
            app.stopService(intent)
            bus.unregisterReceiver(listener)
        }
    }
}

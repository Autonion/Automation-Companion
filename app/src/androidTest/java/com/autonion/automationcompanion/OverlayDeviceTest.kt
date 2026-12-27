package com.autonion.automationcompanion

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inspector.WindowInspector
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.px
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderViews.surface
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.RecorderDialogs
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.RecorderToolbar
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.TimingDraft
import com.autonion.automationcompanion.features.screen_understanding_ml.core.ScreenUnderstandingService
import com.autonion.automationcompanion.features.screen_understanding_ml.logic.CaptureMetadataStore
import com.autonion.automationcompanion.features.screen_understanding_ml.ui.CaptureEditorActivity
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import com.autonion.automationcompanion.features.visual_trigger.service.CaptureOverlayService
import com.autonion.automationcompanion.features.visual_trigger.ui.VisionEditorActivity
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@SdkSuppress(minSdkVersion = 31)
class OverlayDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext

    @Test fun compactTraceStillGlancesAndBlinksBetweenRests() {
        assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            lateinit var face: TraceOrbView
            scenario.onActivity { activity ->
                face = TraceOrbView(activity, compactIdle = true)
                activity.setContentView(FrameLayout(activity).apply { addView(face, 128, 128) })
            }
            inst.waitForIdleSync()
            // Inspect the blue eye in the view's own 128-unit coordinates. No screen capture.
            var moved = false
            var blinked = false
            var reopened = false
            val deadline = SystemClock.uptimeMillis() + 5500
            while (SystemClock.uptimeMillis() < deadline && !(moved && reopened)) {
                inst.runOnMainSync {
                    if (!face.hasWindowFocus() || !face.isLaidOut) return@runOnMainSync
                    val bitmap = face.drawToBitmap()
                    try {
                        fun eye(x: Int, y: Int) = Color.green(bitmap.getPixel(x, y)) > 140
                        val row = (15..62).filter { eye(it, 52) }
                        if (row.isNotEmpty() && row.size < 18 && kotlin.math.abs(row.average() - 39) > 3)
                            moved = true
                        if (row.size > 20 && !eye(39, 44)) blinked = true
                        if (blinked && eye(39, 44)) reopened = true
                    } finally { bitmap.recycle() }
                }
                SystemClock.sleep(25)
            }
            assertTrue("Missing lateral eye motion", moved)
            assertTrue("Missing blink", blinked && reopened)
        }
    }

    private fun save(view: View, name: String) {
        val bitmap = view.drawToBitmap()
        try {
            File(app.cacheDir, "phase-d-$name.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { bitmap.recycle() }
    }

    // In-app widget checks also run on phones where the floating-window grant is off.
    @Test fun gestureToolsAndRepeatDialogFitTheActivity() {
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            lateinit var host: FrameLayout
            val pressed = mutableListOf<Int>()
            scenario.onActivity {
                host = FrameLayout(it)
                it.setContentView(host)
            }
            inst.waitForIdleSync()
            fun display(view: View, name: String, vararg ids: Int) {
                scenario.onActivity {
                    host.removeAllViews()
                    host.addView(view, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                }
                inst.waitForIdleSync()
                scenario.onActivity {
                    save(view, name)
                    for (id in ids) {
                        val button = view.findViewById<View>(id)
                        val visible = android.graphics.Rect()
                        assertTrue(button.getGlobalVisibleRect(visible))
                        assertEquals(button.width, visible.width())
                        assertEquals(button.height, visible.height())
                        assertTrue(button.performClick())
                        assertEquals(id, pressed.last())
                    }
                }
            }
            val toolbar = RecorderToolbar(host.context) { pressed.add(it) }
            fun tools(labels: Boolean, adding: Boolean): View {
                lateinit var view: View
                scenario.onActivity {
                    val dock = host.width > host.height
                    view = toolbar.tools(dock, if (dock) host.width else host.height,
                        3, 0, adding, labels, true, ActionType.SWIPE, true, true)
                }
                return view
            }
            display(tools(false, false), "compact", R.id.btnAdd, R.id.btnPlay, R.id.btnSave, R.id.btnRecorderMore)
            display(tools(true, false), "labels", R.id.btnToggleInput, R.id.layoutLoopCount, R.id.btnMinimizeOverlay)
            display(tools(false, true), "adding", R.id.btnAddClick, R.id.btnAddLongClick, R.id.btnAddSwipe,
                R.id.btnUndoMarker, R.id.btnBack)
            val repeat = TimingDraft(null, null, 0)
            scenario.onActivity {
                host.removeAllViews()
                RecorderDialogs(it) { id -> pressed.add(id) }.timing(host,
                    android.graphics.Rect(0, 0, host.width, host.height), repeat) { bounds ->
                    assertTrue(bounds.width() in 1..host.width && bounds.height() in 1..host.height)
                }
            }
            inst.waitForIdleSync()
            scenario.onActivity {
                assertEquals(0, repeat.loopCount())
                save(host.getChildAt(0), "repeat")
                assertTrue(host.findViewById<View>(R.id.cbInfinite).performClick())
                assertEquals(R.id.cbInfinite, pressed.last())
            }
        }
    }

    // Exercises the actual conversation controls without requesting screen access or a model.
    @Test fun traceToolsKeepTheReplyAndUseTheCurrentTheme() {
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            lateinit var panel: ConversationPanel
            lateinit var surface: LinearLayout
            lateinit var body: LinearLayout
            lateinit var tools: Button
            var sent = ""
            var stopped = false
            var undone = false
            scenario.onActivity { activity ->
                panel = ConversationPanel(activity, null, {}, {}, { sent = it }, { stopped = true }, { undone = true })
                surface = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = surface()
                    setPadding(px(14), px(12), px(14), px(12))
                }
                surface.addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TraceOrbView(activity), px(56), px(56))
                    addView(TextView(activity).apply {
                        text = "Trace"
                        setTextColor(RecorderViews.palette(activity).ink)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    for (control in listOf(panel.undoButton, panel.more, panel.stopButton)) {
                        addView(control, px(48), px(48))
                    }
                })
                body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                surface.addView(body)
                val primary = Button(activity).apply { text = "Save, tap and continue" }
                body.addView(primary)
                tools = Button(activity).apply { text = "Change target" }
                panel.prefill("Choose the second result")
                panel.arrange(body, primary, true, "Reply") { body.addView(tools) }
                activity.setContentView(FrameLayout(activity).apply {
                    addView(surface, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                })
            }
            inst.waitForIdleSync()
            scenario.onActivity {
                assertTrue(surface.isShown && surface.height > 0)
                val inputRow = body.getChildAt(1) as LinearLayout
                val field = inputRow.getChildAt(0) as EditText
                assertTrue(field.isShown && field.width > 0)
                save(surface, "trace-controls")
                panel.more.performClick()
                assertTrue(tools.isShown && !field.isShown)
                panel.more.performClick()
                assertTrue(field.isShown && !tools.isShown)
                assertEquals("Choose the second result", field.text.toString())
                inputRow.getChildAt(1).performClick()
                assertEquals("Choose the second result", sent)
                panel.undoButton.performClick()
                panel.stopButton.performClick()
                assertTrue(undone && stopped)
            }
        }
    }

    private fun capture(label: String) {
        val controls = WindowInspector.getGlobalWindowViews().filterIsInstance<LiveControls>().single()
        val views = ArrayList<View>()
        controls.findViewsWithText(views, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        assertTrue(views.single { it.contentDescription == label && it.isShown }.performClick())
    }

    @Test fun screenUnderstandingOpensWithTheFixtureButton() {
        assumeTrue(app.packageName.endsWith(".lanpreview") && Settings.canDrawOverlays(app) &&
            InstrumentationRegistry.getArguments().getString("fixturePlayback") == "true")
        inst.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val service = Intent(app, ScreenUnderstandingService::class.java).apply {
            action = "START_CAPTURE_A11Y_ONLY"
            putExtra("presetName", "Fixture")
        }
        val label = "Select fixture target"
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            val monitor = inst.addMonitor(CaptureEditorActivity::class.java.name, null, false)
            try {
                scenario.onActivity { activity ->
                    check(AccessibilityRouter.isConnected.value)
                    activity.setContentView(FrameLayout(activity).apply {
                        setBackgroundColor(Color.rgb(37, 111, 187))
                        addView(Button(activity).apply { text = label; isAllCaps = false },
                            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    })
                    activity.startForegroundService(service)
                }
                SystemClock.sleep(1500)
                scenario.onActivity {
                    check(it.hasWindowFocus())
                    capture("Capture screen")
                }
                val editor = checkNotNull(inst.waitForMonitorWithTimeout(monitor, 10000)) { "No target editor after capture" }
                try {
                    val file = File(requireNotNull(editor.intent.getStringExtra("IMAGE_PATH")))
                    val path = editor.intent.getStringExtra(CaptureMetadataStore.EXTRA_METADATA_PATH)
                    check(file.parentFile == app.cacheDir)
                    assertTrue("Editor received a placeholder", file.name.startsWith("a11y_capture_"))
                    val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path))
                    try {
                        val data = checkNotNull(CaptureMetadataStore.read(path, bitmap.width, bitmap.height))
                        assertTrue(data.accessibilityOnly)
                        assertTrue("Fixture control is missing", data.accessibilityElements.any { it.text == label })
                        assertEquals(187.0, Color.blue(bitmap.getPixel(bitmap.width / 3, bitmap.height / 3)).toDouble(), 5.0)
                    } finally { bitmap.recycle() }
                } finally { inst.runOnMainSync { editor.finish() } }
            } finally {
                inst.removeMonitor(monitor)
                app.stopService(service)
            }
        }
    }

    // User consents through Android. Only check the color of the synthetic screen in memory.
    @Test fun captureStaticScreenTwiceUsingOneGrant() {
        assumeTrue(app.packageName.endsWith(".lanpreview") && Settings.canDrawOverlays(app) &&
            InstrumentationRegistry.getArguments().getString("liveCapture") == "true")
        val service = Intent(app, CaptureOverlayService::class.java)
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            val consent = CountDownLatch(1)
            var granted = false
            val expected = Color.rgb(37, 111, 187)
            try {
                scenario.onActivity { activity ->
                    activity.setContentView(TextView(activity).apply {
                        text = "Capture test"
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        setPadding(0, 160, 0, 0)
                        setBackgroundColor(expected)
                    })
                    val launcher = activity.activityResultRegistry.register(
                        "fixture", ActivityResultContracts.StartActivityForResult()
                    ) { result ->
                        granted = result.resultCode == Activity.RESULT_OK && result.data != null
                        if (granted) activity.startForegroundService(service.apply {
                            action = "ACTION_START_OVERLAY"
                            putExtra("EXTRA_RESULT_CODE", result.resultCode)
                            putExtra("EXTRA_RESULT_DATA", result.data)
                        })
                        consent.countDown()
                    }
                    launcher.launch(activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                }
                assertTrue("Screen sharing timed out", consent.await(150, TimeUnit.SECONDS))
                assertTrue("Screen sharing was declined", granted)
                repeat(2) {
                    val monitor = inst.addMonitor(VisionEditorActivity::class.java.name, null, false)
                    try {
                        SystemClock.sleep(1300)
                        scenario.onActivity { activity ->
                            check(activity.hasWindowFocus())
                            capture("Capture image")
                        }
                        val editor = checkNotNull(inst.waitForMonitorWithTimeout(monitor, 10000)) { "No image editor after capture" }
                        val file = File(requireNotNull(editor.intent.getStringExtra("IMAGE_PATH")))
                        check(file.parentFile == app.cacheDir)
                        val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path))
                        try {
                            val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                            assertEquals(255, Color.alpha(pixel))
                            assertEquals(Color.blue(expected).toDouble(), Color.blue(pixel).toDouble(), 5.0)
                            assertEquals(Color.green(expected).toDouble(), Color.green(pixel).toDouble(), 5.0)
                            assertEquals(Color.red(expected).toDouble(), Color.red(pixel).toDouble(), 5.0)
                        } finally {
                            bitmap.recycle()
                            inst.runOnMainSync {
                                app.startService(Intent(app, CaptureOverlayService::class.java).apply {
                                    action = "ACTION_SHOW_OVERLAY"
                                    putExtra(CaptureOverlayService.EXTRA_CAPTURE_SESSION_ID,
                                        editor.intent.getStringExtra(CaptureOverlayService.EXTRA_CAPTURE_SESSION_ID))
                                })
                                editor.finish()
                            }
                            file.delete()
                        }
                    } finally { inst.removeMonitor(monitor) }
                }
            } finally { app.stopService(service) }
        }
    }
}

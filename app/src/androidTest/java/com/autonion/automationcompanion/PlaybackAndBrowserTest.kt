package com.autonion.automationcompanion

import android.app.Notification
import android.app.NotificationManager
import android.app.UiAutomation
import android.graphics.PointF
import android.os.SystemClock
import android.view.View
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.core.ui.PlaybackPreferences
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.engine.*
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe
import com.autonion.automationcompanion.features.screen_understanding_ml.core.AccessibilityAugmenter
import com.autonion.automationcompanion.features.screen_understanding_ml.logic.ActionExecutor
import com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

@SdkSuppress(minSdkVersion = 36)
class PlaybackAndBrowserTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val automation by lazy { inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES) }

    @Before fun previewOnly() {
        assumeTrue(app.packageName.endsWith(".lanpreview"))
    }

    private fun await(what: String, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 12000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (test()) return
            SystemClock.sleep(100)
        }
        fail("Timed out waiting for $what")
    }

    @Test fun deepWebViewExposesBothPageControls() {
        automation.clearCache()
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                var parent = FrameLayout(host)
                host.setContentView(parent)
                repeat(17) {
                    val child = FrameLayout(host)
                    child.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    parent.addView(child)
                    parent = child
                }
                parent.addView(WebView(host).apply {
                    loadDataWithBaseURL(null,
                        "<html><body style='padding:80px 12px'><a href='about:blank'>Read article</a>" +
                            "<p><button>Save article</button></p></body></html>", "text/html", "utf-8", null)
                })
            }
            var lastCount = -1
            await("browser link and button under nested layouts") {
                automation.clearCache()
                val root = automation.rootInActiveWindow ?: return@await false
                val snapshot = AccessibilityAugmenter.snapshotFrom(root)
                val labels = snapshot.elements.map { it.text }
                if (labels.size != lastCount) {
                    lastCount = labels.size
                    android.util.Log.i("PlaybackTest", "WebView exposed $lastCount controls and ${snapshot.text.size} texts")
                }
                labels.any { it?.contains("Read article") == true } &&
                    labels.any { it?.contains("Save article") == true }
            }
        }
    }

    @Test fun groupedArticleUsesLiveCardForTapThenScroll() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fixturePlayback") == "true")
        awaitRecorderTestService(automation)
        val headline = "Mountain trail 12 opens for the winter"
        val taps = java.util.concurrent.atomic.AtomicInteger()
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            lateinit var page: ScrollView
            lateinit var age: TextView
            scenario.onActivity { host ->
                val column = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
                val card = LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    setOnClickListener { taps.incrementAndGet() }
                    addView(TextView(host).apply { text = headline })
                    addView(TextView(host).apply { text = "Daily Gazette" })
                    age = TextView(host).apply { text = "4h" }
                    addView(age)
                }
                val height = host.resources.displayMetrics.heightPixels
                column.addView(View(host), -1, height / 3)
                column.addView(card, -1, -2)
                column.addView(View(host), -1, height * 2)
                page = ScrollView(host).apply { addView(column) }
                host.setContentView(page)
            }
            lateinit var saved: UIElement
            await("grouped article in recording") {
                val snapshot = runBlocking { AccessibilityAugmenter.captureForEditor() }
                val item = snapshot.merge(emptyList()).singleOrNull { it.text == "$headline Daily Gazette 4h" }
                    ?: return@await false
                saved = item
                true
            }
            scenario.onActivity { page.scrollBy(0, page.height / 5); age.text = "5h" }
            fun locate(): PointF {
                lateinit var point: PointF
                await("same article after movement") {
                    automation.clearCache()
                    if (automation.rootInActiveWindow?.packageName != app.packageName) return@await false
                    val live = AccessibilityAugmenter.liveMatches(saved).singleOrNull() ?: return@await false
                    point = PointF(live.bounds.centerX(), live.bounds.centerY())
                    live.bounds.bottom < saved.bounds.top && live.text?.endsWith("5h") == true
                }
                return point
            }
            val tap = locate()
            assertTrue(runBlocking { ActionExecutor.executeClick(tap) })
            await("one click on the new position") { taps.get() == 1 }
            var y = 0
            scenario.onActivity { y = page.scrollY }
            val scroll = locate()
            assertTrue(runBlocking { ActionExecutor.executeScroll(scroll, "down") })
            await("actual page movement") {
                var moved = false
                scenario.onActivity { moved = page.scrollY > y }
                moved
            }
            assertEquals(1, taps.get())
        }
    }

    @Test fun assistedFlowKeepsFloatingStopWithPromotionOnAndOff() {
        awaitRecorderTestService(automation)
        val start = StartNode()
        val wait = DelayNode(delayMs = 45000L, timeoutMs = 60000L)
        val swipe = GestureNode(recordedSwipe = RecordedSwipe("com.autonion.test.uninstalled", "up"))
        val graph = FlowGraph(name = "Overlay test", nodes = listOf(start, wait, swipe),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = wait.id),
                FlowEdge(fromNodeId = wait.id, toNodeId = swipe.id)))
        val repository = FlowRepository(app)
        val previous = PlaybackPreferences.enabled(app)
        val manager = app.getSystemService(NotificationManager::class.java)
        fun notification() = manager.activeNotifications.singleOrNull { it.id == 6001 }?.notification
        fun bar() = WindowInspector.getGlobalWindowViews().filterIsInstance<LiveControls>().singleOrNull()
        fun visible(full: Boolean): Boolean {
            var found = false
            inst.runOnMainSync {
                val controls = bar() ?: return@runOnMainSync
                found = controls.isShown && controls.width > 0 &&
                    (controls.childCount == if (full) 3 else 2) &&
                    controls.getChildAt(controls.childCount - 1).contentDescription == "Stop flow"
            }
            return found
        }
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            repository.save(graph)
            try {
                PlaybackPreferences.setEnabled(app, true)
                scenario.onActivity { assertTrue(FlowExecutionService.start(it, graph.id)) }
                await("flow notification") { notification() != null }
                SystemClock.sleep(1200)
                val promoted = notification()!!.flags and Notification.FLAG_PROMOTED_ONGOING != 0
                android.util.Log.i("PlaybackTest", "Android promoted flow = $promoted")
                await("correct Stop bar") { visible(!promoted) }
                PlaybackPreferences.setEnabled(app, false)
                await("expanded controls") { visible(true) &&
                    notification()?.flags?.and(Notification.FLAG_PROMOTED_ONGOING) == 0 }
                runBlocking(PlaybackArea { bar() }) {
                    val control = checkNotNull(playbackBar())
                    val center = android.graphics.PointF(control.bounds.exactCenterX(), control.bounds.exactCenterY())
                    control.avoid(listOf(center))
                    assertFalse(control.bounds.contains(center.x.toInt(), center.y.toInt()))
                    assertTrue(visible(true))
                }
                await("visible controls after relocation") { visible(true) }
                inst.runOnMainSync {
                    val controls = requireNotNull(bar())
                    controls.getChildAt(controls.childCount - 1).performClick()
                }
                await("Stop and cleanup") { FlowExecutionService.activeRun.value == null && notification() == null }
            } finally {
                FlowExecutionService.stop(app, graph.id)
                PlaybackPreferences.setEnabled(app, previous)
                repository.delete(graph.id)
            }
        }
    }
}

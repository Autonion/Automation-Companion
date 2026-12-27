package com.autonion.automationcompanion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.ui.LiveControls
import com.autonion.automationcompanion.features.system_context_automation.location.LocationSlotsActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OverlayBarTest {
    @Test fun captureAndPlaybackStayReachable() = exerciseControls(null)

    @Test fun captureAndPlaybackInActivityWindow() {
        ActivityScenario.launch(LocationSlotsActivity::class.java).use { scenario ->
            lateinit var activity: LocationSlotsActivity
            scenario.onActivity { activity = it }
            exerciseControls(activity)
        }
    }

    private fun exerciseControls(activity: LocationSlotsActivity?) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = activity ?: inst.targetContext
        val wm = context.getSystemService(WindowManager::class.java)
        for (image in listOf(false, true)) {
            var captures = 0
            var saves = 0
            var stops = 0
            var toggles = 0
            lateinit var bar: LiveControls
            fun checkControl(label: String) {
                inst.waitForIdleSync()
                SystemClock.sleep(180)
                inst.runOnMainSync {
                    val bounds = android.graphics.Rect()
                    assertTrue(bar.getGlobalVisibleRect(bounds))
                    assertEquals(bar.measuredWidth, bounds.width())
                    assertEquals(bar.measuredHeight, bounds.height())
                    val buttons = ArrayList<View>()
                    bar.findViewsWithText(buttons, label, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
                    val button = buttons.single { it.contentDescription == label }
                    assertTrue(button.isShown && button.width > 0 && button.height > 0)
                    assertTrue(button.performClick())
                }
            }
            try {
                inst.runOnMainSync {
                    bar = LiveControls(context, image, { stops++ })
                    bar.capture(false, null, { captures++ }, { saves++ })
                    if (activity != null) {
                        bar.params.type = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
                        bar.params.token = activity.window.decorView.windowToken
                    }
                    wm.addView(bar, bar.params)
                }
                checkControl(if (image) "Capture image" else "Capture screen")
                inst.runOnMainSync { bar.capture(true, "Morning routine", { captures++ }, { saves++ }) }
                checkControl("Capture another")
                checkControl(if (image) "Done" else "Save")
                inst.runOnMainSync {
                    val bitmap = Bitmap.createBitmap(bar.width, bar.height, Bitmap.Config.ARGB_8888)
                    bar.draw(Canvas(bitmap))
                    File(context.cacheDir, "phase-d-bar-$image.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                    bar.playback(false, "Morning routine", false) { toggles++ }
                }
                checkControl(if (image) "Pause preset" else "Pause")
                inst.runOnMainSync { bar.playback(true, "Morning routine", false) { toggles++ } }
                checkControl(if (image) "Resume preset" else "Resume")
                checkControl(if (image) "Close preset" else "Stop")
                assertEquals(2, captures)
                assertEquals(1, saves)
                assertEquals(2, toggles)
                assertEquals(1, stops)
            } finally {
                inst.runOnMainSync { if (bar.isAttachedToWindow) wm.removeViewImmediate(bar) }
            }
        }
    }
}

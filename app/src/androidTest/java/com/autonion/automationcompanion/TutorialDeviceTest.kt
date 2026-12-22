package com.autonion.automationcompanion

import android.app.UiAutomation
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.tutorials.Tutorial
import com.autonion.automationcompanion.core.tutorials.TutorialCatalog
import com.autonion.automationcompanion.core.tutorials.TutorialRepository
import com.autonion.automationcompanion.core.tutorials.TutorialStatus
import com.autonion.automationcompanion.features.screen_understanding_ml.ui.PresetDashboardActivity
import com.autonion.automationcompanion.ui.components.TutorialIcon
import com.autonion.automationcompanion.ui.components.TutorialMenuItem
import com.autonion.automationcompanion.ui.components.TutorialTextButton
import com.autonion.automationcompanion.ui.theme.AppTheme
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TutorialDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext.applicationContext as AutomationCompanionApplication

    private fun bundled() = app.assets.open("tutorials-v1.json").bufferedReader().use {
        TutorialCatalog.empty.updated(it.readText())
    }

    @Test fun everyOriginalVideoIsAvailableOffline() {
        val defaults = bundled()
        val empty = setOf(Tutorial.HARDWARE_REMOTE, Tutorial.DEBUGGER, Tutorial.WHATS_NEW_1_2_0)
        for (topic in Tutorial.entries) {
            if (topic in empty) assertNull(defaults[topic])
            else assertEquals(topic.key, TutorialStatus.EARLIER, defaults[topic]?.status)
        }
        assertEquals(defaults[Tutorial.WHATS_NEW], defaults.overview("1.2.0"))
    }

    @Test fun livePagesCatalogParsesOnAndroid() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("tutorialsLive") == "yes")
        val live = TutorialCatalog.empty.updated(checkNotNull(TutorialRepository.download()))
        assertTrue(Tutorial.entries.any { live[it] != null })
    }

    // Opt in only on a fresh emulator preview. The synthetic cache simulates a new video
    // without publishing it or sending an Intent to a browser or YouTube.
    @Test fun cachedUpdateChangesButtonsAndEarlierTutorialsRemainUsable() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("tutorialsPreview") == "yes" &&
            app.packageName.endsWith(".lanpreview") && Build.HARDWARE in setOf("ranchu", "goldfish"))
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val cache = app.getSharedPreferences("tutorials-v1", 0)
        val before = cache.getString("catalog", null)
        val checked = cache.getLong("checked", 0L)
        val links = bundled().updated("""{"schemaVersion":1,"tutorials":{
            "debugger":{"videoId":"New_1234567","status":"current"},
            "whats_new_1_2_0":{"videoId":"New_7654321","status":"current"}
        }}""")
        val opened = LinkedBlockingQueue<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened.add(uri) }
        }
        fun node(label: String, n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null || n.packageName != app.packageName) return null
            if (n.text?.toString() == label || n.contentDescription?.toString() == label) return n
            for (i in 0 until n.childCount) node(label, n.getChild(i))?.let { return it }
            return null
        }
        fun visible(label: String): AccessibilityNodeInfo {
            val limit = SystemClock.elapsedRealtime() + 7000
            while (SystemClock.elapsedRealtime() < limit) {
                if (Build.VERSION.SDK_INT >= 34) ui.clearCache()
                node(label, ui.rootInActiveWindow)?.let { return it }
                SystemClock.sleep(100)
            }
            error("Missing control: $label")
        }
        fun click(label: String) {
            var target = visible(label)
            while (!target.isClickable) target = checkNotNull(target.parent)
            assertTrue(label, target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        fun expectLink(topic: Tutorial) {
            assertEquals(links[topic]!!.url, opened.poll(3, TimeUnit.SECONDS))
        }

        try {
            cache.edit().putString("catalog", links.encode()).putLong("checked", System.currentTimeMillis()).commit()
            ActivityScenario.launch(PresetDashboardActivity::class.java).use { scenario ->
                for (dark in listOf(false, true)) {
                    scenario.onActivity { activity ->
                        activity.setContent {
                            AppTheme(darkTheme = dark) {
                                CompositionLocalProvider(LocalUriHandler provides handler) {
                                    Surface {
                                        Column(Modifier.systemBarsPadding()) {
                                            val tint = MaterialTheme.colorScheme.onSurface
                                            TutorialIcon(Tutorial.GESTURE, tint)
                                            TutorialIcon(Tutorial.HARDWARE_REMOTE, tint)
                                            TutorialIcon(Tutorial.DEBUGGER, tint)
                                            TutorialIcon(Tutorial.WHATS_NEW, tint, "1.2.0")
                                            TutorialTextButton(Tutorial.OMNI_CHAT, tint)
                                            TutorialMenuItem(Tutorial.RECORD_WITH_ASSISTANCE) {}
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Wait for this content to replace the dashboard. Its original toolbar
                    // can briefly expose a different "Watch tutorial" node on first launch.
                    inst.waitForIdleSync()
                    visible("Watch overview")
                    ui.waitForIdle(250, 5000)
                    click("Watch tutorial · Earlier version")
                    click("Cancel")
                    click("Watch tutorial · Earlier version")
                    visible("Watch on YouTube")
                    assertTrue(opened.isEmpty())
                    click("Watch on YouTube")
                    expectLink(Tutorial.GESTURE)
                    click("Watch overview")
                    expectLink(Tutorial.WHATS_NEW_1_2_0)
                    click("Watch tutorial")
                    expectLink(Tutorial.DEBUGGER)
                    click("Earlier version · Layout may differ")
                    expectLink(Tutorial.OMNI_CHAT)
                    click("Earlier version · Semantic Automation")
                    expectLink(Tutorial.RECORD_WITH_ASSISTANCE)
                    assertTrue(opened.isEmpty())
                }
            }
        } finally {
            val restore = cache.edit().putString("catalog", before)
            if (checked == 0L) restore.remove("checked") else restore.putLong("checked", checked)
            restore.commit()
        }
    }
}

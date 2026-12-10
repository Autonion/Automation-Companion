package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.FlowGraphTraversal
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionState
import com.autonion.automationcompanion.features.flow_automation.engine.executors.ScreenMLNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import kotlinx.coroutines.Dispatchers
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
        serviceInfo = serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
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

    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        fail("Fixture did not reach expected state: ${automation.windows.map { it.title }}")
    }

    private fun taps(value: Int) = fixtureRoot?.findAccessibilityNodeInfosByText("Taps $value")?.isNotEmpty() == true

    @Test fun missingTargetConditionRechecksOnlyUntilTheFirstMatchOrLimit() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        awaitRecorderTestService(automation)
        fun swipes(value: Int) = fixtureRoot?.findAccessibilityNodeInfosByText("Swipes $value")?.isNotEmpty() == true
        open(revealAfterSwipes = 0)
        val selector = RecorderWindow.scan(pkg).controls.single { it.selector.text == "Bookmarks" }.selector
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

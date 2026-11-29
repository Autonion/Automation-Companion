package com.autonion.automationcompanion.features.flow_automation.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.engine.executors.VisualTriggerNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.visual_trigger.core.VisionFrame
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import com.autonion.automationcompanion.features.visual_trigger.models.VisionRegion
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VisualRepeatTest {
    private val start = StartNode(id = "start")
    private val image = VisualTriggerNode(id = "image", outputContextKey = "target")
    private val swipe = GestureNode(id = "swipe")
    private val end = DelayNode(id = "end", delayMs = 0)
    private val context = FlowContext()

    private fun edge(from: FlowNode, to: FlowNode, condition: EdgeCondition? = null, failure: Boolean = false) =
        FlowEdge(fromNodeId = from.id, toNodeId = to.id, condition = condition, isFailurePath = failure)

    private fun graph(loop: RepeatNode?, vararg branches: FlowEdge): FlowGraph {
        val entry = if (loop == null) listOf(edge(start, image)) else listOf(edge(start, loop), edge(loop, image))
        return FlowGraph(name = "Image check", nodes = listOfNotNull(start, loop, image, swipe, end),
            edges = entry + branches)
    }

    private fun executor(frame: () -> Bitmap?) = VisualTriggerNodeExecutor(object : FlowCaptureFrames {
        override suspend fun captureFrame(timeoutMs: Long) = frame()
        override suspend fun <T> withLatestFrame(timeoutMs: Long, block: (VisionFrame) -> T): T? =
            error("Static scans should use captureFrame")
    })

    private suspend fun withTemplate(run: suspend (Bitmap, String) -> Unit) {
        val target = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        val file = File.createTempFile("flow-target", ".png", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            val canvas = Canvas(target)
            canvas.drawColor(Color.BLACK)
            canvas.drawCircle(18f, 19f, 15f, Paint().apply { color = Color.GREEN })
            canvas.drawRect(17f, 10f, 27f, 22f, Paint().apply { color = Color.WHITE })
            file.outputStream().use { assertTrue(target.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            run(target, file.absolutePath)
        } finally {
            file.delete()
            target.recycle()
        }
    }

    private fun frame() = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }

    @Test fun absentThenPresentSwipesOnceAndStopsOnTheMatch() = runBlocking {
        withTemplate { target, path ->
            for (legacy in listOf(false, true)) {
                val loop = RepeatNode(repeatCount = 0)
                val flow = graph(loop,
                    if (legacy) edge(image, swipe, failure = true)
                    else edge(image, swipe, EdgeCondition.IfNotImageFound("target")),
                    edge(swipe, image), edge(image, end, EdgeCondition.StopExecution))
                var swipes = 0
                var scans = 0
                val scanner = executor {
                    frame().also { if (swipes > 0) Canvas(it).drawBitmap(target, 50f, 70f, null) }
                }
                val visual = image.copy(templateImagePath = path, searchRegionWidth = 160, searchRegionHeight = 160)
                val passes = mutableListOf<Long>()
                val traversal = FlowGraphTraversal(flow, context, executeNode = { node ->
                    when (node) {
                        image -> {
                            scans++
                            scanner.execute(visual, context)
                        }
                        swipe -> {
                            swipes++
                            assertEquals(false, context.getBoolean("target_found"))
                            assertFalse(context.contains("target_x"))
                            NodeResult.Success
                        }
                        end -> error("A Stop Execution destination must never run")
                        else -> NodeResult.Success
                    }
                }, onIteration = { _, iteration -> passes.add(iteration) })
                assertEquals(FlowExecutionState.Completed, withTimeout(5_000) { traversal.run(start) })
                assertEquals(listOf(1L, 2L), passes)
                assertEquals(2, scans)
                assertEquals(1, swipes)
                assertEquals(true, context.getBoolean("target_found"))
            }
        }
    }

    @Test fun detectOnlyMissAndUnavailableFrameHaveDifferentOutcomes() = runBlocking {
        withTemplate { _, path ->
            val region = VisionRegion(1, 0, 0, 40, 40, path, color = Color.GREEN)
            val preset = VisionPreset(name = "Absent", regions = listOf(region))
            val visual = image.copy(visionPresetJson = Json.encodeToString(preset))
            context.put("target_x", 40)
            assertEquals(NodeResult.NoImageMatch("target"), executor(::frame).execute(visual, context))
            assertEquals(false, context.getBoolean("target_found"))
            assertFalse(context.contains("target_x"))
            assertTrue(executor { null }.execute(visual, context) is NodeResult.Failure)
            assertFalse(context.contains("target_found"))
        }
    }

    @Test fun retriesResetPerVisitAndBackEdgeConsumesOnePass() = runBlocking {
        val loop = RepeatNode(repeatCount = 3, delayBetweenMs = 30)
        val flow = graph(loop, edge(image, end, EdgeCondition.Retry(2, 0)),
            edge(image, swipe, failure = true), edge(swipe, image))
        val visits = mutableListOf<String>()
        val passStarts = mutableListOf<Long>()
        val traversal = FlowGraphTraversal(flow, context, executeNode = { node ->
            visits.add(node.id)
            if (node == image) NodeResult.NoImageMatch("target") else NodeResult.Success
        }, onIteration = { _, _ -> passStarts.add(android.os.SystemClock.elapsedRealtime()) })
        assertEquals(FlowExecutionState.Completed, withTimeout(3_000) { traversal.run(start) })
        assertEquals(listOf(start.id, loop.id) + List(3) { listOf("image", "image", "image", "swipe") }.flatten(), visits)
        assertEquals(3, passStarts.size)
        assertTrue(passStarts.zipWithNext().all { (a, b) -> b - a >= loop.delayBetweenMs })
    }

    @Test fun scanErrorsUseOnlyFailureRoutingInsideAndOutsideRepeat() = runBlocking {
        for (loop in listOf(null, RepeatNode(repeatCount = 1))) {
            val miss = edge(image, swipe, EdgeCondition.IfNotImageFound("target"))
            val failure = edge(image, end, failure = true)
            for (recover in listOf(true, false)) {
                val flow = if (recover) graph(loop, miss, failure) else graph(loop, miss)
                var handled = false
                val traversal = FlowGraphTraversal(flow, context, executeNode = { node ->
                    when (node) {
                        image -> NodeResult.Failure("No capture")
                        swipe -> error("A capture error must not select the no-match edge")
                        end -> { handled = true; NodeResult.Success }
                        else -> NodeResult.Success
                    }
                })
                val expected = if (recover) FlowExecutionState.Completed else FlowExecutionState.Error(image.id, "No capture")
                assertEquals(expected, traversal.run(start))
                assertEquals(recover, handled)
            }
        }
    }

    @Test fun unhandledMissEndsEachPassWithoutRunningSuccessGesture() = runBlocking {
        val flow = graph(RepeatNode(repeatCount = 2), edge(image, swipe))
        var scans = 0
        val traversal = FlowGraphTraversal(flow, context, executeNode = { node ->
            when (node) {
                image -> {
                    scans++
                    NodeResult.NoImageMatch("target")
                }
                swipe -> error("An unconditional success gesture needs a match")
                else -> NodeResult.Success
            }
        })
        assertEquals(FlowExecutionState.Completed, withTimeout(3_000) { traversal.run(start) })
        assertEquals(2, scans)
    }

    @Test fun manualStopCancelsAnInfiniteRepeat() = runBlocking {
        val loop = RepeatNode(repeatCount = 0)
        val body = DelayNode(delayMs = 60_000)
        val flow = FlowGraph(name = "Manual stop", nodes = listOf(start, loop, body),
            edges = listOf(edge(start, loop), edge(loop, body)))
        val engine = FlowExecutionEngine(InstrumentationRegistry.getInstrumentation().targetContext)
        engine.execute(flow, this)
        try {
            withTimeout(3_000) {
                while ((engine.state.value as? FlowExecutionState.Running)?.currentNodeId != body.id) delay(5)
            }
        } finally {
            engine.stop()
        }
        coroutineContext[Job]!!.children.toList().joinAll()
        assertEquals(FlowExecutionState.Stopped, engine.state.value)
    }
}

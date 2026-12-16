package com.autonion.automationcompanion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.data.FlowRepository
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.semantic_automation.ui.SemanticAutomationActivity
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlowRunIsolationTest {
    private fun graph(next: FlowNode): FlowGraph {
        val start = StartNode()
        return FlowGraph(name = "Run isolation test", nodes = listOf(start, next),
            edges = listOf(FlowEdge(fromNodeId = start.id, toNodeId = next.id)))
    }

    @Test fun stopAndErrorStayBoundToTheRunThatProducedThem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = FlowRepository(context)
        val delay = DelayNode(delayMs = 15_000L)
        val invalid = LaunchAppNode(appPackageName = "com.autonion.test.uninstalled")
        val a = graph(delay)
        val b = graph(invalid)
        val events = LocalBroadcastManager.getInstance(context)
        val prefix = "com.autonion.automationcompanion.flow.STATE_"
        val queue = LinkedBlockingQueue<Intent>()
        val listener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val isA = FlowExecutionService.matches(intent, a.id)
                val isB = FlowExecutionService.matches(intent, b.id)
                assertTrue(isA xor isB)
                when (intent.action) {
                    prefix + "RUNNING" -> if (intent.getStringExtra("node_id") == delay.id) queue.add(intent)
                    prefix + "STOPPED" -> { assertTrue(isA); queue.add(intent) }
                    prefix + "ERROR" -> { assertTrue(isB); queue.add(intent) }
                }
            }
        }
        val activity = ActivityScenario.launch(SemanticAutomationActivity::class.java)
        events.registerReceiver(listener, IntentFilter().apply {
            for (suffix in listOf("RUNNING", "STOPPED", "ERROR")) addAction(prefix + suffix)
        })
        try {
            repo.save(a)
            repo.save(b)
            activity.onActivity { host ->
                assertTrue(FlowExecutionService.start(host, a.id))
                assertFalse(FlowExecutionService.start(host, b.id))
            }
            val active = requireNotNull(queue.poll(10, TimeUnit.SECONDS))
            assertEquals(prefix + "RUNNING", active.action)
            activity.onActivity { host ->
                FlowExecutionService.stop(host, b.id)
                FlowExecutionService.stop(host, a.id)
            }
            assertEquals(prefix + "STOPPED", queue.poll(10, TimeUnit.SECONDS)?.action)
            activity.onActivity { host ->
                assertTrue(FlowExecutionService.start(host, b.id))
                assertFalse(FlowExecutionService.matches(active, a.id))
            }
            val error = requireNotNull(queue.poll(10, TimeUnit.SECONDS))
            assertEquals(prefix + "ERROR", error.action)
            assertEquals(invalid.id, error.getStringExtra("node_id"))
        } finally {
            events.unregisterReceiver(listener)
            activity.onActivity { host ->
                FlowExecutionService.stop(host, a.id)
                FlowExecutionService.stop(host, b.id)
            }
            activity.close()
            repo.delete(a.id)
            repo.delete(b.id)
        }
    }
}

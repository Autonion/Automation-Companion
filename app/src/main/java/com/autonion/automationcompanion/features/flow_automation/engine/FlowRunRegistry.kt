package com.autonion.automationcompanion.features.flow_automation.engine

import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FlowRun(val flowId: String, val runId: String = UUID.randomUUID().toString())

/**
 * One in-process service slot. Reserve it before Android delivers the start intent,
 * keep it while cancelling, and release it only after the execution job has joined.
 * A delayed permission grant may restart its own flow only until another run begins.
 */
internal class FlowRunRegistry {
    private val current = MutableStateFlow<FlowRun?>(null)
    val activeRun = current.asStateFlow()
    private var recovery: FlowRun? = null

    @Synchronized
    fun reserve(flowId: String, recoverRunId: String? = null): FlowRun? {
        if (flowId.isBlank() || current.value != null) return null
        if (recoverRunId != null && recovery != FlowRun(flowId, recoverRunId)) return null
        recovery = null
        return FlowRun(flowId).also { current.value = it }
    }

    fun matches(flowId: String, runId: String?): Boolean {
        val run = current.value ?: return false
        return run.flowId == flowId && run.runId == runId
    }

    @Synchronized
    fun release(run: FlowRun, allowRecovery: Boolean = false) {
        if (current.value != run) return
        recovery = if (allowRecovery) run else null
        current.value = null
    }
}

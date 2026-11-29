package com.autonion.automationcompanion.features.flow_automation.engine

import android.content.Intent
import androidx.annotation.MainThread

/** Connects a node's Done button to its running overlay service on the app's main thread. */
@MainThread
internal class FlowOverlaySession(private val onDone: (saveResult: (Intent) -> Unit) -> Boolean) {
    fun attach(nodeId: String?) {
        detach()
        if (nodeId != null) active[nodeId] = this
    }

    fun detach() {
        active.values.remove(this)
    }

    companion object {
        private val active = mutableMapOf<String, FlowOverlaySession>()

        fun finish(nodeId: String, saveResult: (Intent) -> Unit): Boolean {
            val session = active[nodeId] ?: return true
            if (!session.onDone(saveResult)) return false
            session.detach()
            return true
        }
    }
}

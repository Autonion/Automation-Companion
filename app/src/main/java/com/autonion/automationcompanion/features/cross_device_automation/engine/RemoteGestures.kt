package com.autonion.automationcompanion.features.cross_device_automation.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class GestureType { SINGLE_TAP, DOUBLE_TAP, LONG_PRESS }

sealed class DesktopAction {
    data class SendKey(val keyName: String) : DesktopAction()
}

/** One recognizer per mapped button. Android sends repeated DOWN events while a key is held. */
internal class RemoteGestures(
    private val scope: CoroutineScope,
    private val actions: Map<GestureType, DesktopAction>,
    private val send: (DesktopAction) -> Unit
) {
    private var down = false
    private var second = false
    private var held = false
    private var hold: Job? = null
    private var single: Job? = null

    fun press() {
        if (down) return
        down = true
        held = false
        second = single != null
        single?.cancel()
        single = null
        val action = actions[GestureType.LONG_PRESS] ?: return
        hold = scope.launch {
            delay(500)
            held = true
            send(action)
        }
    }

    fun release() {
        if (!down) return
        down = false
        hold?.cancel()
        hold = null
        if (held) return
        if (second) {
            actions[GestureType.DOUBLE_TAP]?.let(send)
        } else if (GestureType.DOUBLE_TAP in actions) {
            single = scope.launch {
                delay(300)
                single = null
                actions[GestureType.SINGLE_TAP]?.let(send)
            }
        } else {
            actions[GestureType.SINGLE_TAP]?.let(send)
        }
    }

    fun cancel() {
        single?.cancel()
        single = null
        hold?.cancel()
        hold = null
        down = false
    }
}

internal interface RemoteTarget {
    fun connected(): Boolean
    fun sendKey(key: String): Boolean
}

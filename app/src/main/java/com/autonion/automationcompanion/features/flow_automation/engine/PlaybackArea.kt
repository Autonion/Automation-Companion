package com.autonion.automationcompanion.features.flow_automation.engine

import android.view.View
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Scoped to a single execution. Never exempt any window from RecorderWindow's checks. */
internal class PlaybackArea(val controls: () -> View?) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PlaybackArea>
}

/** Keep the bar out of a fresh image or physical gesture, including its Android hit test. */
internal suspend fun <T> clearPlaybackArea(block: suspend () -> T): T {
    val owner = currentCoroutineContext()[PlaybackArea] ?: return block()
    var hidden: View? = null
    try {
        withContext(Dispatchers.Main.immediate) {
            owner.controls()?.takeIf { it.visibility == View.VISIBLE }?.let {
                hidden = it
                it.visibility = View.INVISIBLE
            }
        }
        if (hidden != null) delay(70) // Allow the compositor and interactive window list to settle.
        return block()
    } finally {
        if (hidden != null) withContext(NonCancellable + Dispatchers.Main.immediate) {
            if (hidden === owner.controls()) hidden?.visibility = View.VISIBLE
        }
    }
}

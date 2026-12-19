package com.autonion.automationcompanion.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.math.abs

private class AmbientMotion {
    val interactions = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    var resumed by mutableStateOf(false)
    var powerSave by mutableStateOf(false)
}

private val LocalAmbientMotion = staticCompositionLocalOf<AmbientMotion?> { null }

/** Share one input observer between the screen and its floating controls. */
@Composable
internal fun AmbientMotionBox(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    // Standalone activities also use AuroraBackground outside the chat scaffold.
    if (LocalAmbientMotion.current != null) {
        Box(modifier, content = content)
        return
    }

    val context = LocalContext.current
    val motion = remember { AmbientMotion() }
    LifecycleResumeEffect(context) {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                motion.powerSave = power.isPowerSaveMode
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        motion.powerSave = power.isPowerSaveMode
        motion.resumed = true
        onPauseOrDispose {
            motion.resumed = false
            context.unregisterReceiver(receiver)
        }
    }

    CompositionLocalProvider(LocalAmbientMotion provides motion) {
        Box(
            modifier.onPreviewKeyEvent {
                motion.interactions.tryEmit(Unit)
                false
            }.pointerInput(motion) {
                awaitPointerEventScope {
                    while (true) {
                        // Observe before children consume the event. Leave scrolling and taps alone.
                        when (awaitPointerEvent(PointerEventPass.Initial).type) {
                            PointerEventType.Press, PointerEventType.Release, PointerEventType.Scroll ->
                                motion.interactions.tryEmit(Unit)
                        }
                    }
                }
            },
            content = content
        )
    }
}

/** Run a finite, system-duration-scaled cycle on entry, resume and interaction.
 * Ignore additional touches mid-cycle so a scroll never rewinds or queues up animations.
 */
@Composable
internal fun rememberAmbientTime(durationMillis: Int, saverMillis: Int = 0): State<Float> {
    val motion = checkNotNull(LocalAmbientMotion.current)
    val active = motion.resumed && LocalWindowInfo.current.isWindowFocused
    val duration = when {
        !active -> 0
        motion.powerSave -> saverMillis
        else -> durationMillis
    }
    val time = remember { Animatable(0f) }
    LaunchedEffect(motion, duration) {
        time.snapTo(0f)
        if (duration == 0) return@LaunchedEffect
        motion.interactions.onStart { emit(Unit) }.collect {
            if (!time.isRunning) launch {
                time.snapTo(0f)
                time.animateTo(durationMillis.toFloat(), tween(duration, easing = LinearEasing))
            }
        }
    }
    return time.asState()
}

/** Return to the original position with zero velocity and stay there after the cycle. */
internal fun ambientPulse(elapsedMillis: Float, halfCycleMillis: Int): Float {
    val fraction = 1f - abs(elapsedMillis - halfCycleMillis) / halfCycleMillis
    return FastOutSlowInEasing.transform(fraction.coerceIn(0f, 1f))
}

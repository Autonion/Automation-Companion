package com.autonion.automationcompanion.automation.actions.volume

import android.media.AudioManager
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.models.RingerMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class VolumeControl(val label: String, val parameter: String, val stream: Int) {
    RING("Ring", "ring_volume", AudioManager.STREAM_RING),
    MEDIA("Media", "media_volume", AudioManager.STREAM_MUSIC),
    ALARM("Alarm", "alarm_volume", AudioManager.STREAM_ALARM),
    // Apply mode last. Setting the ring stream can itself change the ringer mode.
    MODE("Ringer", "ringer_mode", -1);

    fun display(value: Int): String = if (this != MODE) value.toString() else when (value) {
        AudioManager.RINGER_MODE_SILENT -> "silent"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        AudioManager.RINGER_MODE_NORMAL -> "normal"
        else -> "unknown"
    }
}

private fun RingerMode.index() = when (this) {
    RingerMode.NORMAL -> AudioManager.RINGER_MODE_NORMAL
    RingerMode.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
    RingerMode.SILENT -> AudioManager.RINGER_MODE_SILENT
}

internal fun AutomationAction.SetVolume.levels() = mapOf(
    VolumeControl.RING to ring, VolumeControl.MEDIA to media,
    VolumeControl.ALARM to alarm, VolumeControl.MODE to ringerMode.index()
)

// A desktop rule can intentionally name just one stream. Never fill the others with defaults.
internal fun desktopLevels(parameters: Map<String, String>): Map<VolumeControl, Int> {
    val levels = mutableMapOf<VolumeControl, Int>()
    for (control in VolumeControl.entries) {
        val raw = parameters[control.parameter]?.trim() ?: continue
        levels[control] = if (control == VolumeControl.MODE) {
            RingerMode.entries.find { it.name.equals(raw, ignoreCase = true) }?.index()
        } else {
            raw.toIntOrNull()?.takeIf { it >= 0 }
        } ?: return emptyMap()
    }
    return levels
}

internal interface VolumeDevice {
    fun range(control: VolumeControl): IntRange
    fun read(control: VolumeControl): Int
    fun write(control: VolumeControl, index: Int)
}

internal data class VolumeResult(
    val matches: Boolean,
    val detail: String,
    val retry: Map<VolumeControl, Int> = emptyMap()
)

/** All callers share one transaction so another rule can't interleave its writes with our readback. */
internal class VolumeVerifier(private val settle: suspend () -> Unit = { delay(250) }) {
    private val lock = Mutex()

    suspend fun apply(device: VolumeDevice, requested: Map<VolumeControl, Int>): VolumeResult = lock.withLock {
        if (requested.isEmpty() || requested.values.any { it < 0 }) {
            return@withLock VolumeResult(false, "Missing or invalid volume settings")
        }
        val errors = mutableMapOf<VolumeControl, String>()
        val limits = mutableMapOf<VolumeControl, Int>()
        for (control in VolumeControl.entries) {
            val goal = requested[control] ?: continue
            try {
                val target = goal.coerceIn(device.range(control))
                if (goal != target) limits[control] = target
                if (device.read(control) != target) device.write(control, target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                errors[control] = "access denied"
            } catch (_: RuntimeException) {
                errors[control] = "unavailable"
            }
        }

        fun readBack() = requested.keys.associateWith { control ->
            try {
                device.read(control)
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                null
            }
        }
        settle()
        var actual = readBack()
        if (actual != requested && errors.isEmpty() && limits.isEmpty()) {
            // Android may update a route asynchronously. Don't repeat a write over a user's change.
            settle()
            actual = readBack()
        }
        val details = requested.entries.joinToString(" · ") { (control, goal) ->
            val observed = actual[control]
            val reason = errors[control] ?: limits[control]?.let { "device limit $it" }
            val target = control.display(goal)
            val value = observed?.let(control::display) ?: "unverified"
            val result = if (observed == goal && reason == null) value else "wanted $target, got $value"
            "${control.label} $result" + (reason?.let { " ($it)" } ?: "")
        }
        // Only offer supported, unconfirmed controls. Never replay the rest of the automation.
        val retry = requested.filter { (control, goal) ->
            control !in limits && control !in errors && actual[control] != null && actual[control] != goal
        }
        VolumeResult(errors.isEmpty() && limits.isEmpty() && actual == requested, details, retry)
    }
}

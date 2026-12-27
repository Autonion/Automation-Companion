package com.autonion.automationcompanion.features.cross_device_automation.engine

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.annotation.MainThread
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One user-started session shared by the Accessibility and screen-off input paths. */
object HardwareButtonMapper {
    private const val TAG = "HardwareButtonMapper"
    private val main = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()
    private val _isStarting = MutableStateFlow(false)
    val isStarting = _isStarting.asStateFlow()
    // A toast shown while locked is easy to miss. Keep the reason until the next
    // start, even if Cross-Device has already reconnected in the meantime.
    private val _lastStopReason = MutableStateFlow<String?>(null)
    val lastStopReason = _lastStopReason.asStateFlow()

    private class Session(
        val app: Context,
        val mappings: Map<Pair<Int, GestureType>, DesktopAction>,
        val target: RemoteTarget,
        val persist: Boolean,
        val screenOff: Boolean
    ) {
        var audio: RemoteScreenOff? = null
        val id = UUID.randomUUID().toString()
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val buttons = mutableMapOf<Int, RemoteGestures>()
    }

    private var session: Session? = null
    val currentMappings get() = session?.mappings.orEmpty()
    internal val audioPlaying get() = session?.audio?.playing == true

    fun screenOffEnabled(context: Context) = context
        .getSharedPreferences("HardwareRemotePrefs", Context.MODE_PRIVATE)
        .getBoolean("screenOff", true)

    @MainThread
    fun activate(
        context: Context, mappings: Map<Pair<Int, GestureType>, DesktopAction>, screenOff: Boolean
    ): Boolean {
        val network = CrossDeviceAutomationManager.getInstance(context).networkingManager
        return start(context, mappings, network.remoteTarget(), persist = true, screenOff = screenOff)
    }

    @MainThread
    internal fun start(
        context: Context, mappings: Map<Pair<Int, GestureType>, DesktopAction>,
        target: RemoteTarget, persist: Boolean = false, screenOff: Boolean = false
    ): Boolean {
        val app = context.applicationContext
        val reason = when {
            session != null -> "Stop the current remote before starting another."
            mappings.isEmpty() || mappings.any { (binding, action) ->
                binding.first != KeyEvent.KEYCODE_VOLUME_UP && binding.first != KeyEvent.KEYCODE_VOLUME_DOWN ||
                    action !is DesktopAction.SendKey || action.keyName.isBlank()
            } -> "Map at least one volume button first."
            !AccessibilityRouter.isServiceConnected() -> "Connect Autonion Accessibility first."
            !target.connected() -> "Connect an unlocked desktop in Cross-Device Automation first."
            else -> null
        }
        if (reason != null) {
            Toast.makeText(app, reason, Toast.LENGTH_LONG).show()
            return false
        }
        val current = Session(app, mappings.toMap(), target, persist, screenOff && mappings.keys.any { it.second == GestureType.SINGLE_TAP })
        session = current
        _lastStopReason.value = null
        _isStarting.value = true
        return try {
            HardwareRemoteForegroundService.start(app, current.id)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Remote start rejected", e)
            finish(current, "Android couldn’t start Hardware Remote.")
            false
        }
    }

    @MainThread
    internal fun pending(id: String) = session?.id == id && _isStarting.value

    internal fun usesAudio(id: String) = session?.let { it.id == id && it.screenOff } == true

    private fun dispatch(current: Session, action: DesktopAction) {
        if (session !== current || !_isActive.value || action !is DesktopAction.SendKey) return
        val sent = try {
            current.target.connected() && current.target.sendKey(action.keyName)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Remote command failed", e)
            false
        }
        if (!sent) finish(current, "Couldn’t reach the desktop. Hardware Remote stopped.")
    }

    @MainThread
    internal fun ready(id: String) {
        val current = session?.takeIf { it.id == id } ?: return
        if (!AccessibilityRouter.isServiceConnected() || !current.target.connected()) {
            finish(current, "Hardware Remote lost its connection.")
            return
        }
        for (code in current.mappings.keys.map { it.first }.distinct()) {
            val gestures = current.mappings.filterKeys { it.first == code }.mapKeys { it.key.second }
            current.buttons[code] = RemoteGestures(current.scope, gestures) { action ->
                dispatch(current, action)
            }
        }
        if (current.screenOff) {
            val single = current.mappings.filterKeys { it.second == GestureType.SINGLE_TAP }.mapKeys { it.key.first }
            val remote = RemoteScreenOff(
                current.app, single.keys,
                tap = { code -> single[code]?.let { dispatch(current, it) } },
                failed = { finish(current, "Screen-off controls failed. Hardware Remote stopped.") }
            )
            // Assign before startup so a partial failure is cleaned up by serviceStopped.
            current.audio = remote
            remote.start()
        }
        if (!current.target.connected()) {
            finish(current, "Desktop disconnected. Hardware Remote stopped.")
            return
        }
        if (current.persist) saveMappings(current.app, current.mappings, current.screenOff)
        _isActive.value = true
        _isStarting.value = false
    }

    /** The network listener can run on an IO thread. Serialize teardown with key dispatch. */
    fun checkConnection() {
        main.launch {
            val current = session ?: return@launch
            if (!current.target.connected()) finish(current, "Desktop disconnected. Hardware Remote stopped.")
        }
    }

    fun deactivate() {
        main.launch { session?.let { finish(it) } }
    }

    @MainThread
    internal fun serviceStopped(id: String, error: String? = null) {
        session?.takeIf { it.id == id }?.let { finish(it, error, stopService = false) }
    }

    private fun finish(current: Session, error: String? = null, stopService: Boolean = true) {
        if (current !== session) return
        session = null
        current.scope.cancel()
        current.audio?.close()
        current.audio = null
        _lastStopReason.value = error
        _isActive.value = false
        _isStarting.value = false
        if (stopService) HardwareRemoteForegroundService.stop(current.app)
        if (error != null) {
            Log.i(TAG, error)
            Toast.makeText(current.app, error, Toast.LENGTH_LONG).show()
        }
    }

    @MainThread
    fun onKeyEvent(event: KeyEvent): Boolean {
        val current = session ?: return false
        if (!_isActive.value) return false
        val button = current.buttons[event.keyCode] ?: return false
        if (!current.target.connected()) {
            finish(current, "Desktop disconnected. Hardware Remote stopped.")
            return false
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0 && current.audio?.directPress(event.keyCode) != false) {
                button.press()
            }
            KeyEvent.ACTION_UP -> if (event.isCanceled) button.cancel() else button.release()
            else -> return false
        }
        return true
    }

    fun saveMappings(
        context: Context, mappings: Map<Pair<Int, GestureType>, DesktopAction>,
        screenOff: Boolean = screenOffEnabled(context)
    ) {
        val prefs = context.getSharedPreferences("HardwareRemotePrefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        editor.clear()
        editor.putBoolean("screenOff", screenOff)
        for ((key, action) in mappings) {
            val keyCode = key.first
            val gesture = key.second.name
            if (action is DesktopAction.SendKey) {
                editor.putString("${keyCode}|${gesture}", action.keyName)
            }
        }
        editor.apply()
        Log.d(TAG, "Saved ${mappings.size} mappings to prefs")
    }

    fun loadMappings(context: Context): Map<Pair<Int, GestureType>, DesktopAction> {
        val prefs = context.getSharedPreferences("HardwareRemotePrefs", Context.MODE_PRIVATE)
        val loadedMappings = mutableMapOf<Pair<Int, GestureType>, DesktopAction>()
        for (key in prefs.all.keys) {
            val parts = key.split("|", limit = 2)
            if (parts.size == 2) {
                val keyCode = parts[0].toIntOrNull()
                val gesture = try { GestureType.valueOf(parts[1]) } catch (e: Exception) { null }
                val actionString = prefs.getString(key, null)
                if (keyCode != null && gesture != null && actionString != null) {
                    loadedMappings[Pair(keyCode, gesture)] = DesktopAction.SendKey(actionString)
                }
            }
        }
        Log.d(TAG, "Loaded ${loadedMappings.size} mappings from prefs")
        return loadedMappings
    }
}

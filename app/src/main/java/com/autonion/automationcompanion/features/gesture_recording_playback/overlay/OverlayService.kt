package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import com.autonion.automationcompanion.features.gesture_recording_playback.models.swipeDirection

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.PendingIntent
import com.autonion.automationcompanion.core.ui.PlaybackLiveUpdates
import com.autonion.automationcompanion.core.ui.PlaybackPreferences
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlaySession
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.PresetManager
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.SettingsManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

class OverlayService : Service() {
    private val bus by lazy { LocalBroadcastManager.getInstance(this) }
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private lateinit var windows: RecorderWindows
    private var state = RecorderState()
    private var preset: String? = null
    private var nodeId: String? = null
    private var returnTask: Int? = null
    private var saved: List<Action> = emptyList()
    private var playbackId: android.net.Uri? = null
    private var stepCount = 0
    private val live by lazy {
        PlaybackLiveUpdates(this, NOTIFICATION_ID, NOTIFICATION_CHANNEL_ID, "Gesture playback") { compact ->
            if (state.playing) {
                state.compactPlayback = compact
                render()
            }
        }
    }
    private var retryClose = false
    private var review = false
    private var welcome = false
    private var loaded = false
    private val flowOverlay = FlowOverlaySession { deliver ->
        when {
            state.sheet == Sheet.TIMING && !applyTiming() -> false
            review -> {
                state.minimized = false
                sheet(Sheet.REVIEW)
                false
            }
            state.playing -> false
            else -> save(close = true, deliver = deliver)
        }
    }

    private val playbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!state.playing) return
            when (intent.action) {
                ACTION_PROGRESS -> {
                    state.loop = intent.getIntExtra(EXTRA_CURRENT_LOOP, 1)
                    state.step = intent.getIntExtra(EXTRA_CURRENT_STEP, 1)
                    windows.progress(state)
                    live.update(playbackText(), playbackChip())
                }
                ACTION_STOP, "PLAYBACK_STOPPED" -> finishPlayback(
                    intent.getBooleanExtra(EXTRA_FINISHED, false), intent.getStringExtra(EXTRA_STOP_REASON))
            }
        }
    }

    private fun recorderNotification() = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
        .setContentTitle("Autonion")
        .setContentText("Gesture recorder is open")
        .setSmallIcon(R.drawable.ic_notification)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .build()

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.overlay_permission))
            stopSelf()
            return
        }
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(NOTIFICATION_CHANNEL_ID, "Overlay Service", NotificationManager.IMPORTANCE_LOW)
            )
        }
        startForeground(NOTIFICATION_ID, recorderNotification())
        windows = RecorderWindows(this, ::edit, ::select, ::resize)
        windows.attach()
        bus.registerReceiver(playbackReceiver, IntentFilter(ACTION_STOP).apply {
            addAction("PLAYBACK_STOPPED")
            addAction(ACTION_PROGRESS)
        })
        scope.launch {
            AccessibilityRouter.isConnected.dropWhile { !it }.collect { connected ->
                if (!connected && loaded) {
                    if (state.playing) {
                        broadcast(ACTION_STOP)
                        endUpdates()
                        render()
                    }
                    // Editing and saving remain available. Never resume playback on reconnect.
                    val message = "Accessibility disconnected. You can save your edits. Playback needs Accessibility."
                    if (state.sheet != null) toast(message)
                    else windows.hint("Accessibility disconnected", "Save your edits before reconnecting.", Glyph.Alert)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || !::windows.isInitialized) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action == STOP_FROM_NOTIFICATION) {
            if (state.playing && playbackId != null && intent.data == playbackId) select(R.id.btnStop)
            if (!loaded) stopSelf()
            return START_NOT_STICKY
        }
        val flow = intent.getBooleanExtra(FlowOverlayContract.EXTRA_FLOW_MODE, false)
        val id = intent.getStringExtra(FlowOverlayContract.EXTRA_FLOW_NODE_ID).takeIf { flow }
        val name = intent.getStringExtra(EXTRA_PRESET_NAME).takeUnless { flow }
        if (id == null && name == null) {
            if (!loaded) stopSelf()
            return START_NOT_STICKY
        }
        if (loaded && (state.playing || saved != ActionManager.getActions() || state.sheet == Sheet.TIMING)) {
            toast("Finish the current recording first.")
            return START_NOT_STICKY
        }
        val actions: List<Action> = try {
            if (name != null) PresetManager.loadPreset(this, name)
            else intent.getStringExtra("EXTRA_FLOW_GESTURE_JSON")?.takeIf { it.isNotEmpty() }
                ?.let { Json.decodeFromString<List<Action>>(it) }.orEmpty()
        } catch (_: Exception) {
            toast("Couldn’t open the recorded gestures.")
            if (!loaded) stopSelf()
            return START_NOT_STICKY
        }
        nodeId = id
        returnTask = intent.getIntExtra(FlowOverlayContract.EXTRA_EDITOR_TASK, -1).takeIf { it >= 0 }
        preset = name
        flowOverlay.attach(id)
        ActionManager.loadActions(actions)
        val screen = GestureScreen.current(this)
        // Bind legacy pixels once without marking the preset as edited.
        saved = actions.map { if (it.screen == null) screen.fit(it) else it }
        review = false
        welcome = SettingsManager.needsLabelHint(this)
        state = RecorderState(
            interacting = actions.isNotEmpty(),
            labels = !SettingsManager.isCompactMode(this),
            showMarkers = SettingsManager.isShowPreviousGestures(this),
            loops = SettingsManager.getLoopCount(this).coerceAtLeast(0)
        )
        loaded = true
        windows.refresh()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::windows.isInitialized) windows.refresh()
    }

    private fun resize(screen: GestureScreen) {
        if (!loaded) return
        if (ActionManager.fit(screen)) {
            review = true
            if (state.playing) {
                endUpdates()
                broadcast(ACTION_STOP)
            }
            if (state.sheet == Sheet.MORE) state.sheet = null
        }
        render()
        if (welcome && state.sheet == null && !state.adding) {
            windows.welcome()
        }
    }

    private fun render() {
        if (review && !state.minimized && state.sheet == null) state.sheet = Sheet.REVIEW
        windows.render(state, preset, saved.isNotEmpty() || ActionManager.getActions().isNotEmpty())
    }

    private fun select(id: Int) {
        welcome = false
        if (state.playing) {
            if (id == R.id.btnStop) {
                broadcast(ACTION_STOP)
                finishPlayback(false)
            }
            return
        }
        when (id) {
            R.id.btnAdd -> {
                state.adding = true
                state.interacting = false
                render()
                windows.hint("Add a marker", "Pick a tool to start.", Glyph.Add)
            }
            R.id.btnAddClick -> add(ActionType.CLICK, ACTION_CLICK_ADDED)
            R.id.btnAddLongClick -> add(ActionType.LONG_CLICK, ACTION_LONG_CLICK_ADDED)
            R.id.btnAddSwipe -> add(ActionType.SWIPE, ACTION_SWIPE_ADDED)
            R.id.btnUndoMarker -> {
                state.sheet = null
                ActionManager.undo()
                render()
                markerHint()
            }
            R.id.btnBack -> {
                state.adding = false
                if (SettingsManager.needsLabelHint(this)) labels(false)
                render()
            }
            R.id.btnToggleInput -> {
                state.interacting = state.editing
                if (!state.interacting) state.showMarkers = true
                render()
                if (state.interacting) windows.hint("App controls active", "Tap Edit to move markers again.", Glyph.Hand)
            }
            R.id.btnPlay -> play()
            R.id.layoutLoopCount -> edit(null)
            R.id.btnSave -> if (nodeId != null) sheet(Sheet.FLOW) else save(false)
            R.id.btnRecorderMore -> sheet(Sheet.MORE)
            R.id.btnLivePlayback -> {
                PlaybackPreferences.setEnabled(this, !PlaybackPreferences.enabled(this))
                render()
            }
            R.id.btnToggleLayout -> {
                labels(!state.labels)
                sheet(null)
            }
            R.id.btnToggleGestures -> {
                state.showMarkers = !state.editing
                state.interacting = false
                SettingsManager.saveShowPreviousGestures(this, state.showMarkers)
                sheet(null)
                if (!state.showMarkers) windows.hint("Markers hidden", "Tap here to show all.", Glyph.Eye) {
                    select(R.id.btnToggleGestures)
                }
            }
            R.id.btnClear -> sheet(Sheet.CLEAR)
            R.id.btnClose -> if (saved != ActionManager.getActions()) sheet(Sheet.CLOSE) else stopSelf()
            R.id.btnMinimizeOverlay, R.id.btnMinimizedOverlay -> {
                state.minimized = !state.minimized
                render()
            }
            R.id.cbInfinite -> {
                val draft = state.timing ?: return
                draft.infinite = !draft.infinite
                render()
            }
            R.id.btnConfirm -> confirm()
            R.id.btnDiscardChanges -> if (state.sheet == Sheet.CLOSE) stopSelf()
            R.id.btnCancel -> when (state.sheet) {
                Sheet.REVIEW -> {
                    state.minimized = true
                    sheet(null)
                }
                else -> sheet(null)
            }
            R.id.recorderCloseSheet -> if (state.sheet == Sheet.REVIEW) reviewPositions() else sheet(null)
        }
    }

    private fun labels(show: Boolean) {
        state.labels = show
        SettingsManager.saveCompactMode(this, !show)
    }

    private fun add(type: ActionType, event: String) {
        windows.add(type)
        render()
        broadcast(event)
        markerHint()
    }

    private fun markerHint() {
        val actions = ActionManager.getActions()
        val count = actions.size
        actions.lastOrNull()?.swipeDirection()?.let {
            windows.hint("Swipe · Drag either end", it.hint, Glyph.Move)
            return
        }
        val title = if (count == 1) "1 marker" else "$count markers"
        windows.hint(title, if (count > 0) "Drag to place. Hold to edit." else "Pick a tool to start.", Glyph.Move)
    }

    private fun sheet(sheet: Sheet?) {
        if (sheet != Sheet.TIMING) state.timing = null
        state.sheet = sheet
        render()
    }

    private fun edit(index: Int?) {
        if (state.playing || state.sheet != null) return
        val action = if (index != null) ActionManager.getActions().getOrNull(index) ?: return else null
        state.timing = TimingDraft(index, action, state.loops)
        sheet(Sheet.TIMING)
    }

    private fun confirm() {
        when (state.sheet) {
            Sheet.TIMING -> if (applyTiming()) sheet(null)
            Sheet.CLEAR -> {
                ActionManager.loadActions(emptyList())
                broadcast(ACTION_CLEARED)
                sheet(null)
            }
            Sheet.CLOSE, Sheet.FLOW -> save(true)
            Sheet.ERROR -> save(retryClose)
            Sheet.REVIEW -> reviewPositions()
            else -> Unit
        }
    }

    private fun reviewPositions() {
        review = false
        state.interacting = false
        state.showMarkers = true
        sheet(null)
    }

    private fun applyTiming(): Boolean {
        val draft = state.timing ?: return false
        draft.error()?.let {
            windows.error(it)
            return false
        }
        if (draft.index == null) {
            state.loops = checkNotNull(draft.loopCount())
            SettingsManager.saveLoopCount(this, state.loops)
        } else {
            ActionManager.setTiming(draft.index, draft.duration().takeIf { draft.hold }, checkNotNull(draft.delay()))
        }
        return true
    }

    private fun play() {
        if (review || ActionManager.getActions().none { it.isEnabled }) return
        if (!AccessibilityRouter.isConnected.value) {
            windows.hint("Reconnect Autonion Accessibility to play.", symbol = Glyph.Alert)
            return
        }
        state.playing = true
        state.loop = 1
        state.step = 1
        stepCount = ActionManager.getActions().count { it.isEnabled }
        render()
        playbackId = android.net.Uri.fromParts("gesture-stop", java.util.UUID.randomUUID().toString(), null)
        val stop = PendingIntent.getService(this, 0, Intent(this, OverlayService::class.java).apply {
            action = STOP_FROM_NOTIFICATION
            data = playbackId
        }, PendingIntent.FLAG_IMMUTABLE)
        live.begin(stop, state.loops > 0, playbackText(), playbackChip())
        bus.sendBroadcast(Intent(ACTION_LOOP_COUNT_CHANGED).putExtra(EXTRA_LOOP_COUNT, state.loops))
        if (!bus.sendBroadcast(Intent(ACTION_PLAY))) finishPlayback(false)
    }

    private fun playbackChip() = if (state.loops == 1) "${state.step}/$stepCount" else "${state.loop}/${state.loops}"

    private fun playbackText(): String {
        val loop = if (state.loops > 0) "${state.loop} of ${state.loops}" else "${state.loop}"
        return "Loop $loop  ·  Step ${state.step} of $stepCount"
    }

    private fun endUpdates() {
        live.end()
        playbackId = null
        state.playing = false
        state.compactPlayback = false
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, recorderNotification())
    }

    private fun finishPlayback(completed: Boolean, reason: String? = null) {
        endUpdates()
        render()
        if (reason != null) windows.hint("Playback stopped", reason, Glyph.Alert)
        else if (completed) windows.hint(if (state.loops == 1) "Finished 1 loop" else "Finished ${state.loops} loops")
        else windows.hint("Stopped on loop ${state.loop}", symbol = Glyph.Stop)
    }

    private fun save(close: Boolean, deliver: ((Intent) -> Unit)? = null): Boolean {
        val actions = ActionManager.getActions()
        try {
            val name = preset
            if (name != null) {
                PresetManager.savePreset(this, name, actions)
                broadcast(ACTION_PRESET_SAVED)
            } else if (actions != saved || deliver == null) {
                val file = File.createTempFile("flow_gesture_", ".json", cacheDir)
                file.writeText(Json.encodeToString(actions))
                val result = Intent(FlowOverlayContract.ACTION_FLOW_GESTURE_DONE).apply {
                    putExtra(FlowOverlayContract.EXTRA_RESULT_NODE_ID, nodeId)
                    putExtra(FlowOverlayContract.EXTRA_RESULT_FILE_PATH, file.absolutePath)
                }
                if (deliver != null) deliver(result) else check(bus.sendBroadcast(result))
            }
        } catch (_: Exception) {
            retryClose = close
            sheet(Sheet.ERROR)
            return false
        }
        saved = actions
        if (close) {
            if (deliver == null && nodeId != null) returnTask?.let { task ->
                runCatching {
                    @Suppress("DEPRECATION")
                    getSystemService(ActivityManager::class.java).appTasks.firstOrNull { it.taskInfo?.id == task }?.moveToFront()
                }.onFailure { toast("Saved. Return to Flow Builder to review the step.") }
            }
            stopSelf()
        } else {
            sheet(null)
            windows.hint("Saved to $preset")
        }
        return true
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun broadcast(action: String) {
        bus.sendBroadcast(Intent(action))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        flowOverlay.detach()
        bus.unregisterReceiver(playbackReceiver)
        if (state.playing) {
            live.end()
            broadcast(ACTION_STOP)
        }
        if (::windows.isInitialized) windows.close()
        ActionManager.loadActions(emptyList())
        super.onDestroy()
    }

    companion object {

        const val EXTRA_PRESET_NAME = "extra_preset_name"
        private const val NOTIFICATION_CHANNEL_ID = "overlay_service_channel"
        private const val NOTIFICATION_ID = 1234

        const val ACTION_SETUP_STARTED = "SETUP_STARTED"
        const val ACTION_CLICK_ADDED = "CLICK_ADDED"
        const val ACTION_SWIPE_ADDED = "SWIPE_ADDED"
        const val ACTION_LONG_CLICK_ADDED = "LONG_CLICK_ADDED"
        private const val STOP_FROM_NOTIFICATION = "gesture.playback.stop"
        internal const val EXTRA_STOP_REASON = "gesture.playback.reason"
        internal const val ACTION_PROGRESS = "gesture.playback.progress"
        internal const val EXTRA_CURRENT_LOOP = "current_loop"
        internal const val EXTRA_CURRENT_STEP = "current_step"
        internal const val EXTRA_FINISHED = "finished"
        const val ACTION_PLAY = "PLAY"
        const val ACTION_STOP = "STOP"
        const val ACTION_CLEARED = "CLEARED"
        const val ACTION_LOOP_COUNT_CHANGED = "LOOP_COUNT_CHANGED"
        const val EXTRA_LOOP_COUNT = "extra_loop_count"
        const val ACTION_PRESET_SAVED = "PRESET_SAVED"
    }
}

package com.autonion.automationcompanion.features.gesture_recording_playback.managers

import android.annotation.SuppressLint
import android.graphics.PointF
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen
import com.autonion.automationcompanion.features.gesture_recording_playback.views.ActionMarker
import com.autonion.automationcompanion.features.gesture_recording_playback.views.ConnectionLineView

private data class ActionVisuals(val actionId: Int, val markers: List<ActionMarker>, val line: ConnectionLineView?)

object ActionManager {

    interface FocusListener {
        fun onFocusRequired()
        fun onFocusReleased()
        fun onRequestFocus(view: View)
    }

    interface ActionCountListener {
        fun onActionCountChanged(newCount: Int)
    }

    private const val CONFIRMATION_VIEW_TAG = "ActionManager.ConfirmationView"

    private val actions = mutableListOf<Action>()
    private var nextId = 1
    private val actionVisuals = mutableListOf<ActionVisuals>()

    private var isSetupMode = false
    private var showPreviousGestures = false

    // For step-by-step creation
    private var pendingAction: Action? = null
    private var pendingMarkers = mutableListOf<ActionMarker>()
    private var pendingLine: ConnectionLineView? = null

    private var focusListener: FocusListener? = null
    private var actionCountListener: ActionCountListener? = null

    fun setFocusListener(listener: FocusListener) {
        focusListener = listener
    }

    fun setActionCountListener(listener: ActionCountListener) {
        actionCountListener = listener
    }

    fun setShowPreviousGestures(show: Boolean) {
        showPreviousGestures = show
        if (isSetupMode) {
            // Refresh visibility of committed visuals based on the new setting
            actionVisuals.forEach { visual ->
                visual.markers.forEach { it.isVisible = show }
                visual.line?.visibility = if (show) View.VISIBLE else View.GONE
            }
        }
    }

    fun isShowingPreviousGestures(): Boolean = showPreviousGestures

    fun startSetupMode() {
        isSetupMode = true
        // Only show committed visuals if showPreviousGestures is enabled
        actionVisuals.forEach { visual ->
            visual.markers.forEach { it.isVisible = showPreviousGestures }
            visual.line?.visibility = if (showPreviousGestures) View.VISIBLE else View.GONE
        }
    }

    fun endSetupMode() {
        isSetupMode = false
        actionVisuals.forEach { visual ->
            visual.markers.forEach { it.isVisible = false }
            visual.line?.visibility = View.GONE
        }
        if (pendingAction != null) {
            // Try to determine a parent container for the confirmation view.
            // If creation flow was used, pendingMarkers will contain markers whose parent is the container.
            // If editing flow was used, pendingMarkers may be empty, so use the visual markers' parent instead.
            val containerFromPending = pendingMarkers.firstOrNull()?.parent as? ViewGroup
            val containerFromVisual = actionVisuals.find { it.actionId == pendingAction?.id }?.markers?.firstOrNull()?.parent as? ViewGroup
            val container = containerFromPending ?: containerFromVisual

            // Fallback: if still null, try to remove confirmation from any visual marker parent
            if (container == null) {
                // attempt to remove confirmation from all known visuals' parents
                actionVisuals.mapNotNull { it.markers.firstOrNull()?.parent as? ViewGroup }.forEach { cancelPending(it) }
            } else {
                cancelPending(container)
            }
        }
    }

    fun addNewClick(container: ViewGroup) {
        startCreationStep(container, ActionType.CLICK)
    }

    fun addNewSwipe(container: ViewGroup) {
        startCreationStep(container, ActionType.SWIPE)
    }

    fun addNewLongClick(container: ViewGroup) {
        startCreationStep(container, ActionType.LONG_CLICK)
    }

    fun loadActions(newActions: List<Action>) {
        clearAllActions() // Now only clears data
        actions.addAll(newActions)
        // Update nextId to avoid conflicts
        nextId = (actions.maxOfOrNull { it.id } ?: 0) + 1
    }

    private fun startCreationStep(container: ViewGroup, type: ActionType) {
        isSetupMode = true
        cancelPending(container)

        val startX = container.width / 2f
        val startY = container.height / 2f
        val startPoint = PointF(startX, startY)

        // LONG_CLICK needs a longer duration (default 1500ms for comfortable long press)
        val defaultDuration = if (type == ActionType.LONG_CLICK) 1500L else 100L
        pendingAction = Action(id = -1, type = type, points = mutableListOf(startPoint), duration = defaultDuration,
            screen = GestureScreen.current(container.context))

        val label = if (type == ActionType.CLICK) "Click $nextId" else "$type Start"

        val startMarker = createMarker(container, startPoint, label, onMove = { localX, localY ->
            // Convert local (parent-relative) coordinates to absolute screen coordinates.
            // ActionMarker reports center position relative to its parent (container),
            // but action points must be stored in screen-absolute space for dispatchGesture.
            val loc = IntArray(2)
            container.getLocationOnScreen(loc)
            updatePendingActionPoint(0, localX + loc[0], localY + loc[1])
        })
        pendingMarkers.add(startMarker)

        // The initial 'startPoint' is a local coordinate. We must immediately convert and
        // update the pendingAction to use absolute screen coordinates. Otherwise, if the user
        // confirms without moving the marker, the local coordinate gets saved by mistake.
        startMarker.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                startMarker.viewTreeObserver.removeOnGlobalLayoutListener(this)
                val markerLocation = IntArray(2)
                startMarker.getLocationOnScreen(markerLocation)
                val screenX = markerLocation[0] + startMarker.width / 2f
                val screenY = markerLocation[1] + startMarker.height / 2f
                updatePendingActionPoint(0, screenX, screenY)
                Log.d("MARKER_DEBUG", "Initial marker created at screen coords: $screenX, $screenY (size=${startMarker.width}x${startMarker.height})")
            }
        })

        if (type == ActionType.CLICK || type == ActionType.LONG_CLICK) {
            // Auto-commit with default delay — user can edit via long-press later
            // Auto-commit after layout so the saved point comes from the marker's real screen position.
            startMarker.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                private var called = false
                override fun onGlobalLayout() {
                    if (called) return
                    called = true
                    startMarker.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    finishCreation(container)
                }
            })
        } else {
            proceedToStep2(container, type, startMarker)
        }
    }


    private fun proceedToStep2(container: ViewGroup, type: ActionType, startMarker: ActionMarker) {
        val startPoint = PointF(startMarker.x, startMarker.y)
        val endPoint = PointF(startPoint.x + 200f, startPoint.y + 200f)

        val currentPoints = pendingAction!!.points.toMutableList()
        currentPoints.add(endPoint)
        pendingAction = pendingAction!!.copy(points = currentPoints)

        val lineView = ConnectionLineView(container.context).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        container.addView(lineView, 0)
        pendingLine = lineView

        val endMarker = createMarker(container, endPoint, "$type End")
        pendingMarkers.add(endMarker)

        fun refreshLine() {
            val sx = startMarker.x + startMarker.width / 2f
            val sy = startMarker.y + startMarker.height / 2f
            val ex = endMarker.x + endMarker.width / 2f
            val ey = endMarker.y + endMarker.height / 2f
            pendingLine?.updatePosition(sx, sy, ex, ey)
        }

        // Same as in startCreationStep, we must convert the second marker's initial local
        // position to absolute screen coordinates right away.
        endMarker.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                endMarker.viewTreeObserver.removeOnGlobalLayoutListener(this)
                val markerLocation = IntArray(2)
                endMarker.getLocationOnScreen(markerLocation)
                val screenX = markerLocation[0] + endMarker.width / 2f
                val screenY = markerLocation[1] + endMarker.height / 2f
                updatePendingActionPoint(1, screenX, screenY)
                Log.d("MARKER_DEBUG", "Second marker created at screen coords: $screenX, $screenY (size=${endMarker.width}x${endMarker.height})")

                // Also refresh the line now that we have accurate screen points.
                refreshLine()
            }
        })

        startMarker.setOnPositionChanged { localX, localY ->
            // Convert local coordinates to screen coordinates
            val location = IntArray(2)
            startMarker.parent?.let { parent ->
                (parent as? View)?.getLocationOnScreen(location)
            }
            val screenX = localX + location[0]
            val screenY = localY + location[1]
            updatePendingActionPoint(0, screenX, screenY)
            refreshLine()
        }
        endMarker.setOnPositionChanged { localX, localY ->
            // Convert local coordinates to screen coordinates
            val location = IntArray(2)
            endMarker.parent?.let { parent ->
                (parent as? View)?.getLocationOnScreen(location)
            }
            val screenX = localX + location[0]
            val screenY = localY + location[1]
            updatePendingActionPoint(1, screenX, screenY)
            refreshLine()
        }

        // Auto-commit swipe with default delay — user can edit via long-press later
        // Use a short delay to allow the end marker's layout listener to fire first
        endMarker.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            private var called = false
            override fun onGlobalLayout() {
                if (called) return
                called = true
                endMarker.viewTreeObserver.removeOnGlobalLayoutListener(this)
                finishCreation(container)
            }
        })
    }

    private fun startEditingStep(container: ViewGroup, actionId: Int, clickedMarker: ActionMarker) {
        val action = actions.find { it.id == actionId }
        Log.d("ACTION_MANAGER", "Starting to edit Action ID: $actionId. Action data: $action")

        focusListener?.onFocusRequired()
        isSetupMode = true
        cancelPending(container)

        pendingAction = action ?: return

        val visual = actionVisuals.find { it.actionId == actionId }
        if (visual == null) {
            focusListener?.onFocusReleased()
            return
        }

        visual.line?.bringToFront()
        visual.markers.forEach { it.bringToFront() }
        clickedMarker.bringToFront()

        visual.markers.forEachIndexed { index, marker ->
            marker.setOnPositionChanged { localX, localY ->
                val screenPoint = localCenterToScreen(container, localX, localY)
                updateActionPoint(actionId, index, screenPoint.x, screenPoint.y)
            }
        }

        showConfirmation(container, action) {
            val index = actions.indexOfFirst { it.id == actionId }
            if (index != -1) {
                actions[index] = pendingAction!!
            }

            visual.markers.forEachIndexed { _, m ->
                m.setOnClickListener {
                    if (pendingAction == null) {
                        startEditingStep(container, actionId, m)
                    }
                }
            }
            removeConfirmation(container)
            focusListener?.onFocusReleased()
            pendingAction = null
        }
    }

    private fun finishCreation(container: ViewGroup) {
        removeConfirmation(container)
        if (pendingAction != null) {
            val finalAction = pendingAction!!.copy(
                id = nextId++,
                points = currentPendingMarkerScreenPoints(container, pendingAction!!.points)
            )
            actions.add(finalAction)
            actionCountListener?.onActionCountChanged(actions.size)

            pendingMarkers.forEachIndexed { index, marker ->
                marker.setOnClickListener {
                    if (pendingAction == null) {
                        startEditingStep(container, finalAction.id, marker)
                    }
                }
                marker.setOnPositionChanged { localX, localY ->
                    val screenPoint = localCenterToScreen(container, localX, localY)
                    updateActionPoint(finalAction.id, index, screenPoint.x, screenPoint.y)
                }
                // Long-press opens delay/duration editor
                marker.setOnLongPressListener {
                    if (pendingAction == null) {
                        showDelayEditor(container, finalAction.id)
                    }
                }
            }

            actionVisuals.add(ActionVisuals(finalAction.id, pendingMarkers.toList(), pendingLine))

            pendingAction = null
            pendingMarkers.clear()
            pendingLine = null

            Toast.makeText(container.context, "Action Added", Toast.LENGTH_SHORT).show()
        }
        focusListener?.onFocusReleased()
    }

    private fun cancelPending(container: ViewGroup?) {
        if (container == null) return
        removeConfirmation(container)
        pendingMarkers.forEach { it.removeFromParent() }
        pendingMarkers.clear()
        pendingLine?.let { (it.parent as? ViewGroup)?.removeView(it) }
        pendingLine = null
        pendingAction = null
        focusListener?.onFocusReleased()
    }

    private fun showConfirmation(container: ViewGroup, action: Action?, onConfirm: () -> Unit) {
        removeConfirmation(container)
        val view = LayoutInflater.from(container.context).inflate(R.layout.action_confirmation_view, container, false)
        view.tag = CONFIRMATION_VIEW_TAG
        val tvHoldTime = view.findViewById<android.widget.TextView>(R.id.tvHoldTime)
        
        // Duration inputs (Long Click)
        val etActionDuration = view.findViewById<EditText>(R.id.etActionDuration)
        val tvDurationUnit = view.findViewById<android.widget.TextView>(R.id.tvDurationUnit)

        // Delay inputs (Split)
        val etDelayMin = view.findViewById<EditText>(R.id.etDelayMin)
        val etDelaySec = view.findViewById<EditText>(R.id.etDelaySec)
        val etDelayMs = view.findViewById<EditText>(R.id.etDelayMs)

        // Populate values
        val currentDelay = action?.delayAfter ?: 500L
        val min = currentDelay / 60000
        val sec = (currentDelay % 60000) / 1000
        val ms = currentDelay % 1000

        etDelayMin.setText(min.toString())
        etDelaySec.setText(sec.toString())
        etDelayMs.setText(ms.toString())

        // For LONG_CLICK, show both duration and delay
        if (action?.type == ActionType.LONG_CLICK) {
            tvHoldTime.visibility = View.VISIBLE
            etActionDuration.visibility = View.VISIBLE
            tvDurationUnit.visibility = View.VISIBLE
            etActionDuration.setText(action.duration.toString())
        } else {
            tvHoldTime.visibility = View.GONE
            etActionDuration.visibility = View.GONE
            tvDurationUnit.visibility = View.GONE
        }

        // Make sure the EditTexts can receive focus
        val focusableInputs = listOf(etDelayMin, etDelaySec, etDelayMs, etActionDuration)
        focusableInputs.forEach { input ->
            input.isFocusable = true
            input.isFocusableInTouchMode = true
        }

        // Ask the host (OverlayService) to make the overlay window focusable so IME can show
        focusListener?.onFocusRequired()

        // Request focus and IME via the focus listener (start with minutes usually, or seconds if minutes are 0?)
        // Let's focus seconds by default as it's most common
        view.post {
            focusListener?.onRequestFocus(if (min > 0) etDelayMin else etDelaySec)
        }

        view.findViewById<View>(R.id.btnConfirm).setOnClickListener {
            val minVal = etDelayMin.text.toString().toLongOrNull() ?: 0L
            val secVal = etDelaySec.text.toString().toLongOrNull() ?: 0L
            val msVal = etDelayMs.text.toString().toLongOrNull() ?: 0L

            val totalDelayMs = (minVal * 60000) + (secVal * 1000) + msVal
            // Ensure at least some delay if 0 is entered? Or allow 0. 
            // Default was 500, but user might want 0. Let's allow what they typed, but maybe min 0.
            val finalDelay = if (totalDelayMs < 0) 0 else totalDelayMs

            if (action?.type == ActionType.LONG_CLICK) {
                val durationText = etActionDuration.text.toString()
                val durationValue = durationText.toLongOrNull() ?: 1500L
                pendingAction = pendingAction?.copy(duration = durationValue, delayAfter = finalDelay)
            } else {
                pendingAction = pendingAction?.copy(delayAfter = finalDelay)
            }
            // release focus after confirming (host will revert window flags)
            onConfirm()
            focusListener?.onFocusReleased()
        }
        view.findViewById<View>(R.id.btnCancel).setOnClickListener {
            cancelPending(container)
            if (action?.id != -1) { // existing action
                pendingAction = null
                focusListener?.onFocusReleased()
            }
        }

        val params = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            bottomMargin = 200
        }
        container.addView(view, params)
        makeDraggable(view)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun makeDraggable(view: View) {
        var startX = 0f
        var startY = 0f
        var touchX = 0f
        var touchY = 0f

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {

                MotionEvent.ACTION_DOWN -> {
                    startX = v.x
                    startY = v.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY

                    v.x = startX + dx
                    v.y = startY + dy
                    true
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    // Optional: snap, clamp, or save position here
                    true
                }

                else -> false
            }
        }
    }


    private fun removeConfirmation(container: ViewGroup) {
        container.findViewWithTag<View>(CONFIRMATION_VIEW_TAG)?.let {
            container.removeView(it)
            // make sure host releases focus if confirmation is removed programmatically
            focusListener?.onFocusReleased()
        }
    }


//    private fun removeConfirmation(container: ViewGroup) {
//        container.findViewWithTag<View>(CONFIRMATION_VIEW_TAG)?.let { container.removeView(it) }
//    }

    private fun updatePendingActionPoint(pointIndex: Int, x: Float, y: Float) {
        pendingAction?.let { action ->
            val newPoints = action.points.toMutableList()
            if (pointIndex < newPoints.size) {
                newPoints[pointIndex] = PointF(x, y)
                pendingAction = action.copy(points = newPoints)
            }
        }
    }

    private fun localCenterToScreen(container: ViewGroup, localX: Float, localY: Float): PointF {
        val location = IntArray(2)
        container.getLocationOnScreen(location)
        return PointF(localX + location[0], localY + location[1])
    }

    private fun currentPendingMarkerScreenPoints(container: ViewGroup, fallbackPoints: List<PointF>): List<PointF> {
        if (pendingMarkers.isEmpty()) return fallbackPoints

        val location = IntArray(2)
        container.getLocationOnScreen(location)

        return pendingMarkers.mapIndexed { index, marker ->
            if (marker.width > 0 && marker.height > 0) {
                PointF(
                    marker.x + marker.width / 2f + location[0],
                    marker.y + marker.height / 2f + location[1]
                )
            } else {
                fallbackPoints.getOrNull(index) ?: PointF(0f, 0f)
            }
        }
    }

    private fun createMarker(
        container: ViewGroup,
        point: PointF,
        label: String,
        onMove: ((Float, Float) -> Unit)? = null
    ): ActionMarker {
        val marker = ActionMarker(container.context).apply {
            setText(label)
            isDraggable = true
            onMove?.let { setOnPositionChanged(it) }
        }
        // FIX: Explicitly use WRAP_CONTENT to prevent FrameLayout's MATCH_PARENT default.
        // Without this, marker.width = container.width (e.g. 1264), causing
        // marker.x = point.x - 632 → marker flies off screen.
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        container.addView(marker, lp)

        // Use ViewTreeObserver to wait for actual measurement before centering.
        // marker.post{} is unreliable — the view may not have been measured yet,
        // or may still hold MATCH_PARENT dimensions from a stale layout pass.
        marker.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                marker.viewTreeObserver.removeOnGlobalLayoutListener(this)
                val w = marker.width
                val h = marker.height
                if (w > 0 && h > 0) {
                    marker.x = point.x - w / 2f
                    marker.y = point.y - h / 2f
                    Log.d("ACTION_MANAGER", "createMarker: Marker '$label' measured (${w}x${h}), placed at (${marker.x}, ${marker.y})")
                } else {
                    // Fallback: use known desired size (circleRadius*2 + 24 = 144)
                    val fallbackSize = 144f
                    marker.x = point.x - fallbackSize / 2f
                    marker.y = point.y - fallbackSize / 2f
                    Log.w("ACTION_MANAGER", "createMarker: Marker '$label' size=0, using fallback ${fallbackSize}px, placed at (${marker.x}, ${marker.y})")
                }
            }
        })
        return marker
    }

    private fun updateActionPoint(actionId: Int, pointIndex: Int, x: Float, y: Float) {
        val action = actions.find { it.id == actionId } ?: return
        val newPoints = action.points.toMutableList()
        if (pointIndex < newPoints.size) {
            newPoints[pointIndex] = PointF(x, y)
            val updatedAction = action.copy(points = newPoints)
            val index = actions.indexOfFirst { it.id == actionId }
            if (index != -1) {
                actions[index] = updatedAction
                if (pendingAction?.id == actionId) {
                    pendingAction = pendingAction!!.copy(points = newPoints)
                }
                actionVisuals.find { it.actionId == actionId }?.let { visual ->
                    if (visual.line != null && visual.markers.size >= 2) {
                        val sx = visual.markers[0].x + visual.markers[0].width / 2f
                        val sy = visual.markers[0].y + visual.markers[0].height / 2f
                        val ex = visual.markers[1].x + visual.markers[1].width / 2f
                        val ey = visual.markers[1].y + visual.markers[1].height / 2f
                        visual.line.updatePosition(sx, sy, ex, ey)
                    }
                }
            }
        }
    }

    /** Keep live views and the serialized model in sync without dismissing a pending delay edit. */
    internal fun resizeMarkers(container: ViewGroup, screen: GestureScreen): Boolean {
        val origin = IntArray(2)
        container.getLocationOnScreen(origin)
        var changed = false
        fun resize(action: Action, markers: List<ActionMarker>?, line: ConnectionLineView?): Action {
            val updated = screen.fit(action)
            if (updated === action || action.screen == null) return updated
            changed = true
            markers?.forEachIndexed { index, marker ->
                val pt = updated.points.getOrNull(index) ?: return@forEachIndexed
                marker.x = pt.x - origin[0] - marker.width / 2f
                marker.y = pt.y - origin[1] - marker.height / 2f
            }
            if (line != null && updated.points.size >= 2) {
                val (a, b) = updated.points
                line.updatePosition(a.x - origin[0], a.y - origin[1], b.x - origin[0], b.y - origin[1])
            }
            return updated
        }
        val visuals = actionVisuals.associateBy { it.actionId }
        actions.forEachIndexed { index, action ->
            val visual = visuals[action.id]
            actions[index] = resize(action, visual?.markers, visual?.line)
        }
        pendingAction = pendingAction?.let { resize(it, pendingMarkers, pendingLine) }
        return changed
    }

    fun recreateVisuals(container: ViewGroup) {
        // Defer execution until the container is laid out to ensure its location is accurate.
        container.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                // Remove the listener to avoid this running multiple times
                container.viewTreeObserver.removeOnGlobalLayoutListener(this)

                // Now that the layout is complete, we can safely get the location and create visuals.
                // Guard against recreating visuals if they already exist.
                if (actionVisuals.isNotEmpty()) {
                    Log.d("ACTION_MANAGER", "recreateVisuals: Visuals already exist. Ensuring they are visible in setup mode.")
                    // ** FIX: Do not force setup mode. Only ensure visibility matches state.
                    if (isSetupMode) {
                        startSetupMode()
                    } else {
                        endSetupMode()
                    }
                    return
                }

                Log.d("ACTION_MANAGER", "recreateVisuals: Starting to recreate visuals for ${actions.size} actions.")

                val overlayLocation = IntArray(2)
                container.getLocationOnScreen(overlayLocation)
                val overlayX = overlayLocation[0]
                val overlayY = overlayLocation[1]
                Log.d("ACTION_MANAGER", "recreateVisuals: Overlay container on-screen at ($overlayX, $overlayY)")

                resizeMarkers(container, GestureScreen.current(container.context))
                for (action in actions) {
                    val markers = mutableListOf<ActionMarker>()
                    var line: ConnectionLineView? = null

                    action.points.forEachIndexed { index, screenPoint ->
                        // Translate the absolute screen point to a point relative to the overlay container
                        val localPoint = PointF(screenPoint.x - overlayX, screenPoint.y - overlayY)
                        Log.d("ACTION_MANAGER", "Action ID ${action.id}, Point $index: Stored screen coord (${screenPoint.x}, ${screenPoint.y}) -> Calculated local coord (${localPoint.x}, ${localPoint.y})")

                        val label = when {
                            action.type == ActionType.CLICK -> "Click ${action.id}"
                            index == 0 -> "${action.type} Start"
                            else -> "${action.type} End"
                        }

                        val marker =
                            createMarker(
                                container,
                                localPoint,
                                label
                            )
                        marker.setOnClickListener {
                            if (pendingAction == null) {
                                startEditingStep(
                                    container,
                                    action.id,
                                    marker
                                )
                            }
                        }
                        marker.setOnPositionChanged { localX, localY ->
                            val location = IntArray(2)
                            container.getLocationOnScreen(location)
                            val overlayX = location[0]
                            val overlayY = location[1]

                            // localX, localY are already the center of the marker relative to container
                            val centerScreenX = localX + overlayX
                            val centerScreenY = localY + overlayY

                            updateActionPoint(
                                action.id,
                                index,
                                centerScreenX,
                                centerScreenY
                            )
                        }
                        // Long-press opens delay/duration editor
                        marker.setOnLongPressListener {
                            if (pendingAction == null) {
                                showDelayEditor(container, action.id)
                            }
                        }

                        // ** FIX: Set visibility based on current mode and showPreviousGestures.
                        marker.isVisible = isSetupMode && showPreviousGestures
                        markers.add(marker)
                    }

                    if (markers.size > 1) {
                        line = ConnectionLineView(container.context).apply {
                            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                            // ** FIX: Set visibility based on current mode
                            visibility = if (isSetupMode) View.VISIBLE else View.GONE
                        }
                        container.addView(line, 0)

                        // Wait for markers to complete their layout (they use OnGlobalLayoutListener internally)
                        line.postDelayed({
                            actionVisuals.find { it.actionId == action.id }?.let { visual ->
                                if (visual.line != null && visual.markers.size >= 2) {
                                    val sx = visual.markers[0].x + visual.markers[0].width / 2f
                                    val sy = visual.markers[0].y + visual.markers[0].height / 2f
                                    val ex = visual.markers[1].x + visual.markers[1].width / 2f
                                    val ey = visual.markers[1].y + visual.markers[1].height / 2f
                                    visual.line.updatePosition(sx, sy, ex, ey)
                                    Log.d("ACTION_MANAGER", "Action ID ${action.id}: Line drawn from ($sx, $sy) to ($ex, $ey)")
                                }
                            }
                        }, 100)
                    }
                    actionVisuals.add(ActionVisuals(action.id, markers, line))
                }
                Log.d("ACTION_MANAGER", "recreateVisuals: Finished recreating visuals.")
            }
        })
    }

    fun releaseViews(container: ViewGroup) {
        removeConfirmation(container)

        actionVisuals.forEach { visual ->
            visual.markers.forEach { it.removeFromParent() }
            visual.line?.let { (it.parent as? ViewGroup)?.removeView(it) }
        }
        actionVisuals.clear()

        if (pendingAction != null) {
            cancelPending(container)
        }
    }

    fun getActions(): List<Action> = actions.toList()

    /**
     * Clears only the action data. Does not remove any views from the UI.
     * Use releaseViews() to clear the visuals.
     */
    fun clearAllActions() {
        actions.clear()
        nextId = 1
        actionCountListener?.onActionCountChanged(0)
    }

    fun isConfirmationShowing(container: ViewGroup): Boolean {
        return container.findViewWithTag<View>(CONFIRMATION_VIEW_TAG) != null
    }

    fun confirmPendingEdit(container: ViewGroup) {
        container.findViewWithTag<View>(CONFIRMATION_VIEW_TAG)?.findViewById<View>(R.id.btnConfirm)?.performClick()
    }

    /**
     * Shows the delay/duration editor for a committed action.
     * Triggered by long-pressing on a gesture marker.
     */
    private fun showDelayEditor(container: ViewGroup, actionId: Int) {
        val action = actions.find { it.id == actionId } ?: return
        if (isConfirmationShowing(container)) return

        focusListener?.onFocusRequired()
        pendingAction = action

        showConfirmation(container, action) {
            // Save the updated delay/duration back to the committed action
            val index = actions.indexOfFirst { it.id == actionId }
            if (index != -1 && pendingAction != null) {
                actions[index] = pendingAction!!
            }
            removeConfirmation(container)
            focusListener?.onFocusReleased()
            pendingAction = null
        }
    }
}

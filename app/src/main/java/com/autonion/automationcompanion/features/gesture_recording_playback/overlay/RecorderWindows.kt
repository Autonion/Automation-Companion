package com.autonion.automationcompanion.features.gesture_recording_playback.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.autonion.automationcompanion.R
import com.autonion.automationcompanion.features.gesture_recording_playback.managers.ActionManager
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.views.MarkerLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.hypot

internal data class RecorderState(
    var adding: Boolean = false,
    var minimized: Boolean = false,
    var interacting: Boolean = false,
    var labels: Boolean = false,
    var showMarkers: Boolean = true,
    var loops: Int = 1,
    var sheet: Sheet? = null,
    var timing: TimingDraft? = null,
    var playing: Boolean = false,
    var loop: Int = 1,
    var step: Int = 1
) {
    val editing get() = !minimized && !playing && !interacting && (showMarkers || adding)
}

/** Keep the full display passive and fully transparent when the user interacts or replays.
 * Only the small toolbar window then takes touches, even on Android 12 and later. */
internal class RecorderWindows(
    service: Context,
    edit: (Int) -> Unit,
    private val select: (Int) -> Unit,
    private val resize: (GestureScreen) -> Unit
) {
    @Suppress("DEPRECATION")
    private val type = if (Build.VERSION.SDK_INT >= 26) LayoutParams.TYPE_APPLICATION_OVERLAY else LayoutParams.TYPE_PHONE
    private val context = if (Build.VERSION.SDK_INT >= 30) {
        val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        service.createDisplayContext(display).createWindowContext(type, null)
    } else service
    private val wm = context.getSystemService(WindowManager::class.java)
    private val scope = CoroutineScope(Dispatchers.Main)
    private val markers = MarkerLayer(context, edit)
    private val controls = FrameLayout(context)
    private val overlay = object : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                val focused = findFocus()
                if (focused is android.widget.EditText) focused.clearFocus()
                else select(R.id.recorderCloseSheet)
            }
            return true
        }
    }
    private val notice = FrameLayout(context)
    private val passive = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE
    private val floating = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL
    private fun params(name: String, flags: Int) = LayoutParams(FILL, FILL, type,
        flags or LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
        title = "Gesture recorder $name"
        gravity = Gravity.LEFT or Gravity.TOP
        softInputMode = LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        if (Build.VERSION.SDK_INT >= 30) {
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }
    private val canvasParams = params("markers", passive).apply { alpha = 0f }
    private val toolbarParams = params("tools", floating)
    private val dialogParams = params("editor", 0)
    private val noticeParams = params("hint", passive).apply { alpha = .78f }
    private var relative: PointF? = null
    private var toolbar = Rect()
    private var fold: FoldingFeature? = null
    private lateinit var layout: RecorderLayout
    private lateinit var style: RecorderToolbar
    private var dialogs: RecorderDialogs? = null
    private var lastMode: Pair<Boolean, Boolean>? = null
    private var closed = false
    private val refresh = Runnable { if (!closed) remeasure() }
    private val hide = Runnable { remove(notice) }
    private val welcome = Runnable {
        hint("Start with Add", "Drag the dots to move the toolbar.", Glyph.Add)
    }

    fun welcome() {
        markers.removeCallbacks(welcome)
        markers.postDelayed(welcome, 180)
    }

    fun attach() {
        markers.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) refresh()
        }
        var lastInsets: androidx.core.graphics.Insets? = null
        ViewCompat.setOnApplyWindowInsetsListener(markers) { _, insets ->
            val bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (bars != lastInsets) {
                lastInsets = bars
                refresh()
            }
            insets
        }
        wm.addView(markers, canvasParams)
        if (Build.VERSION.SDK_INT >= 30) scope.launch {
            WindowInfoTracker.getOrCreate(context).windowLayoutInfo(context)
                .catch { android.util.Log.w("Recorder", "No folding feature available", it) }
                .collect { info ->
                    val feature = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                    if (fold != feature) {
                        fold = feature
                        refresh()
                    }
                }
        }
    }

    fun refresh() {
        markers.removeCallbacks(refresh)
        markers.post(refresh)
    }

    private fun remeasure() {
        if (markers.width == 0 || markers.height == 0) return
        style = RecorderToolbar(context, select)
        val offsets = IntArray(2)
        markers.getLocationOnScreen(offsets)
        val bounds = Rect(offsets[0], offsets[1], offsets[0] + markers.width, offsets[1] + markers.height)
        val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val insets = ViewCompat.getRootWindowInsets(markers)
        insets?.getInsetsIgnoringVisibility(bars)?.let {
            bounds.left += it.left
            bounds.right -= it.right
            bounds.top += it.top
            bounds.bottom -= it.bottom
        }
        val gap = Rect()
        fold?.let {
            gap.set(it.bounds)
            val margin = style.dp(8)
            if (it.orientation == FoldingFeature.Orientation.VERTICAL) gap.inset(-margin, 0)
            else gap.inset(0, -margin)
        }
        if (bounds.width() < style.dp(120) || bounds.height() < style.dp(120)) return
        layout = RecorderLayout(bounds, gap, style.density)
        resize(GestureScreen.current(context))
    }

    private fun show(view: View, lp: LayoutParams, position: Point? = null, w: Int = FILL, h: Int = FILL) {
        lp.width = w
        lp.height = h
        lp.x = position?.x ?: 0
        lp.y = position?.y ?: 0
        if (view.parent == null) wm.addView(view, lp) else wm.updateViewLayout(view, lp)
    }

    private fun remove(view: View) {
        if (view.parent != null) wm.removeViewImmediate(view)
    }

    fun close() {
        closed = true
        scope.cancel()
        markers.removeCallbacks(refresh)
        markers.removeCallbacks(hide)
        markers.removeCallbacks(welcome)
        listOf(notice, overlay, controls, markers).forEach(::remove)
    }

    fun add(type: ActionType) {
        val area = layout.anchor(relative)
        val first = markers.freePoint(area, toolbar)
        val points = if (type == ActionType.SWIPE)
            listOf(first, markers.freePoint(area, toolbar, first)) else listOf(first)
        ActionManager.add(type, points, GestureScreen.current(context))
    }

    fun render(state: RecorderState, preset: String?, canSave: Boolean) {
        if (closed || !::layout.isInitialized) return
        markers.removeCallbacks(hide)
        markers.removeCallbacks(welcome)
        remove(notice)
        val actions = ActionManager.getActions()
        val editing = state.editing && actions.isNotEmpty()
        val mode = if (editing) floating else passive
        val alpha = if (editing) 1f else 0f
        if (canvasParams.alpha != alpha) {
            canvasParams.flags = mode or LayoutParams.FLAG_LAYOUT_IN_SCREEN
            canvasParams.alpha = alpha
            wm.updateViewLayout(markers, canvasParams)
        }
        markers.render(layout.safe, layout.hinge, editing, state.adding, style.dark)
        val pane = layout.anchor(relative)
        val dock = layout.dock(pane)
        val key = dock to state.adding
        val previous = controls.findViewById<View>(R.id.toolScroll)
        val offset = if (key == lastMode) previous?.let { if (dock) it.scrollX else it.scrollY } ?: 0 else 0
        lastMode = key
        val view = when {
            state.playing -> style.progress()
            state.minimized -> style.mini(actions.size)
            else -> style.tools(dock, (if (dock) pane.width() else pane.height()) - style.dp(16),
                actions.size, state.loops, state.adding, state.labels, state.editing, actions.lastOrNull()?.type,
                canSave, actions.any { it.isEnabled })
        }
        controls.removeAllViews()
        controls.addView(view, WRAP, WRAP)
        view.measure(View.MeasureSpec.makeMeasureSpec(pane.width(), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(pane.height(), View.MeasureSpec.AT_MOST))
        val w = view.measuredWidth
        val h = view.measuredHeight
        val pos = if (state.playing) layout.playback(w, h, actions.flatMap { it.points })
            else layout.toolbar(pane, w, h, relative, state.minimized)
        toolbar.set(pos.x, pos.y, pos.x + w, pos.y + h)
        show(controls, toolbarParams, pos, w, h)
        if (offset > 0) view.findViewById<View>(R.id.toolScroll)?.post {
            val scroll = view.findViewById<View>(R.id.toolScroll)
            if (scroll is HorizontalScrollView) scroll.scrollTo(offset, 0)
            if (scroll is ScrollView) scroll.scrollTo(0, offset)
        }
        drag(view.findViewById<View>(R.id.ivDragHandle) ?: view, state, pane)
        if (state.playing) progress(state)
        controls.visibility = if (state.sheet == null || state.sheet == Sheet.MORE) View.VISIBLE else View.INVISIBLE
        if (state.sheet != null) showSheet(state, pane, preset)
        else {
            remove(overlay)
            dialogs = null
        }
    }

    fun progress(state: RecorderState) {
        controls.findViewById<TextView>(R.id.recorderLoop)?.text = when (state.loops) {
            0 -> "Loop ${state.loop}  ·  ∞"
            else -> "Loop ${state.loop} of ${state.loops}"
        }
        val count = ActionManager.getActions().count { it.isEnabled }
        controls.findViewById<TextView>(R.id.recorderStep)?.text = "Step ${state.step} of $count"
        controls.findViewById<StepProgress>(R.id.recorderProgress)?.update(state.step, count)
    }

    private fun showSheet(state: RecorderState, pane: Rect, preset: String?) {
        val sheet = state.sheet ?: return
        val ui = RecorderDialogs(context, select)
        dialogs = ui
        overlay.removeAllViews()
        overlay.isFocusableInTouchMode = true
        overlay.requestFocus()
        overlay.setBackgroundColor(when {
            sheet == Sheet.MORE -> 0
            style.dark -> 0x83060814.toInt()
            else -> 0x430B1433
        })
        overlay.setOnClickListener { select(R.id.recorderCloseSheet) }
        val count = ActionManager.getActions().size
        when (sheet) {
            Sheet.MORE -> {
                val room = if (layout.dock(pane)) pane.width() else pane.width() - toolbar.width() - style.dp(32)
                val wide = pane.height() < style.dp(328) && pane.width() >= style.dp(480)
                val width = if (wide) style.dp(460) else minOf(style.dp(272), maxOf(room, style.dp(224)))
                ui.present(overlay, ui.more(state.labels, state.editing, count > 0, wide), pane, width) { w, h ->
                    val pos = layout.more(pane, toolbar, w, h)
                    if (toolbar.intersects(pos.x, pos.y, pos.x + w, pos.y + h)) {
                        controls.visibility = View.INVISIBLE
                        Point(pane.centerX() - w / 2, pane.centerY() - h / 2)
                    } else pos
                }
            }
            Sheet.TIMING -> ui.timing(overlay, pane, checkNotNull(state.timing))
            else -> ui.present(overlay, ui.decision(sheet, count, preset), pane, style.dp(356)) { w, h ->
                Point(pane.centerX() - w / 2, pane.centerY() - h / 2)
            }
        }
        show(overlay, dialogParams)
    }

    fun error(message: String) = dialogs?.showError(message)

    fun hint(title: String, detail: String? = null, symbol: Glyph = Glyph.Check, onClick: (() -> Unit)? = null) {
        if (closed || !::layout.isInitialized || overlay.parent != null) return
        markers.removeCallbacks(hide)
        val pane = layout.anchor(relative)
        val horizontalSpace = maxOf(toolbar.left - pane.left, pane.right - toolbar.right) - style.dp(12)
        val verticalSpace = maxOf(toolbar.top - pane.top, pane.bottom - toolbar.bottom)
        val sideHint = verticalSpace < style.dp(84) && horizontalSpace >= style.dp(160)
        val width = minOf(style.dp(if (detail == null) 220 else 264),
            if (sideHint) horizontalSpace else pane.width() - style.dp(16))
        val view = style.notice(title, detail, symbol, width)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(pane.height(), View.MeasureSpec.AT_MOST))
        val height = view.measuredHeight
        val x = pane.centerX() - width / 2
        val top = pane.top + style.dp(12)
        val bottom = pane.bottom - height - style.dp(12)
        val above = toolbar.centerY() > pane.centerY() + style.dp(1)
        val away = if (toolbar.centerX() > pane.centerX()) pane.left + style.dp(4)
            else pane.right - width - style.dp(4)
        val pos = listOf(x, away).flatMap { left ->
            (if (above) listOf(top, bottom) else listOf(bottom, top)).map { y ->
                layout.clamp(pane, width, height, left, y)
            }
        }.firstOrNull { !toolbar.intersects(it.x, it.y, it.x + width, it.y + height) } ?: return
        notice.removeAllViews()
        notice.addView(view)
        noticeParams.alpha = if (onClick == null) .78f else 1f
        noticeParams.flags = (if (onClick == null) passive else floating) or LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (onClick != null) view.setOnClickListener { onClick() }
        show(notice, noticeParams, pos, width, height)
        markers.postDelayed(hide, if (detail == null) 1900L else 3600L)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun drag(handle: View, state: RecorderState, pane: Rect) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val start = PointF()
        val down = PointF()
        var moving = false
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    down.set(event.rawX, event.rawY)
                    start.set(toolbar.left.toFloat(), toolbar.top.toFloat())
                    moving = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - down.x
                    val dy = event.rawY - down.y
                    if (!moving && hypot(dx, dy) < slop) return@setOnTouchListener true
                    if (!moving && !state.playing) hint("Drag to either edge", symbol = Glyph.Move)
                    moving = true
                    val target = layout.paneAt(event.rawX.toInt(), event.rawY.toInt())
                    val bounds = if (target.width() >= toolbar.width() && target.height() >= toolbar.height()) target else pane
                    val pos = layout.clamp(bounds, toolbar.width(), toolbar.height(), (start.x + dx).toInt(), (start.y + dy).toInt())
                    toolbar.offsetTo(pos.x, pos.y)
                    show(controls, toolbarParams, pos, toolbar.width(), toolbar.height())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moving && !state.playing) {
                        relative = layout.relative(toolbar.centerX(), toolbar.centerY())
                        refresh()
                    } else if (!moving && event.actionMasked == MotionEvent.ACTION_UP) handle.performClick()
                }
            }
            true
        }
    }
}

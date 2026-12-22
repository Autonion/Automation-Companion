package com.autonion.automationcompanion.core.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.*
import android.view.WindowManager.LayoutParams as WindowParams
import android.widget.LinearLayout
import android.widget.TextView
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.catch

/** Only window contexts can observe folding features from a service. */
internal fun CoroutineScope.watchOverlayFold(context: Context, type: Int, update: (Rect) -> Unit): Job? {
    if (Build.VERSION.SDK_INT < 30) return null
    return launch(Dispatchers.Main) {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return@launch
        val window = runCatching { context.createDisplayContext(display).createWindowContext(type, null) }.getOrNull() ?: return@launch
        val margin = (window.resources.displayMetrics.density * 8).toInt()
        WindowInfoTracker.getOrCreate(window).windowLayoutInfo(window)
            .catch { android.util.Log.w("Overlay", "Folding features unavailable", it) }
            .collect { info ->
                val fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                val gap = Rect()
                if (fold != null) {
                    val metrics = window.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
                    val vertical = fold.orientation == FoldingFeature.Orientation.VERTICAL
                    val smaller = if (vertical) minOf(fold.bounds.left, metrics.width() - fold.bounds.right)
                        else minOf(fold.bounds.top, metrics.height() - fold.bounds.bottom)
                    if (!fold.isSeparating && smaller < (if (vertical) 300 else 222) * window.resources.displayMetrics.density) {
                        update(gap)
                        return@collect
                    }
                    gap.set(fold.bounds)
                    if (fold.orientation == FoldingFeature.Orientation.VERTICAL) gap.inset(-margin, 0)
                    else gap.inset(0, -margin)
                }
                update(gap)
            }
    }
}

/** Movable capture and playback controls. The only touchable window is the size of the bar. */
@SuppressLint("ClickableViewAccessibility")
internal class LiveControls(
    context: Context, private val image: Boolean, private val stop: () -> Unit,
    private val interacting: (Boolean) -> Unit = {}
) : LinearLayout(context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    @Suppress("DEPRECATION")
    val params = WindowParams(WRAP, WRAP,
        if (Build.VERSION.SDK_INT >= 26) WindowParams.TYPE_APPLICATION_OVERLAY else WindowParams.TYPE_PHONE,
        WindowParams.FLAG_NOT_FOCUSABLE or WindowParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.LEFT }
    private var gap = Rect()
    private var observer: Job? = null
    private var anchor: PointF? = null
    private var preferred = 268
    private var detail: TextView? = null
    private var flowDetail = ""
    private var refresh: (() -> Unit)? = null
    private var style = RecorderStyle(context)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var origin = PointF()
    private var start = PointF()
    private var dragging = false
    private val drag = OnTouchListener { view, e ->
        val dx = e.rawX - start.x
        val dy = e.rawY - start.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                interacting(true)
                dragging = false
                start.set(e.rawX, e.rawY)
                origin.set(params.x.toFloat(), params.y.toFloat())
                view.isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dx * dx + dy * dy > slop * slop) dragging = true
                if (dragging) {
                    view.isPressed = false
                    val layout = layoutArea()
                    anchor = layout.relative((origin.x + dx).toInt() + width / 2, (origin.y + dy).toInt() + height / 2)
                    reposition()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.isPressed = false
                interacting(false)
                if (!dragging && e.actionMasked == MotionEvent.ACTION_UP) view.performClick()
            }
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observer = CoroutineScope(Dispatchers.Main).watchOverlayFold(context, params.type) {
            gap = it
            reposition()
        }
        post { reposition() }
    }

    override fun onDetachedFromWindow() {
        observer?.cancel()
        interacting(false)
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        post { if (isAttachedToWindow) refresh?.invoke() }
    }

    private fun layoutArea(): RecorderLayout {
        val area = Rect()
        val hinge = Rect(gap)
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = wm.currentWindowMetrics
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            area.set(0, 0, metrics.bounds.width() - bars.left - bars.right, metrics.bounds.height() - bars.top - bars.bottom)
            hinge.offset(-bars.left, -bars.top)
        } else {
            area.set(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        }
        return RecorderLayout(area, hinge, style.density)
    }

    /** Reuse the recorder's fold-safe placement, translating screen points to window coordinates. */
    fun dockAwayFrom(points: List<PointF>) {
        val area = layoutArea()
        val xy = IntArray(2)
        getLocationOnScreen(xy)
        val local = points.map { PointF(it.x - xy[0] + params.x, it.y - xy[1] + params.y) }
        val pos = area.playback(width, height, local)
        anchor = area.relative(pos.x + width / 2, pos.y + height / 2)
        reposition()
    }

    fun reposition() {
        val area = layoutArea()
        val preferredPane = area.anchor(anchor)
        val pane = if (preferredPane.width() < style.dp(296)) area.panes.maxBy { it.width() } else preferredPane
        params.width = minOf(style.dp(preferred), (pane.width() - style.dp(16)).coerceAtLeast(1))
        measure(MeasureSpec.makeMeasureSpec(params.width, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
        val side = pane.width() > pane.height()
        val x = anchor?.let { area.safe.left + (it.x * area.safe.width()).toInt() - measuredWidth / 2 }
            ?: if (side) pane.right - measuredWidth - style.dp(16) else pane.centerX() - measuredWidth / 2
        val y = anchor?.let { area.safe.top + (it.y * area.safe.height()).toInt() - measuredHeight / 2 }
            ?: if (side || pane.height() > style.dp(960)) pane.top + style.dp(16) else pane.bottom - measuredHeight - style.dp(16)
        val pos = area.clamp(pane, measuredWidth, measuredHeight, x, y)
        params.x = pos.x
        params.y = pos.y
        if (isAttachedToWindow) wm.updateViewLayout(this, params)
    }

    private fun render(width: Int, block: RecorderStyle.() -> Unit) {
        refresh = { render(width, block) }
        preferred = width
        style = RecorderStyle(context)
        detail = null
        removeAllViews()
        gravity = Gravity.CENTER_VERTICAL
        setOnTouchListener(drag)
        with(style) {
            background = panel(24)
            setPadding(dp(4), dp(10), dp(9), dp(10))
            put(grip(horizontal = true, contour = false), dp(28), dp(48))
            block()
        }
        reposition()
    }

    private fun RecorderStyle.command(title: String, glyph: Glyph, label: String = "", primary: Boolean = false,
                                     danger: Boolean = false, flexible: Boolean = false, click: () -> Unit) {
        val color = if (primary) onPrimary else if (danger) bad else ink
        val button = row().apply {
            gravity = Gravity.CENTER
            background = when { primary -> primary(16); danger -> rounded(fade(bad, 34), 16); else -> null }
            if (label.isNotEmpty()) setPadding(dp(6), dp(3), dp(6), dp(3))
            put(icon(glyph, color, 20), dp(22), dp(22))
            if (label.isNotEmpty()) put(text(label, 14, color, center = true).apply {
                setPadding(dp(4), 0, 0, 0)
            }, WRAP)
            minimumHeight = dp(48)
            action(NO_ID, title, click = click)
            setOnTouchListener(drag)
        }
        put(button, when { flexible -> 0; label.isEmpty() -> dp(48); else -> dp(90) }, WRAP, if (flexible) 1f else 0f)
    }

    private fun RecorderStyle.status(title: String, info: String, active: Boolean) {
        val labels = column().apply {
            minimumHeight = dp(54)
            gravity = Gravity.CENTER_VERTICAL
            put(text(title, 15, if (active) mint else ink).apply { maxLines = 2 })
            detail = text(info, 12, sub, false).apply { maxLines = 1; setPadding(0, dp(3), 0, 0) }
            put(requireNotNull(detail))
        }
        put(labels, 0, WRAP, 1f)
    }

    fun capture(saved: Boolean, name: String?, capture: () -> Unit, save: () -> Unit) = render(if (saved) 330 else 268) {
        if (!saved) {
            val title = if (image) "Capture image" else "Capture screen"
            command(title, if (image) Glyph.Image else Glyph.Scan, title, primary = true, flexible = true, click = capture)
            command("Close capture", Glyph.Close, click = stop)
        } else {
            status(if (image) "Image saved" else "Target added", name ?: "Ready to save", true)
            command("Capture another", Glyph.Camera, click = capture)
            command(if (image) "Done" else "Save", Glyph.Check, if (image) "Done" else "Save", primary = true, click = save)
            if (!image) command("Close capture", Glyph.Close, click = stop)
        }
    }

    fun playback(paused: Boolean, name: String?, start: Boolean, toggle: () -> Unit) = render(310) {
        status(if (paused) "Paused" else if (image) "Watching" else "Playing",
            name ?: if (image) "Visual Trigger" else "Screen Understanding", !paused)
        val action = if (!paused) "Pause" else if (start) "Start" else "Resume"
        command(if (image) "$action preset" else if (start) "Play" else action, if (paused) Glyph.Play else Glyph.Pause, click = toggle)
        command(if (image) "Close preset" else "Stop", Glyph.Stop, "Stop", danger = true, click = stop)
    }

    fun flow(label: String, compact: Boolean) {
        flowDetail = label
        render(if (compact) 138 else 278) {
            if (!compact) status("Flow running", flowDetail, true)
            command("Stop flow", Glyph.Stop, "Stop", danger = true, click = stop)
        }
    }

    fun debug(expanded: Boolean, toggle: () -> Unit) = render(300) {
        status(if (expanded) "Detection test  ▴" else "Detection test  ▾", "Looking for controls…", false)
        detail?.maxLines = if (expanded) 8 else 1
        getChildAt(1).apply {
            action(NO_ID, if (expanded) "Hide detection metrics" else "Show detection metrics", click = toggle)
            setOnTouchListener(drag)
        }
        command("Stop test", Glyph.Close, click = stop)
    }

    fun updateDetail(value: String) {
        flowDetail = value
        if (detail?.text != value) detail?.text = value
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.PathInterpolator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** Same 128-unit paths for the editor, the accessibility window and the point picker.
 * Each eye is two cubics so it can bend into an arc without swapping drawables. */
internal enum class TraceExpression(val left: FloatArray, val right: FloatArray, val mouth: FloatArray, val weight: Float) {
    READY(
        floatArrayOf(39f,60f,39f,57f,39f,55f,39f,52f,39f,49f,39f,47f,39f,44f),
        floatArrayOf(89f,60f,89f,57f,89f,55f,89f,52f,89f,49f,89f,47f,89f,44f),
        floatArrayOf(48f,79f,57f,90f,71f,90f,80f,79f), 12f),
    SEARCHING(
        floatArrayOf(30f,58f,30f,56f,30f,54f,30f,52f,30f,50f,30f,48f,30f,46f),
        floatArrayOf(78f,58f,78f,56f,78f,54f,78f,52f,78f,50f,78f,48f,78f,46f),
        floatArrayOf(43f,80f,51f,82f,59f,82f,67f,80f), 12f),
    FOUND(
        floatArrayOf(26f,59f,31f,52f,34f,44f,39f,44f,44f,44f,47f,52f,52f,59f),
        floatArrayOf(76f,59f,81f,52f,84f,44f,89f,44f,94f,44f,97f,52f,102f,59f),
        floatArrayOf(46f,78f,56f,94f,72f,94f,82f,78f), 9f),
    SAVED(READY.left, floatArrayOf(76f,56f,81f,51f,85f,49f,89f,49f,93f,49f,97f,51f,102f,56f),
        FOUND.mouth, 10.5f),
    BLINK(
        floatArrayOf(30f,53f,33f,53f,36f,53f,39f,53f,42f,53f,45f,53f,48f,53f),
        floatArrayOf(80f,53f,83f,53f,86f,53f,89f,53f,92f,53f,95f,53f,98f,53f),
        READY.mouth, 7.8f);

    val mint get() = this == FOUND || this == SAVED
}

@Composable
internal fun TraceOrb(modifier: Modifier, expression: TraceExpression = TraceExpression.READY,
                      circular: Boolean = false, compactIdle: Boolean = false) {
    AndroidView(modifier = modifier, factory = { TraceOrbView(it, circular, compactIdle).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    } }, update = { it.show(expression) })
}

internal class TraceOrbView(context: Context, circular: Boolean = false,
                            private val compactIdle: Boolean = false) : View(context) {
    private val shell = Path().apply {
        if (circular) {
            addCircle(64f, 64f, 63f, Path.Direction.CW)
            return@apply
        }
        moveTo(64f, 4f)
        cubicTo(96f,4f,113f,9f,119f,29f)
        quadTo(124f,44f,124f,64f)
        quadTo(124f,95f,115f,108f)
        cubicTo(107f,121f,91f,124f,64f,124f)
        cubicTo(34f,124f,21f,121f,12f,108f)
        quadTo(4f,97f,4f,64f)
        quadTo(4f,36f,11f,23f)
        quadTo(20f,4f,64f,4f)
        close()
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val line = Path()
    private val body = LinearGradient(26f,0f,100f,128f,
        intArrayOf(0xff2b2947.toInt(),0xff18172f.toInt(),0xff10101e.toInt()),null,Shader.TileMode.CLAMP)
    private val edge = LinearGradient(13f,13f,90f,115f,
        intArrayOf(0xffa5a2ce.toInt(),0xff5e5a8a.toInt(),0xff383555.toInt()),null,Shader.TileMode.CLAMP)
    private val glow = RadialGradient(63f,59f,56f,0x248274fa,0x007168f9,Shader.TileMode.CLAMP)
    private val blue = LinearGradient(26f,52f,52f,52f,0xff78e3ff.toInt(),0xff8dbdff.toInt(),Shader.TileMode.CLAMP)
    private val purple = LinearGradient(76f,52f,102f,52f,0xff9aa7ff.toInt(),0xffbd91ff.toInt(),Shader.TileMode.CLAMP)
    private val smile = LinearGradient(48f,79f,80f,79f,
        intArrayOf(0xff92a9ff.toInt(),0xffad96fe.toInt(),0xffc494ff.toInt()),null,Shader.TileMode.CLAMP)
    private var expression = TraceExpression.READY
    private var from = expression
    private var to = expression
    private var progress = 1f
    private val motionEnabled get() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
    private var visible = false
    private var winking = false
    private var pendingSave = false
    private var glance = 0f
    private var direction = 1

    // At 32–38 dp a glance travels less than two dp. Draw only the distinct
    // poses, with no frame callbacks while the eyes are still. The active
    // recorder keeps its full-speed expression, search and save animations.
    private var pose = 0
    private val idlePose = object : Runnable {
        override fun run() {
            if (!visible || !hasWindowFocus() || winking || expression != TraceExpression.READY) return
            if (!motionEnabled) {
                resetPose()
                return
            }
            if (pose == 0) direction = -direction
            val frame = idlePoses[pose]
            glance = frame.gaze * direction
            from = TraceExpression.READY
            to = TraceExpression.BLINK
            progress = frame.blink
            invalidate()
            pose = (pose + 1) % idlePoses.size
            postDelayed(this, frame.holdMs)
        }
    }

    private fun resetPose() {
        removeCallbacks(idlePose)
        pose = 0
        glance = 0f
        from = expression
        to = expression
        progress = 1f
        invalidate()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!compactIdle || expression != TraceExpression.READY || winking) return
        if (hasWindowFocus) scheduleBlink() else resetPose()
    }

    private val gaze = ValueAnimator.ofFloat(0f, 1f, 1f, 0f).apply {
        duration = 1150
        addUpdateListener {
            val next = (it.animatedValue as Float) * direction
            if (glance != next) {
                glance = next
                invalidate()
            }
        }
    }
    private val look = Runnable {
        if (visible && motionEnabled && !winking) {
            direction = -direction
            gaze.start()
        }
    }
    private fun stopGaze() {
        removeCallbacks(look)
        removeCallbacks(idlePose)
        pose = 0
        gaze.cancel()
        glance = 0f
    }
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = PathInterpolator(.32f, 0f, .24f, 1f)
        addUpdateListener {
            progress = it.animatedFraction
            invalidate()
        }
    }
    private val blink = Runnable {
        if (!visible || !motionEnabled || winking) return@Runnable
        transition(TraceExpression.BLINK, 125)
        postDelayed(settle, 195)
    }
    private val settle = Runnable {
        winking = false
        transition(expression, if (to == TraceExpression.BLINK) 125 else 300)
        scheduleBlink()
    }

    private fun scheduleBlink() {
        removeCallbacks(blink)
        removeCallbacks(look)
        removeCallbacks(idlePose)
        if (!visible || winking || !motionEnabled) return
        if (compactIdle && expression == TraceExpression.READY) {
            if (hasWindowFocus()) postDelayed(idlePose, 1000L)
            return
        }
        // Brief glances between blinks avoid a continuous redraw while the orb is resting.
        postDelayed(look, if (expression == TraceExpression.SEARCHING) 420 else 850)
        postDelayed(blink, if (direction < 0) 3050 else 2550)
    }

    fun show(next: TraceExpression) {
        if (expression == next) return
        expression = next
        if (winking) return
        stopGaze()
        removeCallbacks(settle)
        transition(next, 310)
        scheduleBlink()
    }

    /** A single acknowledgement per successful write, even if another scan starts right away. */
    fun saved() {
        if (!motionEnabled) return
        if (!visible) { pendingSave = true; return }
        stopGaze()
        removeCallbacks(blink)
        removeCallbacks(settle)
        winking = true
        transition(TraceExpression.SAVED, 240)
        postDelayed(settle, 720)
    }

    override fun getAccessibilityClassName(): CharSequence =
        if (isClickable) android.widget.ImageButton::class.java.name else super.getAccessibilityClassName()

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        if (!visible) {
            stopGaze()
            removeCallbacks(blink)
            removeCallbacks(settle)
            animator.cancel()
            winking = false
            from = expression
            to = expression
            progress = 1f
        } else if (pendingSave) {
            pendingSave = false
            saved()
        } else scheduleBlink()
    }

    private fun transition(next: TraceExpression, millis: Long) {
        animator.cancel()
        from = if (progress < .5f) from else to
        to = next
        if (visible && from != next && motionEnabled) {
            animator.duration = millis
            animator.start()
        } else {
            progress = 1f
            invalidate()
        }
    }

    private data class Pose(val holdMs: Long, val gaze: Float = 0f, val blink: Float = 0f)

    private companion object {
        val idlePoses = listOf(
            Pose(36, .10f), Pose(36, .35f), Pose(36, .65f), Pose(36, .90f), Pose(350, 1f),
            Pose(36, .90f), Pose(36, .65f), Pose(36, .35f), Pose(36, .10f), Pose(1600),
            Pose(32, blink = .18f), Pose(32, blink = .60f), Pose(32, blink = .88f), Pose(70, blink = 1f),
            Pose(32, blink = .88f), Pose(32, blink = .60f), Pose(32, blink = .18f), Pose(3600)
        )
    }

    private fun curve(canvas: Canvas, a: FloatArray, b: FloatArray) {
        fun at(i: Int) = a[i] + (b[i] - a[i]) * progress
        line.rewind()
        line.moveTo(at(0), at(1))
        for (i in 2 until a.size step 6)
            line.cubicTo(at(i), at(i+1), at(i+2), at(i+3), at(i+4), at(i+5))
        canvas.drawPath(line, ink)
    }

    override fun onDraw(canvas: Canvas) {
        val side = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom)
        if (side <= 0) return
        canvas.save()
        canvas.translate((width - side) / 2f, (height - side) / 2f)
        canvas.scale(side / 128f, side / 128f)
        ink.style = Paint.Style.FILL
        ink.alpha = 255
        ink.shader = body
        canvas.drawPath(shell, ink)
        ink.shader = glow
        canvas.drawPath(shell, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 1.45f
        ink.shader = edge
        canvas.drawPath(shell, ink)
        ink.strokeWidth = from.weight + (to.weight - from.weight) * progress
        canvas.save()
        canvas.translate(glance * (if (expression == TraceExpression.SEARCHING) 9f else 6f), -kotlin.math.abs(glance) * 2.5f)
        ink.shader = blue
        curve(canvas, from.left, to.left)
        ink.shader = purple
        curve(canvas, from.right, to.right)
        canvas.restore()
        ink.strokeWidth = 8.1f
        ink.shader = smile
        // Blinking changes the eyes only. Preserve the active expression's smile and color.
        val start = if (from == TraceExpression.BLINK) expression else from
        val end = if (to == TraceExpression.BLINK) expression else to
        curve(canvas, start.mouth, end.mouth)
        val mint = when {
            start.mint == end.mint -> if (end.mint) 1f else 0f
            end.mint -> progress
            else -> 1f - progress
        }
        if (mint > 0f) {
            ink.shader = null
            ink.color = 0xff81ffe2.toInt()
            ink.alpha = (255 * mint).toInt()
            canvas.drawPath(line, ink)
        }
        canvas.restore()
    }
}

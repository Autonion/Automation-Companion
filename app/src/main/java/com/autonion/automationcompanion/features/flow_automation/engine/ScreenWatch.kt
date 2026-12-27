package com.autonion.automationcompanion.features.flow_automation.engine

import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.flow_automation.engine.executors.VisualTriggerNodeExecutor
import com.autonion.automationcompanion.features.flow_automation.model.*
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrEngine
import kotlinx.coroutines.*

/** No screen contents are inspected while the user navigates to a prepared starting page. */
internal suspend fun confirmScreen(pkg: String, paused: () -> Boolean) = withContext(Dispatchers.Main.immediate) {
    val service = checkNotNull(AccessibilityRouter.getService()) { "Enable Accessibility to continue." }
    RecorderWindow.requireEligible(pkg, service)
    val wm = service.getSystemService(WindowManager::class.java)
    val name = service.packageManager.getLaunchIntentForPackage(pkg)?.resolveActivityInfo(service.packageManager, 0)
        ?.loadLabel(service.packageManager) ?: pkg
    val ready = CompletableDeferred<Unit>()
    val button = Button(service).apply {
        text = "Open $name · Tap when ready"
        isAllCaps = false
        setOnClickListener {
            if (!paused() && runCatching { RecorderWindow.foregroundPackage() }.getOrNull() == pkg) ready.complete(Unit)
            else text = if (paused()) "Resume the flow first" else "Open $name first · Try again"
        }
    }
    val layout = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = (service.resources.displayMetrics.density * 84).toInt()
    }
    wm.addView(button, layout)
    try {
        while (!ready.isCompleted) {
            check(AccessibilityRouter.getService() === service) { "Accessibility disconnected." }
            delay(150)
        }
    } finally {
        if (button.parent != null) wm.removeViewImmediate(button)
    }
    RecorderWindow.awaitForeground(pkg)
    RecorderWindow.scan(pkg)
    Unit
}

internal suspend fun runScreenWatch(
    node: FlowNode, frames: ScreenCaptureProvider?, paused: () -> Boolean
): NodeResult {
    val engine = if ((node as? ScreenMLNode)?.recordedOcr != null) OcrEngine() else null
    return try {
        watchUntilDone(node, frames, paused, engine)
    } finally {
        engine?.close()
    }
}

private suspend fun watchUntilDone(
    node: FlowNode, frames: ScreenCaptureProvider?, paused: () -> Boolean, engine: OcrEngine?
): NodeResult {
    val gate = AppearanceGate(requireNotNull(node.targetWatch))
    val image = node as? VisualTriggerNode
    val selector = (node as? ScreenMLNode)?.recordedSelector
    val ocr = (node as? ScreenMLNode)?.recordedOcr
    val usesCapture = image != null || ocr != null
    val pkg = checkNotNull(ocr?.packageName ?: selector?.packageName ?: image?.assistedPackage)
    require(node.missingTargetCondition == null)
    if (usesCapture) checkNotNull(frames) { "Share the screen to match the target." }
    else require(selector?.identifiable == true && node is ScreenMLNode && node.recordedMessage == null &&
        node.recordedSearchQuery == null && node.recordedTextSource == null)
    val vision = image?.let { VisualTriggerNodeExecutor(frames) }
    var previous: WindowStamp? = null
    while (!gate.complete) {
        currentCoroutineContext().ensureActive()
        if (paused()) {
            gate.interrupted()
            if (usesCapture) frames?.suspendFrames()
            delay(200)
            continue
        }
        // A protected, missing or different window can never prove that a target disappeared.
        val pollStarted = SystemClock.elapsedRealtime()
        val scan = try {
            withTimeoutOrNull(5000) { RecorderWindow.scan(pkg) }
        } catch (e: CancellationException) { throw e }
        catch (_: IllegalStateException) { null }
        if (scan == null) {
            gate.interrupted()
            if (usesCapture) frames?.suspendFrames()
            // Retry the full shareability check once after a fold. The handoff itself
            // cannot establish absence or authorize a tap.
            val before = previous
            previous = null
            if (before != null && RecorderWindow.awaitResize(pkg, before)) continue
            confirmScreen(pkg, paused)
            continue
        }
        if (previous != scan.stamp) gate.interrupted()
        previous = scan.stamp
        var dispatching = false
        var waitMs = 550L
        try {
            val check = gate.nextCheck(SystemClock.elapsedRealtime())
            // Tapping text requires a second fresh frame and recognition pass to verify
            // the line hasn't moved. On large displays one pass can take over 3 seconds.
            val timeoutMs = if (ocr != null && check == WatchCheck.TAP) 12_000L else 6_000L
            val visible = withTimeout(timeoutMs) {
                fun beforeDispatch() {
                    coroutineContext.ensureActive()
                    if (paused()) throw RecorderWindowChanged()
                    RecorderWindow.verify(pkg, scan.stamp)
                    dispatching = true
                }
                if (ocr != null) {
                    TraceOcr.observe(ocr, requireNotNull(frames), scan.stamp, check, engine, ::beforeDispatch)
                } else if (image != null) {
                    requireNotNull(vision).observeImage(image, scan.stamp, check, ::beforeDispatch)
                } else {
                    val target = requireNotNull(selector)
                    val hits = scan.matchingControls(target)
                    check(hits.size <= 1) { "More than one control matches the watched target." }
                    if (hits.isNotEmpty() && check != WatchCheck.PRESENCE) {
                        delay(150)
                        val fresh = RecorderWindow.scan(pkg, scan.stamp).matchingControls(target).singleOrNull()
                        if (fresh == null || fresh.bounds != hits.single().bounds) throw RecorderWindowChanged()
                        if (check == WatchCheck.TAP) {
                            beforeDispatch()
                            check(fresh.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "The control declined the tap." }
                        }
                    }
                    hits.isNotEmpty()
                }
            }
            if (dispatching) gate.tapped(SystemClock.elapsedRealtime())
            else if (paused()) gate.interrupted() else {
                gate.observe(visible)
                // Count capture time toward the poll period while waiting for
                // disappearance. Keep the full gap between two verified misses.
                if (usesCapture && check == WatchCheck.PRESENCE && visible) {
                    waitMs = (waitMs - (SystemClock.elapsedRealtime() - pollStarted)).coerceAtLeast(100L)
                }
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            check(!dispatching) { "Tap completion is uncertain. Check the app before restarting." }
            gate.interrupted()
        } catch (e: RecorderWindowChanged) {
            if (dispatching) throw e
            gate.interrupted()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (dispatching || !usesCapture || frames?.isActive() != true) throw e
            frames.suspendFrames()
            if (!RecorderWindow.awaitResize(pkg, scan.stamp)) throw e
            previous = null
            gate.interrupted()
        }
        if (!gate.complete) delay(waitMs)
    }
    return NodeResult.Success
}

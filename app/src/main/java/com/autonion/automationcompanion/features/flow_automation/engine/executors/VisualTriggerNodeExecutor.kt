package com.autonion.automationcompanion.features.flow_automation.engine.executors

import com.autonion.automationcompanion.features.flow_automation.engine.PlaybackBar
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
import com.autonion.automationcompanion.features.flow_automation.engine.playbackBar
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.autonion.automationcompanion.features.flow_automation.recorder.AssistedRecording
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindowChanged
import com.autonion.automationcompanion.features.flow_automation.recorder.WindowStamp
import android.graphics.PointF
import android.util.Log
import android.os.SystemClock
import com.autonion.automationcompanion.core.vision.MatchResultNative
import com.autonion.automationcompanion.core.vision.TapBounds
import com.autonion.automationcompanion.core.vision.predictMovingTap
import com.autonion.automationcompanion.core.vision.remapVisionBounds
import com.autonion.automationcompanion.features.visual_trigger.models.VisionMatchMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.autonion.automationcompanion.core.vision.VisionNativeBridge
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTapRunner
import com.autonion.automationcompanion.features.flow_automation.engine.NodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.FlowCaptureFrames
import com.autonion.automationcompanion.features.flow_automation.engine.RetryInterval
import com.autonion.automationcompanion.features.flow_automation.model.FlowContext
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.EdgeCondition
import com.autonion.automationcompanion.features.flow_automation.model.GestureNode
import com.autonion.automationcompanion.features.flow_automation.model.GestureType
import com.autonion.automationcompanion.features.flow_automation.model.singleRecordedSwipe
import com.autonion.automationcompanion.features.flow_automation.model.VisualTriggerNode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionPreset
import com.autonion.automationcompanion.features.visual_trigger.models.ExecutionMode
import com.autonion.automationcompanion.features.visual_trigger.models.TapDispatchMode
import com.autonion.automationcompanion.features.visual_trigger.models.VisionAction
import com.autonion.automationcompanion.features.visual_trigger.models.VisionRegion
import com.autonion.automationcompanion.features.visual_trigger.service.VisionActionExecutor
import com.autonion.automationcompanion.features.visual_trigger.service.AwaitGestureCompletion

private const val TAG = "VisualTriggerExecutor"

internal val VisualTriggerNode.assistedImageWaitMs: Long
    get() = imageWaitMs.coerceIn(1_000L, 30_000L)

internal fun VisualTriggerNode.withAssistedImageWaitMs(millis: Long): VisualTriggerNode {
    val wait = millis.coerceIn(1_000L, 30_000L)
    // Leave the existing budget for foreground verification, settling and dispatch.
    return copy(imageWaitMs = wait, customImageWait = true, timeoutMs = maxOf(timeoutMs, wait + 9_000L))
}

/** Only a direct, untimed swipe-and-recheck loop is a scrolling search. */
internal fun VisualTriggerNode.imageWaitFor(graph: FlowGraph?): Long {
    if (graph == null || assistedPackage == null || customImageWait || imageWaitMs != 6_000L) return assistedImageWaitMs
    val missing = EdgeCondition.IfNotImageFound(outputContextKey)
    val edge = graph.outgoingEdges(id).singleOrNull {
        it.condition == missing || it.isFailurePath && (it.condition == null || it.condition is EdgeCondition.Always)
    } ?: return assistedImageWaitMs
    val swipe = graph.nodeById(edge.toNodeId) as? GestureNode ?: return assistedImageWaitMs
    val back = graph.outgoingEdges(swipe.id).singleOrNull() ?: return assistedImageWaitMs
    if (back.toNodeId != id || back.isFailurePath || back.condition != null && back.condition !is EdgeCondition.Always)
        return assistedImageWaitMs
    val scroll = when {
        swipe.recordedBackPackage != null -> false
        swipe.recordedSwipe != null -> !swipe.recordedSwipe.untilEnd
        swipe.recordedActionsJson.isNotBlank() -> swipe.singleRecordedSwipe() != null
        else -> swipe.gestureType == GestureType.SWIPE
    }
    return if (scroll) 1_000L else assistedImageWaitMs
}

/** A second matching location is an error, never a missing image or permission to tap the first hit. */
internal fun Array<MatchResultNative>.regionHit(regionId: Int, requireUnique: Boolean): MatchResultNative? {
    val hits = filter { it.id == regionId && it.matched }
    check(!requireUnique || hits.size <= 1) { "The image matches multiple locations. Narrow the search area." }
    return hits.firstOrNull()
}

/**
 * Executor for [VisualTriggerNode].
 *
 * Captures the current screen via [FlowCaptureFrames], loads the template
 * image, and runs native OpenCV template matching through [VisionNativeBridge].
 * Writes match coordinates to [FlowContext] on success.
 */
class VisualTriggerNodeExecutor(
    private val screenCaptureProvider: FlowCaptureFrames? = null
) : NodeExecutor {

    override suspend fun execute(node: FlowNode, context: FlowContext): NodeResult {
        val vtNode = node as? VisualTriggerNode
            ?: return NodeResult.Failure("Expected VisualTriggerNode but got ${node::class.simpleName}")

        if (vtNode.recordedImage != null) return RecordedTapRunner.run(vtNode, screenCaptureProvider, missKey = context.graph?.missKey(node))

        clearMatchOutput(context, vtNode.outputContextKey)
        val provider = screenCaptureProvider
            ?: return NodeResult.Failure("Screen capture not available — MediaProjection not started", allowRecovery = false)

        if (vtNode.visionPresetJson.isNotEmpty()) {
            val result = withContext(AwaitGestureCompletion) { executePreset(vtNode, provider, context) }
            return if (result is NodeResult.Failure) result.copy(allowRecovery = false) else result
        }

        if (vtNode.templateImagePath.isBlank()) {
            return NodeResult.Failure("No template image configured")
        }

        Log.d(TAG, "Visual trigger: template=${vtNode.templateImagePath}, threshold=${vtNode.threshold}")

        // 1. Decode the template image from disk
        val templateBitmap = BitmapFactory.decodeFile(vtNode.templateImagePath)
            ?: return NodeResult.Failure("Failed to decode the saved template image.", allowRecovery = false)

        // 2. Capture the current screen
        var screenBitmap: Bitmap? = null
        try {
            screenBitmap = provider.captureFrame()
                ?: return NodeResult.Failure("Failed to capture screen frame", allowRecovery = false)
            // 3. Load template into the native bridge with a unique ID
            // Use hashCode as integer ID for the native bridge
            val templateId = vtNode.id.hashCode()
            VisionNativeBridge.clearTemplates()
            VisionNativeBridge.addTemplate(
                templateId,
                templateBitmap,
                vtNode.searchRegionX,
                vtNode.searchRegionY,
                vtNode.searchRegionWidth,
                vtNode.searchRegionHeight,
                vtNode.threshold,
                allowFullscreenFallback = false,
                trackRoiToMatch = false
            )

            // 4. Run native template matching
            val results = VisionNativeBridge.match(screenBitmap)

            // 5. Find our template result
            val match = results.firstOrNull { it.id == templateId }

            if (match != null && match.matched) {
                Log.d(TAG, "  ✓ Match found: score=${match.score}, at=(${match.x},${match.y}), size=${match.width}x${match.height}")

                // Write match coordinates to FlowContext
                val cx = match.x + match.width / 2
                val cy = match.y + match.height / 2
                context.put("${vtNode.outputContextKey}_found", true)
                context.put("${vtNode.outputContextKey}_x", cx)
                context.put("${vtNode.outputContextKey}_y", cy)
                context.put("${vtNode.outputContextKey}_width", match.width)
                context.put("${vtNode.outputContextKey}_height", match.height)
                context.put("${vtNode.outputContextKey}_score", match.score)
                context.put(vtNode.outputContextKey, "${cx},${cy}")

                return NodeResult.Success
            } else {
                val score = match?.score ?: 0f
                Log.d(TAG, "  ✗ No match above threshold (score=$score, need≥${vtNode.threshold})")
                return recordMiss(context, vtNode.outputContextKey)
            }
        } finally {
            templateBitmap.recycle()
            screenBitmap?.recycle()
            VisionNativeBridge.clearTemplates()
        }
    }

    private fun storePoint(context: FlowContext, key: String, point: PointF) {
        context.put(key + "_x", point.x)
        context.put(key + "_y", point.y)
        context.put(key, point.x.toString() + "," + point.y)
    }

    private fun clearMatchOutput(context: FlowContext, key: String) {
        context.remove(key)
        for (suffix in listOf("found", "x", "y", "width", "height", "score", "count")) {
            context.remove("${key}_$suffix")
        }
    }

    private fun recordMiss(context: FlowContext, key: String): NodeResult.NoImageMatch {
        clearMatchOutput(context, key)
        context.put(key, "not_found")
        context.put("${key}_found", false)
        context.put("${key}_count", 0)
        return NodeResult.NoImageMatch(key)
    }

    private class AppWindow(val pkg: String, val stamp: WindowStamp, val imageWaitMs: Long, val bar: PlaybackBar?,
                            regions: List<VisionRegion>) {
        // Assisted matching never falls back outside the saved regions. On display
        // capture avoid moving Stop or acquiring a second frame for unrelated pixels.
        private val search = Rect().apply { regions.forEach { union(it.toSearchRect()) } }
        fun captureArea(): Rect = bounds().also {
            if (AssistedRecording.displayCapture && !search.isEmpty) it.intersect(search)
        }
        var dispatchStarted = false
        fun dispatchBounds(point: PointF) = verify(point).also { dispatchStarted = true }
        fun bounds(): Rect = RecorderWindow.imageBounds(pkg, stamp, bar)
        fun verify(point: PointF): Rect = bounds().also {
            check(it.contains(point.x.toInt(), point.y.toInt())) { "The target is outside the selected app." }
            if (bar?.bounds?.contains(point.x.toInt(), point.y.toInt()) == true) {
                throw RecorderWindowChanged("Move Stop away from the target and try again.")
            }
        }
    }

    private suspend fun capture(provider: FlowCaptureFrames, app: AppWindow?): Bitmap? =
        if (app == null) {
            provider.requestFreshFrame()
            provider.captureFrame()
        } else RecordedTapRunner.displayFrame(provider, app.pkg, app.stamp, app.captureArea(), SystemClock.uptimeMillis(), app.bar)

    private suspend fun matchStatic(initial: Bitmap, provider: FlowCaptureFrames, app: AppWindow?): Array<MatchResultNative> {
        var hits = VisionNativeBridge.match(initial)
        // A timed swipe loop checks continuously between gestures. Do not spend the
        // entire initial image wait again on every miss.
        val waitMs = app?.imageWaitMs ?: 200L
        val remaining = kotlinx.coroutines.currentCoroutineContext()[RetryInterval]?.remainingMs()
        val deadline = SystemClock.uptimeMillis() + minOf(waitMs, remaining ?: waitMs)
        do {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0 || hits.any { it.matched }) return hits
            kotlinx.coroutines.delay(minOf(100L, left))
            val frame = checkNotNull(capture(provider, app)) { "Could not recheck the image on screen." }
            hits = try { VisionNativeBridge.match(frame) } finally { frame.recycle() }
        } while (SystemClock.uptimeMillis() < deadline)
        return hits
    }

    private suspend fun settledPoints(
        provider: FlowCaptureFrames, app: AppWindow?, targets: List<Pair<VisionRegion, PointF>>
    ): List<PointF>? {
        // Move before the two confirmation samples, never after the final check.
        app?.bar?.avoid(targets.map { it.second })
        return confirmStaticImages(
            initial = targets.map { (region, point) -> ImageCenter(region.id, point.x, point.y) },
            requireUnique = app != null,
            allowMiss = app?.dispatchStarted == false,
            nowMs = SystemClock::uptimeMillis
        ) {
            kotlinx.coroutines.delay(80)
            val frame = checkNotNull(capture(provider, app)) { "Could not confirm the image on screen." }
            try { VisionNativeBridge.match(frame) } finally { frame.recycle() }
        }?.map { PointF(it.x, it.y) }
    }

    /** Use the original capture for every resize, so folding back never compounds rounding. */
    private fun VisionPreset.forDisplay(stamp: WindowStamp): VisionPreset = copy(regions = regions.map { region ->
        var width = region.sourceWidth
        var height = region.sourceHeight
        if (width <= 0 || height <= 0) {
            val path = region.sourceCapturePath ?: captureImagePath ?: return@map region
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, size)
            width = size.outWidth
            height = size.outHeight
        }
        if (width <= 0 || height <= 0 || (width == stamp.width && height == stamp.height)) return@map region
        val rect = region.toSearchRect()
        val mapped = remapVisionBounds(TapBounds(rect.left, rect.top, rect.right, rect.bottom),
            width, height, stamp.width, stamp.height)
        check(mapped.right > mapped.left && mapped.bottom > mapped.top) { "Search area is outside the display." }
        region.copy(searchX = mapped.left, searchY = mapped.top,
            searchWidth = mapped.right - mapped.left, searchHeight = mapped.bottom - mapped.top)
    })

    /** One fresh observation. Never dispatch while checking for disappearance. */
    internal suspend fun observeImage(node: VisualTriggerNode, stamp: WindowStamp, check: WatchCheck,
                                      beforeDispatch: () -> Unit): Boolean {
        val provider = checkNotNull(screenCaptureProvider)
        val preset = kotlinx.serialization.json.Json.decodeFromString<VisionPreset>(node.visionPresetJson)
        val region = checkNotNull(preset.forDisplay(stamp).regions.singleOrNull()) { "Select one image to watch." }
        check(region.action == VisionAction.Click && region.matchMode == VisionMatchMode.STATIC) {
            "Use a single static tap region for this image."
        }
        val app = AppWindow(requireNotNull(node.assistedPackage), stamp, 0, playbackBar(), listOf(region))
        val template = checkNotNull(BitmapFactory.decodeFile(region.templatePath)) { "The image template is unavailable." }
        try {
            val area = region.toSearchRect()
            VisionNativeBridge.clearTemplates()
            VisionNativeBridge.addTemplate(region.id, template, area.left, area.top, area.width(), area.height(),
                region.matchThreshold, allowFullscreenFallback = false, trackRoiToMatch = false)
            val frame = checkNotNull(capture(provider, app))
            val matches = try { VisionNativeBridge.match(frame) } finally { frame.recycle() }
            app.bounds()
            check(matches.any { it.id == region.id }) { "Could not check the image." }
            val hit = matches.regionHit(region.id, true) ?: return false
            // Settling can keep sampling for two seconds if the target vanishes
            // mid-check. Once tapped, return this observation to the gate now.
            if (check == WatchCheck.PRESENCE) return true
            val initial = PointF(hit.x + hit.width / 2f, hit.y + hit.height / 2f)
            val point = settledPoints(provider, app, listOf(region to initial))?.single() ?: throw RecorderWindowChanged()
            if (check == WatchCheck.TAP) {
                val bounds = app.verify(point)
                beforeDispatch()
                check(withContext(AwaitGestureCompletion) { VisionActionExecutor.execute(VisionAction.Click, point, bounds) }) {
                    "Tap completion is uncertain. Check the app before restarting."
                }
            }
            return true
        } finally {
            template.recycle()
            VisionNativeBridge.clearTemplates()
        }
    }

    private suspend fun executePreset(node: VisualTriggerNode, provider: FlowCaptureFrames, context: FlowContext): NodeResult {
        try {
            val preset = kotlinx.serialization.json.Json.decodeFromString<VisionPreset>(node.visionPresetJson)
            val pkg = node.assistedPackage ?: return executePresetOnce(node, preset, provider, context, null)
            repeat(3) { attempt ->
                var app: AppWindow? = null
                try {
                    RecorderWindow.awaitForeground(pkg)
                    val before = RecorderWindow.scan(pkg)
                    val mapped = preset.forDisplay(before.stamp)
                    val target = AppWindow(pkg, before.stamp, node.imageWaitFor(context.graph), playbackBar(), mapped.regions)
                    app = target
                    target.bounds()
                    val result = executePresetOnce(node, mapped, provider, context, target)
                    if (result is NodeResult.NoImageMatch) target.bounds()
                    if (result == NodeResult.Success && node.recordedSearchResult) {
                        RecordedTapRunner.awaitOpenedResult(pkg, null, before.controls.map { it.selector }.toSet())
                    }
                    return result
                } catch (changed: RecorderWindowChanged) {
                    clearMatchOutput(context, node.outputContextKey)
                    if (app?.dispatchStarted == true || attempt == 2) throw changed
                    Log.d(TAG, "App window changed before dispatch; acquiring a fresh observation")
                }
            }
            error("The results window did not settle.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed playing back preset: ${e.javaClass.simpleName}")
            return NodeResult.Failure(e.message ?: "Could not execute the vision preset")
        }
    }

    private suspend fun executePresetOnce(node: VisualTriggerNode, preset: VisionPreset, provider: FlowCaptureFrames,
                                          context: FlowContext, app: AppWindow?): NodeResult {
        if (preset.regions.isEmpty()) return NodeResult.Failure("No image regions configured")
        Log.d(TAG, "Playing back VisionPreset with ${preset.regions.size} regions, mode: ${preset.executionMode}")

        if (preset.executionMode == ExecutionMode.DETECT_ONLY) {
            if (preset.regions.any { it.matchMode == VisionMatchMode.MOVING }) {
                return executeMovingPreset(node, preset, provider, context, app)
            }
            return executeDetectOnlyPreset(node, preset, provider, context, app)
        }

        var acted = false
        var scannedRegion = false
        for (region in preset.regions) {
            val templateBitmap = BitmapFactory.decodeFile(region.templatePath)
            if (templateBitmap == null) {
                Log.e(TAG, "Failed to decode region template: ${region.templatePath}")
                if (app != null || preset.executionMode == ExecutionMode.MANDATORY_SEQUENTIAL) {
                    return NodeResult.Failure("Failed to decode region template")
                }
                continue
            }

            // Allow UI to update
            kotlinx.coroutines.delay(200)

            val screenBitmap = try { capture(provider, app) } catch (e: Exception) {
                templateBitmap.recycle()
                throw e
            }
            if (screenBitmap == null) {
                templateBitmap.recycle()
                return NodeResult.Failure("Failed to capture screen frame")
            }

            try {
                VisionNativeBridge.clearTemplates()
                val searchRect = region.toSearchRect()
                VisionNativeBridge.addTemplate(
                    region.id,
                    templateBitmap,
                    searchRect.left,
                    searchRect.top,
                    searchRect.width(),
                    searchRect.height(),
                    region.matchThreshold,
                    allowFullscreenFallback = app == null && region.customSearchRect() == null,
                    trackRoiToMatch = app == null && region.customSearchRect() == null
                )
                val results = matchStatic(screenBitmap, provider, app)
                check(app == null || results.any { it.id == region.id }) { "Could not verify the selected image." }
                scannedRegion = true
                val match = results.regionHit(region.id, requireUnique = app != null)

                if (match != null) {
                    val initial = PointF(match.x + match.width / 2f, match.y + match.height / 2f)
                    val point = settledPoints(provider, app, listOf(region to initial))?.single()
                    if (point == null) {
                        if (preset.executionMode == ExecutionMode.MANDATORY_SEQUENTIAL)
                            return recordMiss(context, node.outputContextKey)
                        continue
                    }
                    val cx = point.x
                    val cy = point.y
                    Log.d(TAG, "Region ${region.id} matched at ($cx, $cy) score: ${match.score}")

                    context.put("${node.outputContextKey}_found", true)
                    context.remove("${node.outputContextKey}_count")
                    context.put("${node.outputContextKey}_x", cx)
                    context.put("${node.outputContextKey}_y", cy)
                    context.put("${node.outputContextKey}_width", match.width)
                    context.put("${node.outputContextKey}_height", match.height)
                    context.put("${node.outputContextKey}_score", match.score)
                    context.put(node.outputContextKey, "${cx},${cy}")

                    val success = VisionActionExecutor.execute(region.action, point, app?.dispatchBounds(point))
                    check(success) { "The image action was interrupted." }
                    acted = true

                    // Add delay to let UI settle before next region
                    kotlinx.coroutines.delay(500)
                } else {
                    Log.d(TAG, "Region ${region.id} not found above threshold")
                    if (preset.executionMode == ExecutionMode.MANDATORY_SEQUENTIAL) {
                        if (acted) return NodeResult.Failure("A later image was missing after an action completed.")
                        return recordMiss(context, node.outputContextKey)
                    }
                    // OPTIONAL_SEQUENTIAL: continue to next region
                }
            } finally {
                templateBitmap.recycle()
                screenBitmap.recycle()
                VisionNativeBridge.clearTemplates()
            }
        }

        if (scannedRegion && !acted) return recordMiss(context, node.outputContextKey)
        return if (scannedRegion) NodeResult.Success else NodeResult.Failure("No region templates could be decoded")
    }

    private suspend fun executeDetectOnlyPreset(
        node: VisualTriggerNode,
        preset: VisionPreset,
        provider: FlowCaptureFrames,
        context: FlowContext,
        app: AppWindow?
    ): NodeResult {
        val loadedTemplates = mutableListOf<Pair<VisionRegion, Bitmap>>()
        var screenBitmap: Bitmap? = null

        try {
            preset.regions.forEach { region ->
                val templateBitmap = BitmapFactory.decodeFile(region.templatePath)
                if (templateBitmap == null) {
                    Log.e(TAG, "Failed to decode region template: ${region.templatePath}")
                } else {
                    loadedTemplates.add(region to templateBitmap)
                }
            }

            if (loadedTemplates.isEmpty()) {
                return NodeResult.Failure("No region templates could be decoded")
            }
            if (app != null && loadedTemplates.size != preset.regions.size) {
                return NodeResult.Failure("A target image is missing. Reopen Image Match to select it again.")
            }

            kotlinx.coroutines.delay(200)

            screenBitmap = capture(provider, app)
                ?: return NodeResult.Failure("Failed to capture screen frame")

            VisionNativeBridge.clearTemplates()
            loadedTemplates.forEach { (region, templateBitmap) ->
                val searchRect = region.toSearchRect()
                VisionNativeBridge.addTemplate(
                    region.id,
                    templateBitmap,
                    searchRect.left,
                    searchRect.top,
                    searchRect.width(),
                    searchRect.height(),
                    region.matchThreshold,
                    allowFullscreenFallback = false,
                    trackRoiToMatch = false
                )
            }

            val results = matchStatic(screenBitmap, provider, app)
            check(app == null || preset.regions.all { region -> results.any { it.id == region.id } }) {
                "Could not verify all selected images."
            }
            val matchesById = results.filter { it.matched }.groupBy { it.id }
            val matchedActions = mutableListOf<Pair<VisionRegion, PointF>>()

            preset.regions.forEach { region ->
                val matches = matchesById[region.id] ?: return@forEach
                check(app == null || matches.size == 1) { "The selected image matches more than one location." }
                matches.forEach { match ->
                    val cx = match.x + match.width / 2f
                    val cy = match.y + match.height / 2f
                    Log.d(TAG, "Region ${region.id} matched at ($cx, $cy) score: ${match.score}")

                    context.put("${node.outputContextKey}_found", true)
                    context.put("${node.outputContextKey}_x", cx)
                    context.put("${node.outputContextKey}_y", cy)
                    context.put("${node.outputContextKey}_width", match.width)
                    context.put("${node.outputContextKey}_height", match.height)
                    context.put("${node.outputContextKey}_score", match.score)
                    context.put(node.outputContextKey, "${cx},${cy}")

                    matchedActions.add(region to PointF(cx, cy))
                }
            }

            if (matchedActions.isEmpty()) {
                if (loadedTemplates.size != preset.regions.size) {
                    return NodeResult.Failure("Could not check all region templates")
                }
                Log.d(TAG, "DETECT_ONLY: no regions matched")
                return recordMiss(context, node.outputContextKey)
            }
            context.put("${node.outputContextKey}_count", matchedActions.size)

            val sequentialActions = matchedActions.toMutableList()
            val concurrentTaps = matchedActions.filter { (region, _) ->
                region.action is VisionAction.Click
            }

            if (preset.tapDispatchMode == TapDispatchMode.CONCURRENT && concurrentTaps.size > 1) {
                val maxConcurrentTaps = VisionActionExecutor.maxConcurrentTapCount()
                check(concurrentTaps.size <= maxConcurrentTaps) { "Too many simultaneous taps for this device." }
                val points = checkNotNull(settledPoints(provider, app, concurrentTaps))
                points.forEach { app?.verify(it) }
                app?.dispatchStarted = true
                check(VisionActionExecutor.executeMultiTap(points)) { "The image taps were interrupted." }
                storePoint(context, node.outputContextKey, points.last())
                sequentialActions.removeAll(concurrentTaps.toSet())
            }

            for (target in sequentialActions) {
                val point = settledPoints(provider, app, listOf(target))?.single()
                    ?: return recordMiss(context, node.outputContextKey)
                check(VisionActionExecutor.execute(target.first.action, point, app?.dispatchBounds(point))) {
                    "The image action was interrupted."
                }
                storePoint(context, node.outputContextKey, point)
            }

            return NodeResult.Success
        } finally {
            loadedTemplates.forEach { (_, templateBitmap) ->
                if (!templateBitmap.isRecycled) templateBitmap.recycle()
            }
            screenBitmap?.let { if (!it.isRecycled) it.recycle() }
            VisionNativeBridge.clearTemplates()
        }
    }

    private suspend fun executeMovingPreset(
        node: VisualTriggerNode, preset: VisionPreset,
        provider: FlowCaptureFrames, context: FlowContext, app: AppWindow?
    ): NodeResult {
        if (preset.regions.any { it.matchMode == VisionMatchMode.MOVING &&
                (it.customSearchRect() == null || it.action !is VisionAction.Click) }) {
            return NodeResult.Failure("Moving objects require a search area and Tap action")
        }
        VisionNativeBridge.clearTemplates()
        try {
            preset.regions.forEach { region ->
                val bitmap = BitmapFactory.decodeFile(region.templatePath)
                    ?: return NodeResult.Failure("Cannot load target ${region.id}")
                try {
                    val roi = region.toSearchRect()
                    VisionNativeBridge.addTemplate(region.id, bitmap, roi.left, roi.top, roi.width(), roi.height(),
                        region.effectiveThreshold, allowFullscreenFallback = false, trackRoiToMatch = false,
                        moving = region.matchMode == VisionMatchMode.MOVING)
                } finally { bitmap.recycle() }
            }
            val started = SystemClock.uptimeMillis()
            val deadline = started + (app?.imageWaitMs ?: 3_000L)
            provider.requestFreshFrame()
            val byId = preset.regions.associateBy { it.id }
            var scannedFrame = false
            while (SystemClock.uptimeMillis() < deadline) {
                val area = app?.bounds()
                var stale = false
                val sample = provider.withLatestFrame((deadline - SystemClock.uptimeMillis()).coerceAtLeast(1)) { frame ->
                    val plane = frame.image.planes[0]
                    require(plane.pixelStride == 4)
                    if (app != null) {
                        check(frame.width == app.stamp.width && frame.height == app.stamp.height) { "The display size changed." }
                        if (frame.observedAtMs < started) {
                            stale = true
                            return@withLatestFrame null
                        }
                    }
                    val hits = VisionNativeBridge.matchRgba(plane.buffer, frame.width, frame.height, plane.rowStride, frame.acquiredAtMs)
                    Triple(hits, frame.acquiredAtMs, frame.width to frame.height)
                } ?: if (stale) continue else break
                scannedFrame = true
                val hits = sample.first.filter { hit ->
                    hit.matched && area?.contains(hit.x, hit.y, hit.x + hit.width, hit.y + hit.height) != false &&
                        app?.bar?.bounds?.intersects(hit.x, hit.y, hit.x + hit.width, hit.y + hit.height) != true
                }
                check(app == null || hits.distinctBy { it.id }.size == hits.size) { "The image matches more than one location." }
                val batchSize = if (preset.tapDispatchMode == TapDispatchMode.CONCURRENT) VisionActionExecutor.maxConcurrentTapCount() else 1
                var tapped = 0
                for (batch in hits.chunked(batchSize)) {
                    withContext(Dispatchers.Main.immediate) {
                        val taps = batch.mapNotNull { hit ->
                            val region = byId.getValue(hit.id)
                            if (region.matchMode == VisionMatchMode.MOVING) {
                                val roi = region.toSearchRect()
                                val point = predictMovingTap(hit, sample.second, SystemClock.uptimeMillis(),
                                    TapBounds(maxOf(0, roi.left), maxOf(0, roi.top), minOf(sample.third.first, roi.right), minOf(sample.third.second, roi.bottom)),
                                    region.tapLeadMs) ?: return@mapNotNull null
                                hit to PointF(point.x, point.y)
                            } else if (region.action is VisionAction.Click) {
                                hit to PointF(hit.x + hit.width / 2f, hit.y + hit.height / 2f)
                            } else null
                        }
                        if (taps.isEmpty()) return@withContext
                        taps.forEach { (_, point) -> app?.verify(point) }
                        app?.dispatchStarted = true
                        if (VisionActionExecutor.executeMultiTap(taps.map { it.second }, 32)) {
                            tapped += taps.size
                            val (hit, point) = taps.first()
                            context.put("${node.outputContextKey}_x", point.x)
                            context.put("${node.outputContextKey}_y", point.y)
                            context.put("${node.outputContextKey}_width", hit.width)
                            context.put("${node.outputContextKey}_height", hit.height)
                            context.put("${node.outputContextKey}_score", hit.score)
                            context.put(node.outputContextKey, "${point.x},${point.y}")
                        } else {
                            error("The image tap was interrupted.")
                        }
                    }
                }
                for (hit in hits.filter { byId.getValue(it.id).let { region ->
                        region.matchMode == VisionMatchMode.STATIC && region.action !is VisionAction.Click } }) {
                    val region = byId.getValue(hit.id)
                    val point = PointF(hit.x + hit.width / 2f, hit.y + hit.height / 2f)
                    check(VisionActionExecutor.execute(region.action, point, app?.dispatchBounds(point))) { "The image action was interrupted." }
                    tapped++
                }
                if (tapped > 0) {
                    context.put("${node.outputContextKey}_found", true)
                    context.put("${node.outputContextKey}_count", tapped)
                    return NodeResult.Success
                }
                kotlinx.coroutines.delay(16)
            }
            if (!scannedFrame) return NodeResult.Failure("Failed to capture a screen frame")
            return recordMiss(context, node.outputContextKey)
        } finally {
            VisionNativeBridge.clearTemplates()
        }
    }
}

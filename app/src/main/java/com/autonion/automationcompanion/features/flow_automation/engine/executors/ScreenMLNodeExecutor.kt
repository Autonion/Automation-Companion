package com.autonion.automationcompanion.features.flow_automation.engine.executors

import android.content.Context
import com.autonion.automationcompanion.AccessibilityRouter
import android.util.Log
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTapRunner
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindow
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderWindowChanged
import com.autonion.automationcompanion.features.flow_automation.engine.NodeExecutor
import com.autonion.automationcompanion.features.flow_automation.engine.NodeResult
import com.autonion.automationcompanion.features.flow_automation.engine.ScreenCaptureProvider
import com.autonion.automationcompanion.features.flow_automation.model.FlowContext
import com.autonion.automationcompanion.features.flow_automation.model.FlowNode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLMode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.screen_understanding_ml.core.PerceptionLayer
import com.autonion.automationcompanion.features.screen_understanding_ml.core.AccessibilityAugmenter
import com.autonion.automationcompanion.features.screen_understanding_ml.core.HybridElementMatcher
import com.autonion.automationcompanion.features.screen_understanding_ml.model.AutomationStep
import com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement
import com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionIntent
import com.autonion.automationcompanion.features.screen_understanding_ml.logic.ActionExecutor
import kotlinx.serialization.json.Json
import android.graphics.PointF
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrEngine
import com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrMatching
import com.autonion.automationcompanion.features.screen_understanding_ml.core.textElements

private const val TAG = "ScreenMLNodeExecutor"

/** Missing branches handle successful scans only. A partial sequence must never
 * loop back and repeat an already dispatched gesture. */
internal fun ScreenMLNode.missingResult(context: FlowContext, dispatched: Boolean = false): NodeResult {
    if (dispatched) return NodeResult.Failure("A later target was missing after an action.", allowRecovery = false)
    val key = context.graph?.missKey(this) ?: return NodeResult.Failure("The selected target was not found.")
    context.put("${key}_target_found", false)
    context.remove("${key}_target_x")
    context.remove("${key}_target_y")
    return NodeResult.NoImageMatch(key)
}

/**
 * Executor for [ScreenMLNode].
 *
 * Captures the current screen via [ScreenCaptureProvider] and runs
 * TFLite-based inference through [PerceptionLayer]:
 * - **OCR mode**: Collects all detected `UIElement.text` values and
 *   writes concatenated text to [FlowContext].
 * - **Object Detection mode**: Finds `UIElement` matching `targetLabel`
 *   and writes bounding-box coordinates to [FlowContext].
 */
class ScreenMLNodeExecutor(
    private val appContext: Context? = null,
    private val screenCaptureProvider: ScreenCaptureProvider? = null
) : NodeExecutor {

    override suspend fun execute(node: FlowNode, context: FlowContext): NodeResult {
        val mlNode = node as? ScreenMLNode
            ?: return NodeResult.Failure("Expected ScreenMLNode but got ${node::class.simpleName}")

        if (mlNode.recordedSelector != null || mlNode.recordedOcr != null) return RecordedTapRunner.run(mlNode, screenCaptureProvider,
            chatAfterTap = context.graph?.messageAfterChat(mlNode), context = context, missKey = context.graph?.missKey(mlNode))
        mlNode.recordedTextSource?.let { source ->
            context.remove(mlNode.outputContextKey)
            fun saveText(text: String): NodeResult {
                val selected = if (mlNode.firstLineOnly) text.lineSequence().first() else text
                if (selected.isBlank()) return NodeResult.Failure("The selected text is empty.")
                context.put(mlNode.outputContextKey, selected)
                return NodeResult.Success
            }
            if (mlNode.ifMissing != null || context.graph?.missKey(mlNode) != null) {
                val (_, match) = RecordedTapRunner.findTarget(source.packageName, mlNode.ifMissing, readText = true) { it.matchingTexts(source) }
                return saveText(match.text)
            }
            // A submitted search can return before the result is rendered.
            val deadline = SystemClock.elapsedRealtime() + 10_000L
            do {
                val value = try {
                    RecorderWindow.scan(source.packageName, readText = true).textAt(source)?.text
                } catch (_: RecorderWindowChanged) {
                    null
                }
                if (value != null) {
                    return saveText(value)
                }
                kotlinx.coroutines.delay(400)
            } while (SystemClock.elapsedRealtime() < deadline)
            return NodeResult.Failure("The approved text source did not appear or was ambiguous.")
        }

        val result = scanAndExecute(mlNode, context)
        // Failure to observe the screen must never take a "missing" path.
        return if (result is NodeResult.Failure && context.graph?.missKey(mlNode) != null)
            result.copy(allowRecovery = false) else result
    }

    private suspend fun scanAndExecute(mlNode: ScreenMLNode, context: FlowContext): NodeResult {
        Log.d(TAG, "Screen ML: mode=${mlNode.mode}")

        if (mlNode.automationStepsJson.isNotEmpty()) {
            if (mlNode.mode == ScreenMLMode.UI_ATTRIBUTE) {
                return executeStepsA11yOnly(mlNode, context)
            } else {
                val provider = screenCaptureProvider 
                    ?: return NodeResult.Failure("Screen capture not available")
                return executeSteps(mlNode, context, provider)
            }
        }

        return when (mlNode.mode) {
            ScreenMLMode.OCR -> executeOCR(mlNode, context)
            ScreenMLMode.OBJECT_DETECTION -> executeObjectDetection(mlNode, context)
            ScreenMLMode.UI_ATTRIBUTE -> executeUIAttributeSearch(mlNode, context)
        }
    }

    private suspend fun executeOCR(node: ScreenMLNode, context: FlowContext): NodeResult {
        val provider = screenCaptureProvider
            ?: return NodeResult.Failure("Screen capture not available — MediaProjection not started")
        val ctx = appContext
            ?: return NodeResult.Failure("App context not available for OCR")

        // 1. Capture the screen
        val bitmap = provider.captureFrame()
            ?: return NodeResult.Failure("Failed to capture screen frame for OCR")

        // 2. Run ML Kit text recognition
        val ocrEngine = com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrEngine()
        try {
            val result = ocrEngine.recognizeText(bitmap)
            Log.d(TAG, "OCR: recognized ${result.blocks.size} blocks, ${result.fullText.length} chars")
            DebugLogger.info(ctx, LogCategory.FLOW_BUILDER, "OCR Complete", "Recognized ${result.blocks.size} blocks, ${result.fullText.length} chars", TAG)

            // 3. Write results to FlowContext
            context.put(node.outputContextKey, result.fullText)
            context.put("${node.outputContextKey}_success", true)
            context.put("${node.outputContextKey}_block_count", result.blocks.size)

            // Write individual block texts for fine-grained access
            result.blocks.forEachIndexed { i, block ->
                context.put("${node.outputContextKey}_block_${i}", block.text)
                block.bounds?.let { b ->
                    context.put("${node.outputContextKey}_block_${i}_bounds",
                        "${b.left},${b.top},${b.right},${b.bottom}")
                }
            }

            // 4. If targetLabel set, search for it in recognized text
            if (!node.targetLabel.isNullOrBlank()) {
                val found = result.fullText.contains(node.targetLabel, ignoreCase = true)
                context.put("${node.outputContextKey}_target_found", found)

                if (found) {
                    // Find the block containing the target text and write its position
                    val candidates = result.blocks.filter {
                        it.text.contains(node.targetLabel, ignoreCase = true)
                    }
                    if (candidates.size > 1 && context.graph?.missKey(node) != null)
                        return NodeResult.Failure("More than one text block matches.", allowRecovery = false)
                    candidates.firstOrNull()?.bounds?.let { b ->
                        val cx = (b.left + b.right) / 2f
                        val cy = (b.top + b.bottom) / 2f
                        context.put("${node.outputContextKey}_target_x", cx)
                        context.put("${node.outputContextKey}_target_y", cy)
                    }
                    Log.d(TAG, "Target text found")
                    DebugLogger.success(ctx, LogCategory.FLOW_BUILDER, "OCR Target Found", "Text found on screen", TAG)
                } else {
                    Log.d(TAG, "Target text missing")
                    DebugLogger.warning(ctx, LogCategory.FLOW_BUILDER, "OCR Target Missing", "Text not found on screen", TAG)
                    return node.missingResult(context)
                }
            }

            return NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OCR recognition failed", e)
            DebugLogger.error(ctx, LogCategory.FLOW_BUILDER, "OCR Failed", "OCR error: ${e.message}", TAG)
            context.put("${node.outputContextKey}_success", false)
            return NodeResult.Failure("OCR error: ${e.message}")
        } finally {
            ocrEngine.close()
            bitmap.recycle()
        }
    }

    private suspend fun executeObjectDetection(node: ScreenMLNode, context: FlowContext): NodeResult {
        val provider = screenCaptureProvider
            ?: return NodeResult.Failure("Screen capture not available — MediaProjection not started")
        val ctx = appContext
            ?: return NodeResult.Failure("App context not available for PerceptionLayer")

        // 1. Capture the screen
        val bitmap = provider.captureFrame()
            ?: return NodeResult.Failure("Failed to capture screen frame for Object Detection")

        // 2. Run TFLite detection
        val perceptionLayer = PerceptionLayer(ctx)
        try {
            val detections = perceptionLayer.detectWithAccessibilityAugmentation(bitmap)
            Log.d(TAG, "Object Detection: detected ${detections.size} elements (YOLO + a11y)")
            DebugLogger.info(ctx, LogCategory.FLOW_BUILDER, "Detection Complete", "Detected ${detections.size} UI elements", TAG)

            // 3. Serialize all detection results
            val detectionsJson = detections.joinToString(";") { el ->
                "${el.label}:${el.bounds.left},${el.bounds.top},${el.bounds.right},${el.bounds.bottom}:${el.confidence}"
            }
            context.put(node.outputContextKey, detectionsJson)
            context.put("${node.outputContextKey}_success", true)
            context.put("${node.outputContextKey}_element_count", detections.size)

            // 4. If targetLabel specified, check for its presence
            if (node.targetLabel != null) {
                val candidates = detections.filter { it.label.equals(node.targetLabel, ignoreCase = true) }
                if (candidates.size > 1 && context.graph?.missKey(node) != null)
                    return NodeResult.Failure("More than one element matches.", allowRecovery = false)
                val target = candidates.firstOrNull()

                if (target != null) {
                    val cx = (target.bounds.left + target.bounds.right) / 2f
                    val cy = (target.bounds.top + target.bounds.bottom) / 2f
                    context.put("${node.outputContextKey}_target_found", true)
                    context.put("${node.outputContextKey}_target_x", cx)
                    context.put("${node.outputContextKey}_target_y", cy)
                    context.put("${node.outputContextKey}_target_label", target.label)
                    context.put("${node.outputContextKey}_target_confidence", target.confidence)
                    Log.d(TAG, "  ✓ Target found at ($cx, $cy), confidence=${target.confidence}")
                    DebugLogger.success(ctx, LogCategory.FLOW_BUILDER, "Target Found", "target found at ($cx,$cy) conf=${target.confidence}", TAG)
                } else {
                    context.put("${node.outputContextKey}_target_found", false)
                    Log.d(TAG, "  ✗ Target not found among ${detections.size} detections")
                    DebugLogger.warning(ctx, LogCategory.FLOW_BUILDER, "Target Missing", "target not found among ${detections.size} detections", TAG)
                    return node.missingResult(context)
                }
            }

            return NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Object detection failed", e)
            DebugLogger.error(ctx, LogCategory.FLOW_BUILDER, "Detection Failed", "Object detection error: ${e.message}", TAG)
            context.put("${node.outputContextKey}_success", false)
            return NodeResult.Failure("Object detection error: ${e.message}")
        } finally {
            perceptionLayer.close()
            bitmap.recycle()
        }
    }

    private suspend fun executeSteps(node: ScreenMLNode, context: FlowContext, provider: ScreenCaptureProvider): NodeResult {
        val ctx = appContext ?: return NodeResult.Failure("App context not available for PerceptionLayer")
        
        try {
            val steps = kotlinx.serialization.json.Json.decodeFromString<List<com.autonion.automationcompanion.features.screen_understanding_ml.model.AutomationStep>>(node.automationStepsJson)
            Log.d(TAG, "Playing back ${steps.size} ML automation steps")
            DebugLogger.info(ctx, LogCategory.FLOW_BUILDER, "ML Steps Started", "Playing back ${steps.size} automation steps", TAG)
            
            val perceptionLayer = lazy { PerceptionLayer(ctx) }
            val ocrEngine = lazy { OcrEngine() }
            val dm = ctx.resources.displayMetrics
            val screenW = dm.widthPixels.toFloat()
            val screenH = dm.heightPixels.toFloat()

            try {
                var dispatched = false
                // Subsequent actions already have a post-dispatch settling delay.
                if (steps.isNotEmpty()) kotlinx.coroutines.delay(500)
                for (step in steps.sortedBy { it.orderIndex }) {
                    Log.d(TAG, "Executing step ${step.orderIndex}")
                    
                    val isOcrStep = step.anchor.source == "ocr" || step.anchor.label.equals("Text", ignoreCase = true)

                    val foundElement: com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement? = if (isOcrStep) {
                        // OCR text step — find text on current screen
                        findTextOnScreen(step, provider, screenW, screenH, ocrEngine)
                    } else {
                        // ML element step — use hybrid matching with retry
                        findElementOnScreen(step, provider, perceptionLayer, screenW, screenH)
                    }

                    if (foundElement != null) {
                        val cx = (foundElement.bounds.left + foundElement.bounds.right) / 2f
                        val cy = (foundElement.bounds.top + foundElement.bounds.bottom) / 2f
                        Log.d(TAG, "Step ${step.orderIndex}: matched at ($cx, $cy), executing ${step.actionType}")
                        
                        val intent = com.autonion.automationcompanion.features.screen_understanding_ml.model.ActionIntent(
                            type = step.actionType,
                            targetPoint = android.graphics.PointF(cx, cy),
                            inputText = step.inputText,
                            description = "Step ${step.orderIndex}"
                        )
                        
                        currentCoroutineContext().ensureActive()
                        dispatched = true
                        val success = com.autonion.automationcompanion.features.screen_understanding_ml.logic.ActionExecutor.execute(ctx, intent)
                        if (!success && !step.isOptional) {
                            return NodeResult.Failure("Failed to execute action for step ${step.orderIndex}", allowRecovery = false)
                        }
                        
                        // Wait after action for screen to settle
                        kotlinx.coroutines.delay(1000)
                    } else {
                        Log.d(TAG, "No target for step ${step.orderIndex}")
                        if (!step.isOptional) {
                            return node.missingResult(context, dispatched)
                        }
                    }
                }
            } finally {
                if (perceptionLayer.isInitialized()) perceptionLayer.value.close()
                if (ocrEngine.isInitialized()) ocrEngine.value.close()
            }
            return NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed playing back ML automation steps")
            DebugLogger.error(ctx, LogCategory.FLOW_BUILDER, "ML Steps Failed", "Could not complete the selected steps", TAG)
            return NodeResult.Failure("Could not verify the selected ML steps.")
        }
    }
    /**
     * Find an ML-detected element (button, icon, etc.) on screen using multi-strategy matching.
     * Uses YOLO + accessibility augmented detection, then matches by:
     *   1. Text + label exact match (highest priority)
     *   2. Label + IoU spatial match
     *   3. Label + closest distance fallback
     * Retries for up to 5 seconds.
     */
    private suspend fun findElementOnScreen(
        step: com.autonion.automationcompanion.features.screen_understanding_ml.model.AutomationStep,
        provider: ScreenCaptureProvider,
        perceptionLayer: Lazy<PerceptionLayer>,
        screenW: Float,
        screenH: Float
    ): com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement? {
        val anchorBounds = step.anchor.bounds
        val anchorText = step.anchor.text
        val capW = step.captureScreenWidth
        val capH = step.captureScreenHeight

        // Pre-compute normalized anchor for resolution-independent matching
        val useNormalized = capW > 0f && capH > 0f
        val normalizedAnchor: android.graphics.RectF? = if (useNormalized) {
            android.graphics.RectF(
                anchorBounds.left / capW, anchorBounds.top / capH,
                anchorBounds.right / capW, anchorBounds.bottom / capH
            )
        } else null

        val anchorCx = (anchorBounds.left + anchorBounds.right) / 2f
        val anchorCy = (anchorBounds.top + anchorBounds.bottom) / 2f
        // Normalized anchor center for distance comparison across resolutions
        val normAnchorCx = if (capW > 0) anchorCx / capW else anchorCx
        val normAnchorCy = if (capH > 0) anchorCy / capH else anchorCy


        val timeout = 5000L
        val startTime = System.currentTimeMillis()
        var scanned = false
        while (System.currentTimeMillis() - startTime < timeout) {
            val bitmap = provider.captureFrame() ?: run {
                kotlinx.coroutines.delay(300)
                continue
            }

            scanned = true
            val curW = bitmap.width.toFloat()
            val curH = bitmap.height.toFloat()
            val detections = try {
                val live = AccessibilityAugmenter.liveMatches(step.anchor)
                check(live.size <= 1) { "More than one matching control" }
                if (live.isNotEmpty()) {
                    check(provider.isActive()) { "Screen sharing stopped" }
                    return live.single()
                }
                // A live card match above needs no visual model at all.
                val detector = perceptionLayer.value
                val detected = detector.detectWithAccessibilityAugmentation(bitmap)
                if (anchorText.isNullOrBlank()) detected else detector.enrichWithOcr(detected, bitmap)
            } finally {
                bitmap.recycle()
            }

            // Filter by matching label
            val sameLabel = detections.filter { it.label.equals(step.anchor.label, ignoreCase = true) }
            Log.d(TAG, "findElement: ${detections.size} detections, ${sameLabel.size} match label '${step.anchor.label}'")

            if (sameLabel.isEmpty()) {
                kotlinx.coroutines.delay(300)
                continue
            }

            // ── Strategy 1: Text + label match (highest priority when text is present) ──
            if (!anchorText.isNullOrBlank()) {
                val textMatches = sameLabel.filter { el ->
                    HybridElementMatcher.isTextMatching(el.text, anchorText)
                }
                if (textMatches.isNotEmpty()) {
                    // Among text matches, pick the one closest to original position
                    val best = textMatches.minByOrNull { el ->
                        normalizedDistance(el, curW, curH, normAnchorCx, normAnchorCy)
                    }!!
                    Log.d(TAG, "Found the approved text")
                    return best
                }
                // HARD GATE: If anchor text was captured, do NOT fall through to spatial/distance matches
            } else {
                // ── Strategy 2: Label + IoU spatial match (for textless elements) ──
                val iouScored = sameLabel.map { el ->
                    val iou = if (useNormalized && normalizedAnchor != null) {
                        val nEl = android.graphics.RectF(
                            el.bounds.left / curW, el.bounds.top / curH,
                            el.bounds.right / curW, el.bounds.bottom / curH
                        )
                        calculateIoU(nEl, normalizedAnchor)
                    } else {
                        calculateIoU(el.bounds, anchorBounds)
                    }
                    Pair(el, iou)
                }
                val bestIoU = iouScored.maxByOrNull { it.second }
                if (bestIoU != null && bestIoU.second > 0.1f) {
                    Log.d(TAG, "findElement: IoU match '${bestIoU.first.label}' IoU=${bestIoU.second} at ${bestIoU.first.bounds} (source=${bestIoU.first.source ?: "yolo"})")
                    return bestIoU.first
                }

                // ── Strategy 3: Closest distance fallback (for textless elements) ──
                val closest = sameLabel.minByOrNull { el ->
                    normalizedDistance(el, curW, curH, normAnchorCx, normAnchorCy)
                }
                if (closest != null) {
                    val dist = normalizedDistance(closest, curW, curH, normAnchorCx, normAnchorCy)
                    // Accept if within 30% of screen diagonal
                    if (dist < 0.3f) {
                        Log.d(TAG, "findElement: DISTANCE match '${closest.label}' dist=$dist at ${closest.bounds} (source=${closest.source ?: "yolo"})")
                        return closest
                    }
                }
            }

            kotlinx.coroutines.delay(300)
        }
        check(scanned && provider.isActive()) { "Could not capture the screen." }
        return null
    }

    /** Compute normalized distance between an element's center and an anchor point */
    private fun normalizedDistance(
        el: com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement,
        curW: Float, curH: Float,
        normAnchorCx: Float, normAnchorCy: Float
    ): Float {
        val cx = (el.bounds.left + el.bounds.right) / 2f
        val cy = (el.bounds.top + el.bounds.bottom) / 2f
        val normCx = if (curW > 0) cx / curW else cx
        val normCy = if (curH > 0) cy / curH else cy
        val dx = normCx - normAnchorCx
        val dy = normCy - normAnchorCy
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }


    /**
     * Find OCR text on the current screen. Uses live OCR + accessibility tree fallback.
     */
    private suspend fun findTextOnScreen(
        step: AutomationStep, provider: ScreenCaptureProvider,
        screenW: Float, screenH: Float, ocrEngine: Lazy<OcrEngine>
    ): UIElement? {
        require(!step.anchor.text.isNullOrBlank()) { "No text was selected." }
        var scanned = false
        val started = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - started < 5000) {
            currentCoroutineContext().ensureActive()
            OcrMatching.findBest(AccessibilityAugmenter.captureAllInteractiveElements(),
                step, screenW, screenH)?.let { return it }
            val bitmap = provider.captureFrame()
            if (bitmap != null) {
                try {
                    val result = ocrEngine.value.recognizeText(bitmap)
                    scanned = true
                    OcrMatching.findBest(result.textElements(includeBlocks = true), step,
                        bitmap.width.toFloat(), bitmap.height.toFloat())?.let { return it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "OCR attempt failed", e)
                } finally {
                    bitmap.recycle()
                }
            }
            kotlinx.coroutines.delay(200)
        }
        check(scanned && provider.isActive()) { "Could not read text from the screen." }
        return null
    }

    private suspend fun executeStepsA11yOnly(node: ScreenMLNode, context: FlowContext): NodeResult {
        val ctx = appContext ?: return NodeResult.Failure("App context not available")
        
        try {
            val steps = Json.decodeFromString<List<AutomationStep>>(node.automationStepsJson)
            Log.d(TAG, "Playing back ${steps.size} A11y-only automation steps")
            DebugLogger.info(ctx, LogCategory.FLOW_BUILDER, "A11y Steps Started", "Playing back ${steps.size} automation steps via Accessibility", TAG)

            var dispatched = false
            if (steps.isNotEmpty()) kotlinx.coroutines.delay(500)
            for (step in steps.sortedBy { it.orderIndex }) {
                Log.d(TAG, "Executing A11y step ${step.orderIndex}")
                
                val foundElement = findElementViaA11y(step, timeout = 5000L)

                if (foundElement != null) {
                    val cx = (foundElement.bounds.left + foundElement.bounds.right) / 2f
                    val cy = (foundElement.bounds.top + foundElement.bounds.bottom) / 2f
                    Log.d(TAG, "Step ${step.orderIndex}: matched via A11y at ($cx, $cy), executing ${step.actionType}")
                    
                    val intent = ActionIntent(
                        type = step.actionType,
                        targetPoint = PointF(cx, cy),
                        inputText = step.inputText,
                        description = "Step ${step.orderIndex}"
                    )
                    
                    currentCoroutineContext().ensureActive()
                    dispatched = true
                    val success = ActionExecutor.execute(ctx, intent)
                    if (!success && !step.isOptional) {
                        return NodeResult.Failure("Failed to execute action for step ${step.orderIndex}", allowRecovery = false)
                    }
                    
                    kotlinx.coroutines.delay(1000)
                } else {
                    Log.d(TAG, "No target for step ${step.orderIndex}")
                    if (!step.isOptional) {
                        return node.missingResult(context, dispatched)
                    }
                }
            }
            return NodeResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed playing back A11y automation steps")
            DebugLogger.error(ctx, LogCategory.FLOW_BUILDER, "A11y Steps Failed", "Could not complete the selected steps", TAG)
            return NodeResult.Failure("Could not verify the selected accessibility steps.")
        }
    }

    private suspend fun findElementViaA11y(step: AutomationStep, timeout: Long = 5000L): UIElement? {
        val startTime = System.currentTimeMillis()
        val anchorText = step.anchor.text

        while (System.currentTimeMillis() - startTime < timeout) {
            val elements = interactiveElements()

            // Strategy 1: Text match
            if (!anchorText.isNullOrBlank()) {
                val textMatch = elements.firstOrNull { el ->
                    HybridElementMatcher.isTextMatching(el.text, anchorText)
                }
                if (textMatch != null) return textMatch
                // HARD GATE: If anchor text was captured, do NOT fall through to position match
            } else {
                // Strategy 2: Label + closest position match (for textless elements)
                val sameLabel = elements.filter { it.label.equals(step.anchor.label, ignoreCase = true) }
                if (sameLabel.isNotEmpty()) {
                    val closest = sameLabel.minByOrNull { el ->
                        val dx = (el.bounds.centerX() - step.anchor.bounds.centerX())
                        val dy = (el.bounds.centerY() - step.anchor.bounds.centerY())
                        dx * dx + dy * dy
                    }
                    if (closest != null) return closest
                }
            }

            kotlinx.coroutines.delay(300)
        }
        return null
    }

    private fun interactiveElements(): List<UIElement> {
        check(AccessibilityRouter.isServiceConnected()) { "Accessibility disconnected." }
        val elements = AccessibilityAugmenter.captureAllInteractiveElements()
        check(elements.isNotEmpty() || AccessibilityRouter.getService()?.rootInActiveWindow != null) {
            "The app window is unavailable."
        }
        return elements
    }

    private suspend fun executeUIAttributeSearch(node: ScreenMLNode, context: FlowContext): NodeResult {
        val ctx = appContext ?: return NodeResult.Failure("App context not available")
        val elements = interactiveElements()

        val json = elements.joinToString(";") { el ->
            "${el.label}:${el.bounds.left},${el.bounds.top},${el.bounds.right},${el.bounds.bottom}:${el.confidence}"
        }
        context.put(node.outputContextKey, json)
        context.put("${node.outputContextKey}_success", true)
        context.put("${node.outputContextKey}_element_count", elements.size)

        if (node.targetLabel != null) {
            val candidates = elements.filter { it.label.equals(node.targetLabel, ignoreCase = true) }
                .ifEmpty { elements.filter { it.text?.contains(node.targetLabel, ignoreCase = true) == true } }
            if (candidates.size > 1 && context.graph?.missKey(node) != null)
                return NodeResult.Failure("More than one element matches.", allowRecovery = false)
            val target = candidates.firstOrNull()

            if (target != null) {
                val cx = (target.bounds.left + target.bounds.right) / 2f
                val cy = (target.bounds.top + target.bounds.bottom) / 2f
                context.put("${node.outputContextKey}_target_found", true)
                context.put("${node.outputContextKey}_target_x", cx)
                context.put("${node.outputContextKey}_target_y", cy)
                DebugLogger.success(ctx, LogCategory.FLOW_BUILDER, "Target Found", "target found via accessibility at ($cx, $cy)", TAG)
            } else {
                context.put("${node.outputContextKey}_target_found", false)
                DebugLogger.warning(ctx, LogCategory.FLOW_BUILDER, "Target Missing", "target not found via accessibility", TAG)
                return node.missingResult(context)
            }
        }
        return NodeResult.Success
    }

    // ─── Helpers ─────────────────────────────────────────────────────────


    private fun calculateIoU(a: android.graphics.RectF, b: android.graphics.RectF): Float {
        val iL = maxOf(a.left, b.left); val iT = maxOf(a.top, b.top)
        val iR = minOf(a.right, b.right); val iB = minOf(a.bottom, b.bottom)
        if (iR < iL || iB < iT) return 0f
        val iA = (iR - iL) * (iB - iT)
        val uA = a.width() * a.height() + b.width() * b.height() - iA
        return if (uA > 0) iA / uA else 0f
    }
}

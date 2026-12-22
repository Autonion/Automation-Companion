package com.autonion.automationcompanion.features.screen_understanding_ml.core

import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.autonion.automationcompanion.AccessibilityRouter
import com.autonion.automationcompanion.features.screen_understanding_ml.model.CapturedTextNode
import com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement
import java.util.UUID

/**
 * Augments YOLO detections by filling gaps with elements from the Accessibility tree.
 *
 * The YOLO model detects 7 classes: button, icon, input, toggle, radio, checkbox, dropdown.
 * For any interactive accessibility node that does NOT overlap an existing YOLO detection
 * (IoU < [OVERLAP_THRESHOLD]), a new [UIElement] is created with `source = "accessibility"`.
 *
 * This gives us the best of both worlds:
 * - YOLO provides visually-confirmed detections with confidence scores
 * - Accessibility fills gaps for elements the model missed (non-standard widgets, system UI, etc.)
 */
object AccessibilityAugmenter {

    private const val TAG = "A11yAugmenter"

    /** IoU threshold — if an accessibility node overlaps a YOLO detection above this, skip it */
    private const val OVERLAP_THRESHOLD = 0.3f

    /** Confidence assigned to accessibility-sourced elements */
    private const val ACCESSIBILITY_CONFIDENCE = 0.85f

    /** Maximum tree traversal depth to avoid runaway recursion */
    private const val MAX_DEPTH = 48
    private const val MAX_NODES = 2048

    /** Minimum element dimension in pixels — filter out invisible/tiny nodes */
    private const val MIN_DIMENSION = 10

    /**
     * Returns accessibility tree elements that are NOT already covered by YOLO detections.
     *
     * @param yoloElements Current YOLO detections to check for overlap.
     * @return List of gap-fill [UIElement]s with `source = "accessibility"`.
     */
    fun getUndetectedElements(yoloElements: List<UIElement>): List<UIElement> {
        val accessibilityElements = captureAllInteractiveElements()
        return filterUndetected(accessibilityElements, yoloElements)
    }

    /**
     * Capture all interactive elements from the current accessibility tree.
     * Call this WHILE the target app is in the foreground — once another activity
     * opens, rootInActiveWindow will point to the new activity's UI.
     *
     * @return List of interactive [UIElement]s with `source = "accessibility"`.
     */
    fun captureAllInteractiveElements(): List<UIElement> = capture().elements

    internal data class Snapshot(
        val elements: List<UIElement> = emptyList(),
        val text: List<CapturedTextNode> = emptyList(),
        val waitingForWebContent: Boolean = false
    ) {
        /** Unlabelled article cards acquire their children's text in tree order.
         * Use the same snapshot and containment rule in the editor and in replay. */
        fun merge(visual: List<UIElement>): List<UIElement> = OcrMatching.enrichWithText(
            visual + filterUndetected(elements, visual), text.map { it.textElement() }
        )

        fun matches(anchor: UIElement): List<UIElement> {
            val target = TextMatching.normalize(anchor.text.orEmpty())
            if (target.isBlank()) return emptyList()
            val lines = text.map { it.textElement() }
            val candidates = elements.filter { it.label.equals(anchor.label, ignoreCase = true) }
            val named = OcrMatching.enrichWithText(candidates, lines)
            val exact = named.filter { TextMatching.normalize(it.text.orEmpty()) == target }
            if (exact.isNotEmpty()) return exact
            // An age can change between recording and playback. Only a separate
            // age node inside a composite card may vary, never numbers in its title.
            return named.filterIndexed { index, el ->
                candidates[index].text.isNullOrBlank() && !el.text.isNullOrBlank() &&
                    TextMatching.sameCardWithNewAge(target, OcrMatching.containedText(el, lines))
            }
        }
    }

    internal fun detectWithText(visual: List<UIElement>): List<UIElement> = capture().merge(visual)

    /** Match at current screen coordinates even if a detector overlaps the card or
     * a scroll has moved it away from its recorded position. */
    internal fun liveMatches(anchor: UIElement): List<UIElement> {
        if (anchor.source != "accessibility" || anchor.text.isNullOrBlank()) return emptyList()
        val generation = AccessibilityRouter.windowGeneration
        val matches = capture(fresh = true).matches(anchor)
        return if (generation == AccessibilityRouter.windowGeneration) matches else emptyList()
    }

    /** The tapped overlay may be active. Only inspect the focused application, never all windows. */
    internal suspend fun captureForEditor(): Snapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val generation = AccessibilityRouter.windowGeneration
        var snapshot = capture(fresh = true)
        // Chromium can publish the toolbar before its virtual page descendants.
        for (wait in listOf(180L, 300L)) {
            if (!snapshot.waitingForWebContent) break
            kotlinx.coroutines.delay(wait)
            if (generation != AccessibilityRouter.windowGeneration) return@withContext Snapshot()
            snapshot = capture(fresh = true)
        }
        if (generation == AccessibilityRouter.windowGeneration) snapshot else Snapshot()
    }

    private fun capture(fresh: Boolean = false): Snapshot {
        val service = AccessibilityRouter.getService() ?: return Snapshot()
        return try {
            if (fresh && android.os.Build.VERSION.SDK_INT >= 33) service.clearCache()
            val focused = service.windows.firstOrNull { it.isFocused }
            val root = when {
                focused == null -> service.rootInActiveWindow
                focused.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION -> focused.root
                else -> null
            } ?: return Snapshot()
            try {
                if (fresh && android.os.Build.VERSION.SDK_INT < 33 && !root.refresh()) return Snapshot()
                if (com.autonion.automationcompanion.core.settings.ExclusionManager
                        .isExcluded(root.packageName?.toString().orEmpty())) Snapshot()
                else snapshotFrom(root)
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        } catch (failure: RuntimeException) {
            Log.w(TAG, "The foreground window changed during capture", failure)
            Snapshot()
        }
    }

    /**
     * Filter pre-captured accessibility elements to only those NOT covered by YOLO detections.
     * Use this when accessibility elements were captured earlier (e.g. pre-captured in the service)
     * and need to be merged with a new YOLO detection run.
     */
    fun filterUndetected(
        accessibilityElements: List<UIElement>,
        yoloElements: List<UIElement>
    ): List<UIElement> {
        if (accessibilityElements.isEmpty()) return emptyList()

        val gapFills = accessibilityElements.filter { accElement ->
            val overlaps = yoloElements.any { yoloElement ->
                calculateIoU(accElement.bounds, yoloElement.bounds) > OVERLAP_THRESHOLD
            }
            !overlaps
        }

        Log.d(TAG, "Accessibility augmentation: ${accessibilityElements.size} total → " +
                "${gapFills.size} gap-fills (${accessibilityElements.size - gapFills.size} overlapped with YOLO)")

        return gapFills
    }

    /** All text used by the capture editor, including descriptions on non-interactive nodes. */
    fun captureAllTextNodes(): List<CapturedTextNode> = capture().text

    internal fun textNodesFrom(root: AccessibilityNodeInfo) = snapshotFrom(root).text

    /** Web content often sits below many virtual layout nodes. A clipped or zero-size
     * parent can still expose visible children. Keep pre-order for saved text anchors. */
    internal fun snapshotFrom(root: AccessibilityNodeInfo): Snapshot {
        val elements = mutableListOf<UIElement>()
        val texts = mutableListOf<CapturedTextNode>()
        val window = Rect().also(root::getBoundsInScreen)
        var remaining = MAX_NODES
        var waitingForPage = false
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (node.isPassword) return
            if (node.isVisibleToUser) {
                val bounds = Rect().also(node::getBoundsInScreen)
                if (!bounds.isEmpty && (window.isEmpty || bounds.intersect(window))) {
                    val text = node.text?.toString()?.takeIf { it.isNotBlank() } ?: node.contentDescription?.toString()
                    val cn = node.className?.toString().orEmpty().lowercase()
                    if (cn.contains("webview") && node.childCount == 0) waitingForPage = true
                    val container = !node.isEditable && (node.isScrollable || cn.contains("webview") ||
                        cn.contains("scrollview") || cn.contains("recyclerview") || cn.contains("viewpager"))
                    if (!container && !text.isNullOrBlank()) {
                        texts.add(CapturedTextNode(text, bounds.left.toFloat(), bounds.top.toFloat(),
                            bounds.right.toFloat(), bounds.bottom.toFloat()))
                    }
                    if (!container && bounds.width() >= MIN_DIMENSION && bounds.height() >= MIN_DIMENSION) {
                        val actionable = node.isClickable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }
                        if (actionable || node.isEditable || node.isCheckable || node.isFocusable || !text.isNullOrBlank()) {
                            val label = mapToYoloLabel(cn, node) ?: if (actionable ||
                                (node.childCount == 0 && !text.isNullOrBlank())) "button" else null
                            if (label != null) elements.add(UIElement(
                                id = "a11y_${UUID.randomUUID().toString().take(8)}", label = label,
                                confidence = ACCESSIBILITY_CONFIDENCE, bounds = RectF(bounds), text = text,
                                source = "accessibility"))
                        }
                    }
                }
            }
            if (depth >= MAX_DEPTH) return
            for (i in 0 until node.childCount) {
                if (remaining-- <= 0) break
                val child = node.getChild(i) ?: continue
                try { visit(child, depth + 1) } finally {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
        }
        visit(root, 0)
        return Snapshot(elements, texts, waitingForPage)
    }

    /** Enrich YOLO bounds from the same full text snapshot and containment rule as the editor. */
    fun enrichWithAccessibilityText(
        yoloElements: List<UIElement>,
        accessibilityElements: List<UIElement>? = null
    ): List<UIElement> {
        val textElements = accessibilityElements ?: captureAllTextNodes().map { it.textElement() }
        return OcrMatching.enrichWithText(yoloElements, textElements)
    }

    /**
     * Maps an Android class name + node properties to one of the 7 YOLO labels.
     * Returns null if the node doesn't map to any detectable UI element type.
     */
    private fun mapToYoloLabel(cn: String, node: AccessibilityNodeInfo): String? {
        return when {
            // Editable fields → input
            cn.contains("edittext") || node.isEditable -> "input"
            // Buttons
            cn.contains("button") -> "button"
            // Toggles / switches
            cn.contains("switch") || cn.contains("togglebutton") -> "toggle"
            // Checkboxes
            cn.contains("checkbox") || cn.contains("compoundbutton") -> "checkbox"
            // Radio buttons
            cn.contains("radiobutton") -> "radio"
            // Dropdowns / spinners
            cn.contains("spinner") -> "dropdown"
            // Clickable images or image buttons → icon
            cn.contains("imageview") || cn.contains("imagebutton") -> "icon"
            // Text views or nodes with text
            cn.contains("textview") || !node.text.isNullOrBlank() -> "button"
            // Generic clickable or focusable views
            (node.isClickable || node.isFocusable || !node.contentDescription.isNullOrBlank())
                    && !cn.contains("scrollview") && !cn.contains("recyclerview")
                    && !cn.contains("viewpager") && !cn.contains("drawerlayout")
                    && !cn.contains("coordinatorlayout") && !cn.contains("navigationbarview")
                    && !cn.contains("toolbar") && !cn.contains("appbar")
                    && !cn.contains("viewgroup") -> "button"
            else -> null
        }
    }

    // ── IoU Calculation ─────────────────────────────────────────

    private fun calculateIoU(a: RectF, b: RectF): Float {
        val iL = maxOf(a.left, b.left)
        val iT = maxOf(a.top, b.top)
        val iR = minOf(a.right, b.right)
        val iB = minOf(a.bottom, b.bottom)
        if (iR < iL || iB < iT) return 0f
        val iA = (iR - iL) * (iB - iT)
        val uA = a.width() * a.height() + b.width() * b.height() - iA
        return if (uA > 0) iA / uA else 0f
    }
}

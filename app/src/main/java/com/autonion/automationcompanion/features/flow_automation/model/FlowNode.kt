package com.autonion.automationcompanion.features.flow_automation.model

import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedImage
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSelector
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSwipe
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedTextSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class MissingTargetAction { WAIT, SWIPE_UP }

@Serializable
data class MissingTargetCondition(val action: MissingTargetAction, val attempts: Int = 3) {
    init { require(attempts in 1..MAX_ATTEMPTS) { "Choose between 1 and $MAX_ATTEMPTS attempts." } }
    val description get() = when (action) {
        MissingTargetAction.WAIT -> "If missing, wait 1 second and check again"
        MissingTargetAction.SWIPE_UP -> "If missing, scroll down (swipe up) and check again"
    } + " (up to $attempts ${if (attempts == 1) "time" else "times"})."

    companion object { const val MAX_ATTEMPTS = 10 }
}

/**
 * The type discriminator for flow nodes.
 */
@Serializable
enum class FlowNodeType {
    @SerialName("start") START,
    @SerialName("gesture") GESTURE,
    @SerialName("visual_trigger") VISUAL_TRIGGER,
    @SerialName("screen_ml") SCREEN_ML,
    @SerialName("delay") DELAY,
    @SerialName("launch_app") LAUNCH_APP,
    @SerialName("repeat") REPEAT,
    @SerialName("clipboard") CLIPBOARD,
    @SerialName("input") INPUT
}

/**
 * Gesture interaction types.
 */
@Serializable
enum class GestureType {
    @SerialName("tap") TAP,
    @SerialName("long_press") LONG_PRESS,
    @SerialName("swipe") SWIPE,
    @SerialName("custom") CUSTOM
}

/**
 * Coordinate source — either static values or dynamic from FlowContext.
 */
@Serializable
sealed class CoordinateSource {
    @Serializable
    @SerialName("static")
    data class Static(val x: Float, val y: Float) : CoordinateSource()

    @Serializable
    @SerialName("from_context")
    data class FromContext(val key: String) : CoordinateSource()
}

/**
 * ML node operating mode.
 */
@Serializable
enum class ScreenMLMode {
    @SerialName("object_detection") OBJECT_DETECTION,
    @SerialName("ui_attribute") UI_ATTRIBUTE,
    @SerialName("ocr") OCR
}

/**
 * Clipboard operations.
 */
@Serializable
enum class ClipboardOperation {
    @SerialName("read") READ,
    @SerialName("write") WRITE
}

/**
 * Text input source.
 */
@Serializable
sealed class InputSource {
    @Serializable
    @SerialName("static")
    data class Static(val text: String) : InputSource()

    @Serializable
    @SerialName("from_context")
    data class FromContext(val key: String) : InputSource()

    @Serializable
    @SerialName("clipboard")
    data object Clipboard : InputSource()
}

// ─── Node hierarchy ────────────────────────────────────────────────────────────

/**
 * Base sealed class for all flow nodes. Uses kotlinx.serialization polymorphism.
 */
@Serializable
sealed class FlowNode {
    abstract val id: String
    abstract val nodeType: FlowNodeType
    abstract val position: NodePosition
    abstract val label: String
    /**
     * Bug #4: This field is never maintained — edges are resolved via
     * [FlowGraph.outgoingEdges] which filters by [FlowEdge.fromNodeId].
     * Kept for serialization backward compatibility with saved flows.
     */
    @Deprecated("Unused — edge lookup uses FlowGraph.outgoingEdges(nodeId) instead")
    abstract val outputEdgeIds: List<String>
    abstract val onFailureEdgeId: String?
    abstract val timeoutMs: Long
}

/**
 * Entry point of every flow. Only one per graph.
 * Optionally launches a target app before continuing.
 */
@Serializable
@SerialName("start")
data class StartNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(200f, 100f),
    override val label: String = "Start",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 10_000L,
    val appPackageName: String? = null,
    val launchFlags: Int = 0,
    val confirmOpenScreen: Boolean = false
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.START
}

/**
 * Performs a gesture (tap, swipe, long press) via Accessibility Service.
 *
 * Configuration modes:
 * 1. **Recorded** (preferred) — User records gestures via the overlay. The
 *    serialized action list is stored in [recordedActionsJson].
 * 2. **Manual** (advanced) — User sets coordinates directly via
 *    [coordinateSource] and [gestureType].
 *
 * During playback the executor checks [recordedActionsJson] first;
 * if empty it falls back to manual coordinate mode.
 */
@Serializable
@SerialName("gesture")
data class GestureNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Gesture",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 5_000L,
    val gestureType: GestureType = GestureType.TAP,
    val coordinateSource: CoordinateSource = CoordinateSource.Static(540f, 960f),
    val durationMs: Long = 100L,
    val swipeEndY: Float? = null,
    val swipeEndX: Float? = null,
    /** Serialized List<Action> JSON from gesture recording overlay. */
    val recordedActionsJson: String = "",
    val recordedSwipe: RecordedSwipe? = null,
    val recordedBackPackage: String? = null
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.GESTURE
}

/**
 * Image-based trigger that uses OpenCV template matching.
 *
 * Configuration modes:
 * 1. **Full V-Trigger preset** — User captures via the VisionTrigger overlay,
 *    defining regions + actions. Stored in [visionPresetJson].
 * 2. **Simple template** — Just [templateImagePath] + [threshold] for basic matching.
 *
 * The executor checks [visionPresetJson] first.
 */
@Serializable
@SerialName("visual_trigger")
data class VisualTriggerNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Image Match",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 15_000L,
    val templateImagePath: String = "",
    val threshold: Float = 0.8f,
    val searchRegionX: Int = 0,
    val searchRegionY: Int = 0,
    val searchRegionWidth: Int = 0,
    val searchRegionHeight: Int = 0,
    val outputContextKey: String = "match_result",
    /** Serialized VisionPreset JSON with regions and actions. */
    val visionPresetJson: String = "",
    val assistedPackage: String? = null,
    val recordedImage: RecordedImage? = null,
    val ifMissing: MissingTargetCondition? = null,
    val imageWaitMs: Long = 6_000L,
    val recordedSearchResult: Boolean = false,
    val watch: TargetWatch? = null,
    /** Distinguish an explicit six-second wait from the legacy default. */
    val customImageWait: Boolean = false
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.VISUAL_TRIGGER
}

@Serializable
data class RecordedOcr(val packageName: String, val text: String) {
    init {
        require(packageName.isNotBlank() && text.isNotBlank())
    }
}

/**
 * Screen understanding node with three detection sub-modes:
 *
 * 1. **Elements (YOLO + Accessibility)** — Requires MediaProjection. Uses YOLO model
 *    on a screenshot + accessibility tree augmentation to detect interactive UI elements.
 * 2. **OCR (Text)** — Requires MediaProjection. Uses ML Kit text recognition on a screenshot.
 * 3. **UI Attribute (Accessibility only)** — No MediaProjection needed. Reads the
 *    accessibility tree directly to detect interactive elements by their attributes
 *    (text, className, contentDescription, bounds).
 *
 * In all modes, the user flow is: Snap → Editor → Select elements → Add.
 * [automationStepsJson] stores recorded automation steps from the CaptureEditor.
 */
@Serializable
@SerialName("screen_ml")
data class ScreenMLNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Screen Understanding",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 20_000L,
    val mode: ScreenMLMode = ScreenMLMode.OBJECT_DETECTION,
    val outputContextKey: String = "ml_result",
    val targetLabel: String? = null,
    /** Serialized automation steps JSON from CaptureEditor. */
    val automationStepsJson: String = "",
    /** Path to captured screenshot used during configuration. */
    val captureImagePath: String = "",
    val recordedSelector: RecordedSelector? = null,
    val recordedMessage: com.autonion.automationcompanion.features.flow_automation.recorder.RecordedMessage? = null,
    val recordedSearchQuery: String? = null,
    val recordedSearchResult: Boolean = false,
    val ifMissing: MissingTargetCondition? = null,
    val recordedTextSource: RecordedTextSource? = null,
    val reopenSearch: com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSearchField? = null,
    val firstLineOnly: Boolean = false,
    val recordedSearchOpener: Boolean = false,
    val watch: TargetWatch? = null,
    /** A line selected by the user. Replay finds it again inside this app only. */
    val recordedOcr: RecordedOcr? = null
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.SCREEN_ML
}

/** Returns true if this node's mode requires MediaProjection screen capture. */
fun ScreenMLNode.needsMediaProjection(): Boolean =
    recordedOcr != null || (recordedSelector == null && recordedTextSource == null && mode != ScreenMLMode.UI_ATTRIBUTE)

/**
 * Simple delay node that pauses execution for a fixed duration.
 */
@Serializable
@SerialName("delay")
data class DelayNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Delay",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 60_000L,
    val delayMs: Long = 2000L
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.DELAY
}

/**
 * Launches a different app mid-flow.
 *
 * Uses PackageManager to find and launch the target app.
 * When combined with visual/ML nodes, requires full-screen MediaProjection
 * permission to avoid capture issues after the app switch.
 */
@Serializable
@SerialName("launch_app")
data class LaunchAppNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Launch App",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 10_000L,
    val appPackageName: String = "",
    val launchDelayMs: Long = 1500L,
    val awaitRecordedWindow: Boolean = false,
    val returnSource: RecordedTextSource? = null,
    val returnValueKey: String? = null
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.LAUNCH_APP
}

/**
 * Repeat/loop node — re-executes its downstream sub-graph a fixed
 * number of times, or infinitely until the flow is stopped.
 *
 * A pass ends before revisiting a node or when its path ends. A StopExecution
 * edge ends the whole flow. [repeatCount] = 0 repeats until stopped.
 * Any positive value is the exact number of iterations.
 */
@Serializable
@SerialName("repeat")
data class RepeatNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Repeat",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 600_000L,  // 10 min default for loops
    val repeatCount: Int = 1,
    val delayBetweenMs: Long = 0L,
    /** When enabled, include the time spent running the chain in the interval. */
    val fixedInterval: Boolean = false
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.REPEAT
    internal fun pauseAfter(elapsedMs: Long): Long =
        if (fixedInterval) (delayBetweenMs.coerceAtLeast(0) - elapsedMs.coerceAtLeast(0)).coerceAtLeast(0)
        else delayBetweenMs
}

/**
 * Reads from or writes to the system clipboard.
 */
@Serializable
@SerialName("clipboard")
data class ClipboardNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Clipboard",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 5_000L,
    val operation: ClipboardOperation = ClipboardOperation.READ,
    val contextKey: String = "clipboard_text",
    val inputSource: InputSource = InputSource.FromContext("clipboard_text"), // Used for WRITE operation
    val requireCurrentText: Boolean = false
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.CLIPBOARD
}

/**
 * Injects text into a target field using Accessibility ACTION_SET_TEXT.
 */
@Serializable
@SerialName("input")
data class InputNode(
    override val id: String = UUID.randomUUID().toString(),
    override val position: NodePosition = NodePosition(),
    override val label: String = "Text Input",
    override val outputEdgeIds: List<String> = emptyList(),
    override val onFailureEdgeId: String? = null,
    override val timeoutMs: Long = 5_000L,
    val inputSource: InputSource = InputSource.Static(""),
    // If true, attempt to trigger IME search/enter after setting text
    val submitAfterInput: Boolean = false,
    // By default, it sets text on the currently focused editable.
    // Future enhancements could allow specifying a target element ID.
    val targetElementId: String? = null,
    val recordedField: RecordedSelector? = null,
    val ifMissing: MissingTargetCondition? = null,
    val replaceSearchQuery: String? = null,
    val appendOnNewLine: Boolean = false,
    val firstLineOnly: Boolean = false
) : FlowNode() {
    override val nodeType: FlowNodeType = FlowNodeType.INPUT
}

/**
 * Returns a human-readable warning if required configuration is missing, or null if valid.
 */
fun FlowNode.configurationWarning(): String? {
    return when (this) {
        is LaunchAppNode -> if (appPackageName.isBlank()) "No app selected" else null
        is ScreenMLNode -> if (recordedTextSource == null && recordedSelector == null && recordedOcr == null && automationStepsJson.isBlank()) "No screen elements captured" else null
        is VisualTriggerNode -> if (visionPresetJson.isBlank() && templateImagePath.isBlank()) "No image template captured" else null
        is GestureNode -> if (recordedBackPackage == null && recordedSwipe == null && recordedActionsJson.isBlank()) "No gesture recorded" else null
        is InputNode -> {
            val source = inputSource
            if (source is InputSource.Static && source.text.isBlank()) "No input text provided" else null
        }
        else -> null
    }
}

/** Only explicit, reviewed screen demonstrations opt in. Null keeps one-shot and miss-branch semantics. */
@Serializable
data class TargetWatch(val mode: Mode, val limit: Int = 0, val intervalSeconds: Int = 0) {
    enum class Mode { FIRST, EACH, WHILE_VISIBLE, DISAPPEAR }
    val continuous get() = mode == Mode.EACH || mode == Mode.WHILE_VISIBLE
    val untilStopped get() = continuous && limit == 0
    val description get() = when (mode) {
        Mode.FIRST -> "Wait for the first match and tap once"
        Mode.DISAPPEAR -> "Wait for it to appear, then disappear without tapping"
        Mode.EACH -> "Tap once per appearance"
        Mode.WHILE_VISIBLE -> "Tap every $intervalSeconds seconds while visible"
    } + if (!continuous) "" else if (limit == 0) " until stopped" else " · $limit taps total"
}

internal val FlowNode.targetWatch: TargetWatch? get() = when (this) {
    is ScreenMLNode -> watch
    is VisualTriggerNode -> watch
    else -> null
}

fun FlowNode.isRecordedTap() = (this is ScreenMLNode && (recordedSelector != null || recordedOcr != null)) ||
    (this is VisualTriggerNode && (recordedImage != null || assistedPackage != null))

internal fun FlowNode.isRecordedInteraction() = isRecordedTap() || (this is InputNode && recordedField != null) ||
    (this is ScreenMLNode && recordedTextSource != null) || (this is GestureNode && (recordedSwipe != null || recordedBackPackage != null)) ||
    (this is LaunchAppNode && awaitRecordedWindow) || (this is ClipboardNode && requireCurrentText)

internal val FlowNode.conditionTarget: String?
    get() = when (this) {
        is ScreenMLNode -> recordedSelector?.title ?: label.takeIf { recordedTextSource != null || mode == ScreenMLMode.OCR || automationStepsJson.isNotBlank() }
        is VisualTriggerNode -> if (recordedImage != null || assistedPackage != null || visionPresetJson.isNotBlank() || templateImagePath.isNotBlank()) "the selected image" else null
        is InputNode -> recordedField?.title
        is ClipboardNode -> label.takeIf { operation == ClipboardOperation.READ }
        else -> null
    }

internal fun FlowNode.withMissingTargetCondition(value: MissingTargetCondition?): FlowNode {
    require(conditionTarget != null)
    return when (this) {
        is ScreenMLNode -> copy(ifMissing = value)
        is VisualTriggerNode -> copy(ifMissing = value)
        is InputNode -> copy(ifMissing = value)
        else -> error("Choose a recorded element.")
    }
}

internal val FlowNode.missingTargetCondition: MissingTargetCondition?
    get() = when (this) {
        is ScreenMLNode -> ifMissing?.takeIf { conditionTarget != null }
        is VisualTriggerNode -> ifMissing?.takeIf { recordedImage != null }
        is InputNode -> ifMissing?.takeIf { recordedField != null }
        else -> null
    }

fun FlowNode.isConfigured(): Boolean = configurationWarning() == null

/** List and editor must reject the same incomplete graphs before requesting capture. */
internal fun FlowGraph.validationErrors(): List<String> {
    if (findStartNode() == null) return listOf("Flow is missing a Start node.")
    val reachable = reachableNodes()
    if (reachable.size <= 1) return listOf("Add and connect at least one step after Start.")
    return reachable.mapNotNull { node ->
        node.configurationWarning()?.let { "${node.label} — $it." }
    } + branchWarnings()
}

/** Stop walking each incoming path at its nearest launch. A merge can have multiple apps. */
internal fun FlowGraph.appAt(endpoint: String): String? {
    val seen = mutableSetOf<String>()
    val apps = mutableSetOf<String?>()
    fun visit(id: String) {
        if (!seen.add(id)) return
        when (val node = nodeById(id)) {
            is StartNode -> apps.add(node.appPackageName)
            is LaunchAppNode -> apps.add(node.appPackageName)
            else -> incomingSteps(id).forEach { visit(it.fromNodeId) }
        }
    }
    visit(endpoint)
    return apps.singleOrNull()
}


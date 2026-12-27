package com.autonion.automationcompanion.features.flow_automation.engine.executors

import com.autonion.automationcompanion.core.vision.MatchResultNative
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ImageCenter(val id: Int, val x: Float, val y: Float) {
    fun distanceSquared(other: ImageCenter): Float {
        val dx = x - other.x
        val dy = y - other.y
        return dx * dx + dy * dy
    }
}

/** Scroll inertia can outlast several frames. A gap invalidates the previous observation.
 * Only a verified absence of a single target before any action may take the missing path. */
internal suspend fun confirmStaticImages(
    initial: List<ImageCenter>,
    requireUnique: Boolean,
    allowMiss: Boolean,
    nowMs: () -> Long,
    nextFrame: suspend () -> Array<MatchResultNative>
): List<ImageCenter>? {
    val deadline = nowMs() + 2_000L
    var reference = initial
    var consecutive = false
    var misses = 0
    do {
        currentCoroutineContext().ensureActive()
        val frame = nextFrame()
        currentCoroutineContext().ensureActive()
        val points = reference.mapNotNull { previous ->
            val matches = frame.filter { it.id == previous.id }
            check(!requireUnique || matches.isNotEmpty()) { "Could not verify the selected image." }
            val hits = matches.filter { it.matched }
            check(!requireUnique || hits.size <= 1) { "The image matches multiple locations. Narrow the search area." }
            hits.map { ImageCenter(it.id, it.x + it.width / 2f, it.y + it.height / 2f) }
                .minByOrNull { it.distanceSquared(previous) }
        }
        misses = if (points.isEmpty()) misses + 1 else 0
        if (points.size != initial.size || points.distinctBy { it.x to it.y }.size != points.size) {
            consecutive = false
            continue
        }
        if (consecutive && points.indices.all { points[it].distanceSquared(reference[it]) <= 9f }) {
            return points
        }
        reference = points
        consecutive = true
    } while (nowMs() < deadline)
    if (allowMiss && requireUnique && initial.size == 1 && misses >= 2) return null
    error("The image did not settle. No tap was sent. Wait for scrolling to stop and retry.")
}

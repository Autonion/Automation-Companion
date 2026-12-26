package com.autonion.automationcompanion.features.flow_automation.recorder

import android.graphics.PointF
import android.os.SystemClock
import com.autonion.automationcompanion.features.flow_automation.engine.FlowCaptureFrames
import com.autonion.automationcompanion.features.flow_automation.engine.WatchCheck
import com.autonion.automationcompanion.features.flow_automation.engine.playbackBar
import com.autonion.automationcompanion.features.flow_automation.model.RecordedOcr
import com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrEngine
import com.autonion.automationcompanion.features.screen_understanding_ml.core.textElements
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** OCR stays on the phone. Only the line explicitly selected in the picker is persisted. */
internal object TraceOcr {
    private val spaces = Regex("""\s+""")
    private fun key(line: String) = line.trim().replace(spaces, " ")

    // Preserve punctuation, accents and numbers. Never use a substring or the old coordinates.
    fun uniqueLine(expected: String, lines: List<String>): Int? {
        val wanted = key(expected)
        require(wanted.isNotEmpty())
        val matches = lines.indices.filter { key(lines[it]).equals(wanted, ignoreCase = true) }
        check(matches.size <= 1) { "This text appears more than once. Choose a unique line or use Image Match." }
        return matches.singleOrNull()
    }

    suspend fun observe(target: RecordedOcr, frames: FlowCaptureFrames, stamp: WindowStamp,
                        check: WatchCheck, watchEngine: OcrEngine? = null, beforeTap: () -> Unit): Boolean {
        val pkg = target.packageName
        val bar = playbackBar()
        val area = RecorderWindow.imageBounds(pkg, stamp, bar)
        val engine = watchEngine ?: OcrEngine()
        try {
            suspend fun find(): PointF? {
                val bitmap = RecordedTapRunner.displayFrame(frames, pkg, stamp, area, SystemClock.uptimeMillis(), bar)
                val lines = try { engine.recognizeText(bitmap).textElements() } finally { bitmap.recycle() }
                currentCoroutineContext().ensureActive()
                check(frames.isActive()) { "Screen sharing stopped." }
                if (RecorderWindow.imageBounds(pkg, stamp, bar) != area) throw RecorderWindowChanged()
                val index = uniqueLine(target.text, lines.map { it.text.orEmpty() }) ?: return null
                val bounds = lines[index].bounds
                val center = PointF(bounds.centerX(), bounds.centerY())
                check(area.contains(center.x.toInt(), center.y.toInt())) { "The text is outside the selected app." }
                return center
            }
            val first = find() ?: return false
            if (check != WatchCheck.TAP) return true
            bar?.avoid(listOf(first))
            delay(100)
            val current = find()
            if (current == null || PointF.length(current.x - first.x, current.y - first.y) > 6f) {
                throw RecorderWindowChanged("The text moved. Wait for it to settle and try again.")
            }
            check(frames.isActive()) { "Screen sharing stopped." }
            if (RecorderWindow.imageBounds(pkg, stamp, bar) != area) throw RecorderWindowChanged()
            if (bar?.bounds?.contains(current.x.toInt(), current.y.toInt()) == true) throw RecorderWindowChanged()
            currentCoroutineContext().ensureActive()
            beforeTap()
            RecordedTapRunner.tapText(current.x, current.y)
            return true
        } finally {
            if (watchEngine == null) engine.close()
        }
    }
}

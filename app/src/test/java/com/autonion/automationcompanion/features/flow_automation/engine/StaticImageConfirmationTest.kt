package com.autonion.automationcompanion.features.flow_automation.engine

import com.autonion.automationcompanion.core.vision.MatchResultNative
import com.autonion.automationcompanion.features.flow_automation.engine.executors.ImageCenter
import com.autonion.automationcompanion.features.flow_automation.engine.executors.confirmStaticImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StaticImageConfirmationTest {
    private val initial = listOf(ImageCenter(1, 10f, 20f))
    private fun hit(y: Int) = MatchResultNative(id = 1, matched = true, width = 20, height = 40, y = y)
    private val absent = MatchResultNative(id = 1, matched = false)

    @Test fun scrollCanOutlastFourFramesAndTemporaryLossRestartsConfirmation() = runBlocking {
        val frames = listOf(hit(85), hit(160), hit(210), hit(235), hit(250), absent, hit(250), hit(252))
        var index = 0
        val result = confirmStaticImages(initial, true, true, { index * 100L }) { arrayOf(frames[index++]) }
        assertEquals(frames.size, index)
        assertEquals(listOf(ImageCenter(1, 10f, 272f)), result)
    }

    @Test fun onlyCleanMissesBeforeDispatchCanRunTheMissingPath() = runBlocking {
        suspend fun observe(allowMiss: Boolean, read: (Int) -> Array<MatchResultNative>): List<ImageCenter>? {
            var index = 0
            return confirmStaticImages(initial, true, allowMiss, { index * 100L }) { read(++index) }
        }
        assertNull(observe(true) { arrayOf(absent) })
        assertTrue(runCatching { observe(false) { arrayOf(absent) } }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { observe(true) { arrayOf(hit(it * 10)) } }.isFailure)
        assertTrue(runCatching { observe(true) { arrayOf(hit(0), hit(80)) } }.isFailure)
        assertTrue(runCatching { observe(true) { emptyArray() } }.isFailure)
        assertTrue(runCatching { observe(true) { throw CancellationException() } }.exceptionOrNull() is CancellationException)
    }
}

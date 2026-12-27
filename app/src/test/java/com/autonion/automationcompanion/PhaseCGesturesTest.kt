package com.autonion.automationcompanion

import com.autonion.automationcompanion.features.cross_device_automation.engine.DesktopAction.SendKey
import com.autonion.automationcompanion.features.cross_device_automation.engine.GestureType.*
import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteGestures
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhaseCGesturesTest {
    private val mappings = mapOf(SINGLE_TAP to SendKey("one"), DOUBLE_TAP to SendKey("two"), LONG_PRESS to SendKey("hold"))
    private val sent = mutableListOf<String>()

    @Test fun doubleTapDoesNotAlsoSendSingleOnSecondRelease() = runBlocking {
        val button = RemoteGestures(this, mappings) { sent += (it as SendKey).keyName }
        repeat(2) { button.press(); button.release() }
        delay(350)
        assertEquals(listOf("two"), sent)
    }

    @Test fun longPressIgnoresRepeatsAndRelease() = runBlocking {
        val button = RemoteGestures(this, mappings) { sent += (it as SendKey).keyName }
        button.press()
        button.press()
        delay(600)
        button.press()
        button.release()
        delay(350)
        assertEquals(listOf("hold"), sent)
    }

    @Test fun independentKeysAndCanceledPresses() = runBlocking {
        val first = RemoteGestures(this, mappings) { sent += "up" }
        val second = RemoteGestures(this, mappings) { sent += "down" }
        first.press()
        second.press()
        first.release()
        second.cancel()
        second.release()
        delay(600)
        assertEquals(listOf("up"), sent)
    }

    @Test fun noDelayedDispatchAfterStop() = runBlocking {
        val button = RemoteGestures(this, mappings) { fail("Unexpected command") }
        button.press()
        button.release()
        button.cancel()
        delay(360)
    }

    @Test fun singleOnlyMappingDoesNotDelayOrSwallowRapidPresses() = runBlocking {
        val button = RemoteGestures(this, mapOf(SINGLE_TAP to SendKey("one"))) { sent += "one" }
        repeat(2) { button.press(); button.release() }
        assertEquals(listOf("one", "one"), sent)
    }
}

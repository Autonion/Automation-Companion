package com.autonion.automationcompanion

import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteVolumeEvents
import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteVolumeEvents.Source.*
import org.junit.Assert.*
import org.junit.Test

class RemoteVolumeEventsTest {
    private val events = RemoteVolumeEvents()

    @Test fun samePressAcrossThreePathsOnlyCountsOnce() {
        assertTrue(events.accept(25, KEY, 100))
        assertFalse(events.accept(25, OBSERVER, 115))
        assertFalse(events.accept(25, PROVIDER, 210))
        assertTrue(events.accept(25, PROVIDER, 600))
    }

    @Test fun repeatedTapsAndOppositeKeysAreIndependent() {
        assertTrue(events.accept(24, PROVIDER, 200))
        assertTrue(events.accept(24, PROVIDER, 320))
        assertTrue(events.accept(25, OBSERVER, 330))
        assertFalse(events.accept(25, PROVIDER, 350))
    }
}

package com.autonion.automationcompanion.features.flow_automation.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowOverlaySessionTest {
    @Test fun doneFinishesOnlyTheCurrentOwnerOnce() {
        val closed = mutableListOf<String>()
        val old = FlowOverlaySession { closed.add("old") }
        val current = FlowOverlaySession { closed.add("current") }
        try {
            old.attach("node")
            current.attach("node")
            old.detach()
            assertTrue(FlowOverlaySession.finish("another-node") {})
            assertTrue(closed.isEmpty())
            repeat(2) { assertTrue(FlowOverlaySession.finish("node") {}) }
            assertEquals(listOf("current"), closed)
        } finally {
            old.detach()
            current.detach()
        }
    }

    @Test fun failedSaveCanBeRetriedAndStandaloneOverlaysAreIgnored() {
        var attempts = 0
        val overlay = FlowOverlaySession { ++attempts == 2 }
        try {
            overlay.attach("node")
            assertFalse(FlowOverlaySession.finish("node") {})
            assertTrue(FlowOverlaySession.finish("node") {})
            overlay.attach("node")
            overlay.attach(null)
            assertTrue(FlowOverlaySession.finish("node") {})
            assertEquals(2, attempts)
        } finally {
            overlay.detach()
        }
    }
}

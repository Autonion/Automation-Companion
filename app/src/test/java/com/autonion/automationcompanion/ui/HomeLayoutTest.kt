package com.autonion.automationcompanion.ui

import com.autonion.automationcompanion.ui.components.HomeGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLayoutTest {
    private fun rows(width: Int, scale: Float = 1f) = homeRows(width, scale, HomePane.Whole)

    @Test fun phoneMatchesTheFiveRowsInTheDesign() {
        val phone = rows(412)
        assertEquals(listOf(1, 2, 1, 2, 1), phone.map { it.features.size })
        assertEquals(listOf(0f, .24f, .52f, .73f, .88f), phone.map { it.fade })
        assertEquals(HomeGlyph.SignalHub, HomeFeature.Context.glyph)
    }

    @Test fun narrowDisplaysAndLargeTextStackWhileWideWindowsUseAPairedGrid() {
        assertTrue(rows(320).all { it.features.size == 1 })
        assertTrue(rows(412, 1.5f).all { it.features.size == 1 })
        assertEquals(listOf(2, 2, 2, 1), rows(600).map { it.features.size })
        assertEquals(listOf(2, 2, 2, 1), rows(852).map { it.features.size })
        assertEquals(listOf(3, 3, 1), rows(1024).map { it.features.size })
        assertEquals(listOf(2, 2, 2, 1), rows(1024, 1.5f).map { it.features.size })
    }

    @Test fun bookPanesKeepBothGroupsConsistentAndFadeFromTheTop() {
        for (width in listOf(290, 422, 600)) {
            val first = homeRows(width, 1f, HomePane.First, book = true)
            val second = homeRows(width, 1f, HomePane.Second, book = true)
            assertEquals(List(3) { CardLayout.Grid }, first.map { it.layout })
            assertEquals(List(4) { CardLayout.Horizontal }, second.map { it.layout })
            assertEquals(HomeFeature.entries, (first + second).flatMap { it.features })
            assertEquals(first.first().fade, second.first().fade)
            assertEquals(first.last().fade, second.last().fade, .001f)
        }
    }

    @Test fun everyLayoutPreservesOrderRoutesAndProgressiveFade() {
        val routes = listOf(AutomationRoutes.GESTURE, AutomationRoutes.SCREEN_UNDERSTAND,
            AutomationRoutes.VISUAL_TRIGGER, AutomationRoutes.FLOW_BUILDER, AutomationRoutes.SYSTEM_CONTEXT,
            AutomationRoutes.DEBUGGER, AutomationRoutes.CROSS_DEVICE)
        for (width in listOf(240, 280, 320, 335, 336, 360, 412, 599, 600, 720, 852, 899, 900, 1200)) {
            for (scale in listOf(.85f, 1f, 1.3f, 1.5f, 2f)) {
                val split = homeRows(width, scale, HomePane.First) + homeRows(width, scale, HomePane.Second)
                for (layout in listOf(rows(width, scale), split)) {
                    assertEquals(routes, layout.flatMap { row -> row.features.map { it.route } })
                    assertTrue(layout.all { it.fade in 0f..1f && it.features.isNotEmpty() })
                    assertTrue(layout.zipWithNext().all { (a, b) -> a.fade <= b.fade })
                }
            }
        }
    }
}

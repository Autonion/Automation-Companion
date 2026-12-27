package com.autonion.automationcompanion.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientMotionTest {
    @Test fun pulseTravelsOutAndBackWithoutJumpingOnReplay() {
        val half = 1400
        assertEquals(0f, ambientPulse(0f, half), 0f)
        val rising = ambientPulse(700f, half)
        assertTrue(rising > 0f && rising < 1f)
        assertEquals(1f, ambientPulse(1400f, half), 0f)
        assertEquals(rising, ambientPulse(2100f, half), 0f)
        assertEquals(ambientPulse(0f, half), ambientPulse(2800f, half), 0f)
    }

    @Test fun shorterGradientPathsRestUntilTheLongestPathFinishes() {
        for (half in listOf(2800, 3000, 3400)) {
            assertEquals(0f, ambientPulse(2f * half, half), 0f)
            assertEquals(0f, ambientPulse(6800f, half), 0f)
            assertEquals(0f, ambientPulse(60_000f, half), 0f)
        }
    }
}

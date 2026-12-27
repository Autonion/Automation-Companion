package com.autonion.automationcompanion

import android.graphics.PointF
import com.autonion.automationcompanion.features.gesture_recording_playback.models.Action
import com.autonion.automationcompanion.features.gesture_recording_playback.models.ActionType
import com.autonion.automationcompanion.features.gesture_recording_playback.models.GestureScreen
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class GestureScreenTest {
    private val cover = GestureScreen(1000, 2000)
    private val open = GestureScreen(2000, 1600)

    @Test fun legacyPointsKeepTheirPixelsWhenFirstOpened() {
        val legacy = Json.decodeFromString<Action>(
            """{"id":1,"type":"CLICK","points":[{"x":250,"y":1000}]}"""
        )
        assertNull(legacy.screen)
        val bound = cover.fit(legacy)
        assertEquals(cover, bound.screen)
        assertEquals(legacy.points, bound.points)
        assertSame(bound, cover.fit(bound))
        assertEquals(listOf(PointF(500f, 800f)), open.fit(bound).points)
    }

    @Test fun swipeSurvivesSaveUnfoldAndRefoldWithItsTiming() {
        val swipe = Action(
            2, ActionType.SWIPE, listOf(PointF(125f, 500f), PointF(875f, 1750f)),
            duration = 350, delayBefore = 250, delayAfter = 800, isEnabled = false, screen = cover
        )
        val loaded = Json.decodeFromString<Action>(Json.encodeToString(swipe))
        val expanded = open.fit(loaded)
        assertEquals(listOf(PointF(250f, 400f), PointF(1750f, 1400f)), expanded.points)
        assertEquals(swipe, cover.fit(expanded))
        assertEquals(swipe, loaded)
    }

    @Test fun shrinkingKeepsTheLastPixelInBoundsAndWaitsUntouched() {
        val edge = Action(3, ActionType.LONG_CLICK, listOf(PointF(1999f, 1599f)), screen = open)
        assertEquals(999f, cover.fit(edge).points.single().x, 0f)
        val wait = Action(4, ActionType.WAIT, duration = 200)
        assertSame(wait, cover.fit(wait))
    }
}

package com.autonion.automationcompanion.features.flow_automation.recorder

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RecordedIdentityTest {
    @Test fun aSameNameShelfCannotStandInForTheApprovedNavigationItem() {
        val tab = RecordedSelector("video", "Button", "id/nav_shorts", "Shorts", null, "id/navigation", "Navigation")
        val shelf = tab.copy(resourceId = "id/content_shorts", parentId = "id/content", parentRole = "Shelf")
        fun matches(vararg observed: RecordedSelector) = tab.resolve(observed.toList()) { it }
        assertTrue(matches(shelf).isEmpty())
        assertTrue(matches(shelf.copy(resourceId = tab.resourceId)).isEmpty())
        assertTrue(matches(shelf.copy(resourceId = null)).isEmpty())
        assertEquals(listOf(tab), matches(shelf, tab))
        assertNull(matches(tab, tab).singleOrNull())
        val anonymousTab = tab.copy(resourceId = null, parentId = null)
        assertTrue(anonymousTab.resolve(listOf(shelf)) { it }.isEmpty())
    }

    @Test fun conflictingResourceNamesDoNotOverrideAnApprovedLabel() {
        val button = RecordedSelector("video", "Button", "id/delete", "Remove", null, "id/tools", "Toolbar")
        val wrong = button.copy(resourceId = "id/remove_account")
        assertTrue(button.resolve(listOf(wrong)) { it }.isEmpty())
    }

    @Test fun focusAloneCannotIdentifyAnImageSelectedField() {
        val input = RecordedSelector("video", "EditText", "id/search", "Search", null, "id/toolbar", "Toolbar")
        val target = input.copy(requiresFocus = true)
        assertTrue(target.matchesFocusedField(input, null, 2))
        assertFalse(target.matchesFocusedField(input.copy(resourceId = "id/comment"), null, 2))
        assertFalse(target.matchesFocusedField(input.copy(parentId = "id/comments"), null, 1))
        val unknown = input.copy(resourceId = null, text = null)
        val anonymous = unknown.copy(requiresFocus = true, focusPath = listOf(0, 2))
        val saved = Json.decodeFromString<RecordedSelector>(Json.encodeToString(anonymous))
        assertTrue(saved.matchesFocusedField(unknown, listOf(0, 2), 2))
        assertFalse(saved.matchesFocusedField(unknown, listOf(1, 2), 2))
        assertFalse(saved.copy(focusPath = null).matchesFocusedField(unknown, null, 2))
    }
}

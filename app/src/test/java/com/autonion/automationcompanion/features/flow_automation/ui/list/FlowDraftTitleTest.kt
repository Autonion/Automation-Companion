package com.autonion.automationcompanion.features.flow_automation.ui.list

import com.autonion.automationcompanion.features.flow_automation.model.FlowGraph
import com.autonion.automationcompanion.features.flow_automation.model.InputNode
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLNode
import com.autonion.automationcompanion.features.flow_automation.model.StartNode
import org.junit.Assert.assertEquals
import org.junit.Test

class FlowDraftTitleTest {
    private val start = StartNode(appPackageName = "example.reader")

    @Test fun usesTheAppAndFirstActionWithoutRenamingTheDraft() {
        val draft = FlowGraph(name = "Untitled Flow", nodes = listOf(start, ScreenMLNode(label = "Tap once · Feed")))
        assertEquals("Reader · Tap once · Feed", draft.draftTitle { pkg ->
            assertEquals("example.reader", pkg)
            "Reader"
        })
        assertEquals("Untitled Flow", draft.name)
    }

    @Test fun keepsExplicitNamesAndHandlesAnEmptyStart() {
        val draft = FlowGraph(name = "My reading list", nodes = listOf(start))
        assertEquals(draft.name, draft.draftTitle { error("Explicit titles do not need app lookup") })
        val empty = FlowGraph(name = "Untitled Flow", nodes = listOf(StartNode()))
        assertEquals("New recording", empty.draftTitle { error("Missing package") })
    }

    @Test fun doesNotShowTextOrQueriesInGeneratedTitles() {
        val draft = FlowGraph(name = "Untitled Flow", nodes = listOf(start, InputNode(label = "Enter private text")))
        assertEquals("Reader · Enter text", draft.draftTitle { "Reader" })
        val search = ScreenMLNode(label = "Search for private text", recordedSearchQuery = "private text")
        assertEquals("Reader · Search", draft.copy(nodes = listOf(start, search)).draftTitle { "Reader" })
    }
}

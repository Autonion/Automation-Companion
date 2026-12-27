package com.autonion.automationcompanion.features.omni_chatbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecorderCommandTest {
    @Test fun explicitAndroidCommandsWorkWithoutAConnectedAssistant() {
        assertEquals("Open YouTube", recorderCommand(" /ANDROID  Open YouTube "))
        assertEquals("", recorderCommand("/android"))
        val request = "Please build an automation flow to open Notes"
        assertEquals(request, recorderCommand(request))
        assertEquals("Create a flow", recorderCommand("Create a flow"))
    }

    @Test fun unrelatedCommandsDoNotGetRedirectedToFlowBuilder() {
        assertNull(recorderCommand("/desktop create a flow"))
        assertNull(recorderCommand("/androidx example"))
        assertNull(recorderCommand("How can I create a flow?"))
        assertNull(recorderCommand("Create a flower"))
    }
}

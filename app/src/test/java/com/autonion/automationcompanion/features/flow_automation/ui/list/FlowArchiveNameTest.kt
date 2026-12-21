package com.autonion.automationcompanion.features.flow_automation.ui.list

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowArchiveNameTest {
    @Test fun archivePickerGetsASingleFilename() {
        assertEquals("flow.zip", suggestedFlowArchiveName("/"))
        assertEquals("x_y.zip", suggestedFlowArchiveName("/x/y"))
        assertEquals("outside.zip", suggestedFlowArchiveName("../outside"))
        assertEquals("Work_Home.zip", suggestedFlowArchiveName("Work\\Home"))
        assertEquals("flow.zip", suggestedFlowArchiveName("测".repeat(100)))
        assertEquals("My flow 2.1.zip", suggestedFlowArchiveName("My flow 2.1"))
    }
}

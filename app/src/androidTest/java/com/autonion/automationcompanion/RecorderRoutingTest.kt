package com.autonion.automationcompanion

import android.content.ContextWrapper
import android.content.Intent
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.nlu.IntentClassifier
import com.autonion.automationcompanion.features.omni_chatbot.OmniChatbotViewModel
import com.autonion.automationcompanion.features.semantic_automation.ui.SemanticAutomationActivity
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RecorderRoutingTest {
    @Test fun nativeChatCommandsOpenTheEditorWithTheirPrompt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext
        val intents = LinkedBlockingQueue<Intent>()
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) { intents.add(intent) }
        }
        val chat = OmniChatbotViewModel(context, IntentClassifier.getInstance(app),
            CrossDeviceAutomationManager.getInstance(app))
        try {
            for (command in listOf("/android Open Notes and tap Archive", "Turn off bluetooth", "Create a flow that opens Music")) {
                instrumentation.runOnMainSync { chat.processPrompt(command) }
                val editor = requireNotNull(intents.poll(5,TimeUnit.SECONDS))
                assertEquals(SemanticAutomationActivity::class.java.name,editor.component?.className)
                assertEquals(command.removePrefix("/android "),editor.getStringExtra("command"))
            }
            val retiredService = Intent().setClassName(app.packageName,
                "com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationService")
            assertNull(app.packageManager.resolveService(retiredService,0))
        } finally { chat.viewModelScope.cancel() }
    }
}

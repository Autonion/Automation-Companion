package com.autonion.automationcompanion

import android.os.Bundle
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in diagnostic. Only the supplied test strings go to the selected model.
 * A proposal is evidence to review, never a successful replay or permission to run it. */
@RunWith(AndroidJUnit4::class)
class RecorderPromptPass {
    @Test fun inspectProposals() {
        val args = InstrumentationRegistry.getArguments()
        val block = args.getString("reviewPrompts")
        assumeTrue(!block.isNullOrBlank())
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val model = checkNotNull(RecorderModel.selected(context)) { "No model selected" }
        check(model.mode != InferenceMode.CLOUD_API || args.getString("reviewCloud") == "true")
        val labels = installedLaunchApps(context).map { it.appName to it.packageName }
        fun emit(line: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\n$line\n") })
        emit("MODEL ${model.name}")
        val assistant = RecorderAssistant { system, prompt ->
            model.reply(context, system, prompt).also {
                if (args.getString("showRaw") == "true") emit("RAW " + it.take(1000).replace("\n", " "))
            }
        }
        val lines = String(Base64.decode(requireNotNull(block), Base64.DEFAULT), Charsets.UTF_8).lines()
        runBlocking {
            var unavailable = 0
            for (line in lines) {
                val (id, kind, prompt) = line.split('\t', limit = 3)
                val pkg = RecorderHints.packageFor(prompt, labels)
                val named = labels.firstOrNull { it.second == pkg }?.first
                val output = try {
                    val proposal = if (kind == "branch") Json.encodeToString(assistant.interpretBranch(prompt))
                        else Json.encodeToString(assistant.interpret(prompt, named))
                    unavailable = 0
                    proposal
                } catch (e: IllegalArgumentException) {
                    "Review: ${e.message}"
                } catch (e: IllegalStateException) {
                    if (e.message.orEmpty().contains("reach ")) unavailable++
                    "Review: ${e.message}"
                }
                emit("CASE $id | ${named ?: "-"} | $output")
                check(unavailable < 2) { "Model unavailable, stopping this batch" }
            }
        }
    }
}

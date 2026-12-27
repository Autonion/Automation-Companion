package com.autonion.automationcompanion

import android.os.Bundle
import android.os.SystemClock
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.recorder.*
import com.autonion.automationcompanion.features.flow_automation.ui.editor.panels.installedLaunchApps
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in. Test strings only. No real screen, graph, stored chats or credentials in the report. */
@RunWith(AndroidJUnit4::class)
class RecorderAmbiguityPass {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private fun emit(data: JSONObject) = inst.sendStatus(0, Bundle().apply {
        putString("stream", "\nAUDIT $data\n")
    })
    private fun models() = mapOf("L" to InferenceMode.SERVER_LLM, "C" to InferenceMode.CLOUD_API,
        "S" to InferenceMode.LOCAL_SLM).mapValues { RecorderModel.configured(context, it.value) }
    private fun inputs() = String(Base64.decode(args.getString("cases"), Base64.DEFAULT), Charsets.UTF_8)
        .lines().associate { it.substringBefore('\t').toInt() to it.substringAfter('\t') }

    @Test fun openings() = runOpenings()

    internal fun runOpenings(repeatNo: Int = 0) {
        assumeTrue(args.getString("synthetic") == "true")
        val available = models()
        val original = RecorderModel.selected(context)
        if (args.getString("probe") == "true" && args.getString("reviewCloud") == "true") {
            val cloud = com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine.getInstance(context)
            runBlocking { cloud.initialize() }
            val reason = cloud.errorMessage.value.orEmpty().lowercase()
            val kind = when {
                reason.isBlank() -> "none"
                "credit" in reason || "balance" in reason || "payment" in reason || "402" in reason -> "provider billing"
                "quota" in reason || "limit" in reason -> "provider limit"
                else -> "other"
            }
            emit(JSONObject().put("connectionTest", cloud.connectionStatus.value.name).put("reason",kind))
        }
        val labels = installedLaunchApps(context).map { it.appName to it.packageName }
        val mock = labels.find { it.second == "com.applylabs.whatsmock.free" }?.first ?: "ChatsMock"
        emit(JSONObject().put("default", original?.name).put("mock", mock)
            .put("configured", JSONObject(available.mapValues { it.value?.name ?: "Missing" })))
        val cases = inputs().filterKeys { if (repeatNo == 0) it in 1..24 || it in 101..106 else it in setOf(11,18,20,24) }
        val modes = (if (repeatNo == 0) args.getString("models", "LCS") else "LS").map { it.toString() }
        val unavailable = mutableMapOf<String, Int>()
        runBlocking {
            for ((index, c) in cases.entries.withIndex()) {
                val prompt = when(c.key) {
                    22 -> c.value.replace("whatsapp", mock)
                    23 -> c.value.replace("telegram", mock)
                    else -> c.value
                }
                val pkg = RecorderHints.packageFor(prompt, labels)
                val named = labels.firstOrNull { it.second == pkg }?.first
                for (offset in modes.indices) {
                    val tag = modes[(index + offset) % modes.size]
                    if (tag == "C" && args.getString("reviewCloud") != "true") continue
                    val model = available[tag] ?: continue
                    val out = JSONObject().put("id", c.key).put("backend", tag).put("hint", named)
                    if (repeatNo > 0) out.put("repeatNo", repeatNo)
                    var called = false
                    var answered = false
                    val session = RecorderSession(model) { m, chosen, system, input ->
                        check(chosen && m == model && input == prompt)
                        if (unavailable.getOrDefault(tag, 0) >= 2) {
                            out.put("blocked",true)
                            error("Provider paused after two failures")
                        }
                        called = true
                        val value = if (tag == "C" && RecorderFreeComparison.enabled)
                            RecorderFreeComparison.reply(m, system, input, out)
                        else m.reply(context, system, input, chosen)
                        value.also { answered = true }
                    }
                    check(session.confirmSwitch(model, RecorderModel.configured(context, model.mode)))
                    val before = SystemClock.elapsedRealtime()
                    try {
                        val request = session.assistant.interpret(prompt, named)
                        out.put("proposal", JSONObject(Json.encodeToString(request)))
                        out.put("installed", labels.any { it.first.equals(request.app, true) })
                    } catch (e: Exception) {
                        out.put("review", if (called && !answered && e !is RecorderReplyFailure) e.javaClass.simpleName else e.message?.take(220))
                    }
                    if (called) unavailable[tag] = if (!answered) unavailable.getOrDefault(tag,0) + 1 else 0
                    emit(out.put("called", called).put("answered", answered)
                        .put("ms", SystemClock.elapsedRealtime() - before))
                }
            }
        }
        check(RecorderModel.selected(context) == original)
    }
}

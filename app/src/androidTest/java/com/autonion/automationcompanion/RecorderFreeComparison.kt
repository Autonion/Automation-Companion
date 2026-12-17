package com.autonion.automationcompanion

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderModel
import com.autonion.automationcompanion.features.semantic_automation.core.SemanticAutomationEngine.InferenceMode
import com.autonion.automationcompanion.features.semantic_automation.ml.CloudApiLLMEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Test-only comparison with a public free model. No setting writes and no real app screens. */
internal object RecorderFreeComparison {
    private const val routerUrl = "https://openrouter.ai/api/v1/chat/completions"
    private const val googleUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
    const val flashLite = "gemini-3.1-flash-lite"
    private val models = listOf("google/gemma-4-31b-it:free", "google/gemma-4-26b-a4b-it:free",
        "nvidia/nemotron-3.5-super-vl:free")
    private val client by lazy { OkHttpClient.Builder()
        .callTimeout(110, TimeUnit.SECONDS).readTimeout(100, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build() }
    private var last = 0L
    private var attempts = 0
    private var pick = 0
    private var successes = 0
    private val args get() = InstrumentationRegistry.getArguments()
    val googleOnly get() = args.getString("googleOnly") == "true" && args.getString("freeComparison") == flashLite
    val enabled get() = args.getString("synthetic") == "true" && args.getString("reviewCloud") == "true" &&
        (googleOnly || args.getString("freeComparison") == "true" && args.getString("googleOnly") != "true")

    // Test-only model override. Never send a key to a different host or change a saved preference.
    suspend fun reply(model: RecorderModel, system: String, input: String, trace: JSONObject) = withContext(Dispatchers.IO) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val cloud = CloudApiLLMEngine.getInstance(ctx)
        val google = googleOnly
        val url = if (google) googleUrl else routerUrl
        check(enabled && model.mode == InferenceMode.CLOUD_API && model.endpoint == url)
        if (google) trace.put("provider", "Google Gemini API")
        var answer: String? = null
        val log = JSONArray()
        trace.put("freeAttempts", log)
        while (answer == null && attempts < 50) {
            val spacingMs = if (google) 7000L else 3250L
            delay((spacingMs - (SystemClock.elapsedRealtime() - last)).coerceAtLeast(0))
            check(RecorderModel.configured(ctx, model.mode) == model && cloud.baseUrl == url)
            val name = if (google) flashLite else models[pick]
            val data = JSONObject().put("model", name).put("temperature", 0.1).put("max_tokens", 2048)
                .put("response_format", JSONObject().put("type", "json_object"))
                .put("messages", JSONArray()
                    .put(JSONObject().put("role","system").put("content",
                        system + "\n\nReturn only valid JSON. Do not return markdown or comments outside the JSON object."))
                    .put(JSONObject().put("role","user").put("content",input)))
            val request = Request.Builder().url(url).header("Authorization","Bearer " + cloud.apiKey)
                .post(data.toString().toRequestBody("application/json".toMediaType())).build()
            val entry = JSONObject().put("model", name)
            log.put(entry)
            last = SystemClock.elapsedRealtime()
            attempts++
            val code = client.newCall(request).execute().use { response ->
                entry.put("http",response.code)
                if (response.isSuccessful) {
                    val json = JSONObject(response.body?.string().orEmpty())
                    entry.put("served",json.optString("model"))
                    answer = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                        ?.optString("content")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                }
                response.code
            }
            if (answer != null) successes++
            else if (google) break // A second provider must never be tried with Google's key.
            else if (successes == 0 && pick < models.lastIndex && code in setOf(400,404,429,502,503)) pick++
            else break
        }
        check(RecorderModel.configured(ctx, model.mode) == model)
        checkNotNull(answer) { "Free comparison unavailable" }
    }
}

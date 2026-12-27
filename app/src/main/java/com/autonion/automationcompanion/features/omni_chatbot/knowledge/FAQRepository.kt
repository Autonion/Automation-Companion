package com.autonion.automationcompanion.features.omni_chatbot.knowledge

import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.omni_chatbot.companion.FeatureMatcher
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight repository to load the static FAQ database.
 * Completely decouples FAQs from semantic NLP embeddings.
 *
 * FAQs are loaded from assets/knowledge/faq_database.json
 * and exposed as a simple list for UI browsing.
 */
class FAQRepository {

    companion object {
        private const val TAG = "FAQRepository"
        private const val FAQ_ASSET_PATH = "knowledge/faq_database.json"
    }

    data class FAQ(
        val question: String,
        val answer: String,
        val tags: List<String>,
        val starter: String? = null,
        val walkthrough: String? = null
    )

    private val _allFAQs = mutableListOf<FAQ>()
    private val questions = mutableMapOf<String, FAQ>()
    private val aliases = mutableMapOf<String, FAQ>()
    private val faqLock = Any()
    
    @Volatile
    var isLoaded = false
        private set

    /**
     * Load FAQ database from assets.
     * Parses the 150+ entry JSON asynchronously.
     */
    suspend fun loadFAQs(context: Context) = withContext(Dispatchers.Default) {
        if (isLoaded) return@withContext

        try {
            val jsonStr = context.assets.open(FAQ_ASSET_PATH).bufferedReader().readText()
            val jsonArray = JSONArray(jsonStr)

            val start = System.currentTimeMillis()
            val loadedFaqs = mutableListOf<FAQ>()
            val knownPhrases = mutableMapOf<String, FAQ>()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val question = obj.getString("question")
                val answer = obj.getString("answer")

                val tags = mutableListOf<String>()
                val tagsArray = obj.optJSONArray("tags")
                if (tagsArray != null) {
                    for (j in 0 until tagsArray.length()) {
                        tags.add(tagsArray.getString(j))
                    }
                }

                val faq = FAQ(question, answer, tags, obj.optString("starter").ifBlank { null },
                    obj.optString("walkthrough").ifBlank { null })
                loadedFaqs.add(faq)
                obj.optJSONArray("aliases")?.let { entries ->
                    for (j in 0 until entries.length()) {
                        knownPhrases[FeatureMatcher.helpKey(entries.getString(j))] = faq
                    }
                }
            }

            synchronized(faqLock) {
                _allFAQs.clear()
                _allFAQs.addAll(loadedFaqs)
                questions.clear()
                loadedFaqs.forEach { questions.putIfAbsent(normalizeQuestion(it.question), it) }
                aliases.clear()
                aliases.putAll(knownPhrases)
                isLoaded = true
            }

            val elapsed = System.currentTimeMillis() - start
            Log.d(TAG, "Loaded ${loadedFaqs.size} Static FAQs in ${elapsed}ms")

        } catch (e: Exception) {
            Log.e(TAG, "Failed to load static FAQs", e)
        }
    }

    /**
     * Get all loaded FAQs for the UI Browser.
     */
    fun getAllFAQs(): List<FAQ> = synchronized(faqLock) {
        _allFAQs.toList()
    }

    fun findExactQuestionMatch(prompt: String): FAQ? = synchronized(faqLock) {
        questions[normalizeQuestion(prompt)]
    }

    /** Use full questions or explicitly supported paraphrases. A tag alone is never an answer. */
    fun findAnswer(prompt: String): FAQ? = findExactQuestionMatch(prompt) ?: synchronized(faqLock) {
        aliases[FeatureMatcher.helpKey(prompt)]
    }

    private fun normalizeQuestion(value: String): String {
        return value
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

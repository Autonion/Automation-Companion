package com.autonion.automationcompanion

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.recorder.RecordedSelector
import com.autonion.automationcompanion.features.flow_automation.recorder.RecorderHints
import com.autonion.automationcompanion.features.semantic_automation.ml.SentenceEmbedder
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exploratory, fixed synthetic screens. The correction used to construct the prior is
 * a Shorts shelf rejected in favor of a navigation tab. Evaluation uses other controls. */
class RecorderRankingEvaluation {
    private data class Screen(val prompt: String, val options: List<Pair<String,String>>, val expected: Int)

    @Test fun compareLocalRankingOnHeldOutScreens() {
        val screens = listOf(
            Screen("Subscriptions", listOf("Subscriptions" to "shelf", "Subscriptions" to "navigation"), 1),
            Screen("Library", listOf("Library" to "navigation", "Library" to "shelf"), 0),
            Screen("Bookmarks", listOf("Bookmarks" to "shelf", "Bookmarks" to "navigation"), 0),
            Screen("Saved episodes", listOf("Explore" to "navigation", "Downloads" to "shelf", "Saved episodes" to "navigation"), 2),
            Screen("Look up a song", listOf("Artists" to "navigation", "Search" to "toolbar"), 1),
            Screen("Change my preferences", listOf("Search" to "toolbar", "Settings" to "toolbar", "Account" to "navigation"), 1)
        )
        val inst = InstrumentationRegistry.getInstrumentation()
        val embedder = SentenceEmbedder(inst.targetContext)
        val start = SystemClock.elapsedRealtime()
        embedder.ensureInitialized()
        val coldMs = SystemClock.elapsedRealtime() - start
        val firstChoices = IntArray(3)
        val corrections = IntArray(3)
        val times = mutableListOf<Long>()
        for (screen in screens) {
            val selectors = screen.options.map { (text, parent) -> RecordedSelector("fixture", "Button", null,text,null,parent,null) }
            val lexical = selectors.map { RecorderHints.score(screen.prompt,it) }
            val t = SystemClock.elapsedRealtime()
            val query = embedder.encode(screen.prompt)
            assertTrue(query.any { it != 0f })
            val semantic = selectors.map { candidate ->
                val vector = embedder.encode("${candidate.title} ${candidate.parentId}")
                query.indices.sumOf { (query[it] * vector[it]).toDouble() }
            }
            times += SystemClock.elapsedRealtime() - t
            val baseline = selectors.indices.sortedByDescending { lexical[it] }
            val hybrid = selectors.indices.sortedWith(compareByDescending<Int> { lexical[it] }.thenByDescending { semantic[it] })
            val prior = selectors.indices.sortedWith(compareByDescending<Int> { lexical[it] }
                .thenByDescending { selectors[it].parentId == "navigation" }.thenByDescending { semantic[it] })
            for ((i,order) in listOf(baseline,hybrid,prior).withIndex()) {
                val rank = order.indexOf(screen.expected)
                if (rank == 0) firstChoices[i]++
                corrections[i] += rank
            }
        }
        val summary = "screens=${screens.size}, first choices (lexical/hybrid/prior)=${firstChoices.toList()}, " +
            "higher-ranked rejections=${corrections.toList()}, cold init=${coldMs}ms, " +
            "median embedding time per screen=${times.sorted()[times.size/2]}ms"
        inst.sendStatus(0, Bundle().apply { putString("stream", summary) })
    }
}

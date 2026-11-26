package com.autonion.automationcompanion

import android.os.Build
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.semantic_automation.ml.SentenceEmbedder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Loads the real bundled model and exercises native inference, including the startup warm-up path.
 * Run on ARMv7 Android 11 to cover the production alignment crash; an x86 or 64-bit run alone
 * cannot validate that workaround.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class SentenceEmbedderTest {
    @Test
    fun bundledModelLoadsAndProducesStableNonzeroEmbeddings() {
        Log.i(
            "SentenceEmbedderTest",
            "SDK=${Build.VERSION.SDK_INT}, ABIs=${Build.SUPPORTED_ABIS.joinToString()}, " +
                "process64Bit=${Process.is64Bit()}"
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val embedder = SentenceEmbedder(context)
        embedder.ensureInitialized()

        val first = embedder.encode("turn off wifi")
        val repeated = embedder.encode("turn off wifi")
        val different = embedder.encode("how do I connect devices")

        for (embedding in listOf(first, repeated, different)) {
            assertEquals(384, embedding.size)
            assertTrue("Embedding must contain only finite values", embedding.all { it.isFinite() })
            val squaredNorm = embedding.sumOf { it.toDouble() * it.toDouble() }
            // A caught initialization/inference failure returns zeros and must fail this test.
            assertEquals("Expected a normalized embedding, not the zero fallback", 1.0, squaredNorm, 0.001)
        }
        assertArrayEquals("Repeated inference must be stable", first, repeated, 0.0001f)
        assertTrue(
            "Different sentences must not return a constant embedding",
            first.indices.any { kotlin.math.abs(first[it] - different[it]) > 0.001f }
        )
    }
}

package com.autonion.automationcompanion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.screen_understanding_ml.core.OcrEngine
import com.autonion.automationcompanion.features.system_context_automation.location.ui.LocationSelection
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReleaseDataAuditTest {
    @Test fun mapOpensWithoutUserData() {
        val url = LocationSelection.mapUri()
        assertEquals("https://geo-radius-picker.vercel.app/", url.toString())
        assertNull(url.query)
        assertNull(url.fragment)
    }

    /** Diagnostic only. Local files demonstrate initialization, never prove a server received data. */
    @Test fun syntheticOcr() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(app.packageName.endsWith(".lanpreview") &&
            InstrumentationRegistry.getArguments().getString("syntheticOcr") == "yes")
        fun report(stage: String) {
            val transport = app.databaseList().any { it.contains("datatransport") }
            val preferences = app.dataDir.resolve("shared_prefs").list().orEmpty().any { it.contains("mlkit", true) }
            Log.i("I3Test", "$stage transportDb=$transport mlKitPreferences=$preferences")
        }
        delay(1500)
        report("before")
        val bitmap = Bitmap.createBitmap(620, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawText("SAMPLE TEXT", 35f, 115f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 65f })
        val engine = OcrEngine()
        try {
            assertTrue(engine.recognizeText(bitmap).fullText.contains("SAMPLE", ignoreCase = true))
        } finally {
            engine.close()
            bitmap.recycle()
        }
        delay(4000)
        report("after")
    }
}

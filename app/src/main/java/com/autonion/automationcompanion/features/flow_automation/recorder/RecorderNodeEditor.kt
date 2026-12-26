package com.autonion.automationcompanion.features.flow_automation.recorder

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.autonion.automationcompanion.features.flow_automation.engine.FlowOverlayContract
import com.autonion.automationcompanion.features.flow_automation.model.ScreenMLMode
import com.autonion.automationcompanion.features.screen_understanding_ml.logic.CaptureMetadataStore
import com.autonion.automationcompanion.features.screen_understanding_ml.model.UIElement
import com.autonion.automationcompanion.features.screen_understanding_ml.ui.CaptureEditorActivity
import com.autonion.automationcompanion.features.visual_trigger.ui.VisionEditorActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** One pending, user-opened editor. A result is consumed only by the recording that opened it. */
internal object RecorderNodeEditor {
    // Distinct from cancellation and from an absolute path returned by the vision editor.
    const val RECAPTURE = "recorder:recapture"
    const val SESSION = "recorder_node_editor_session"
    const val PROPOSED_REGION = "recorder_proposed_region"
    private val pending = mutableMapOf<String, CompletableDeferred<String?>>()

    fun bind(activity: android.app.Activity): kotlinx.coroutines.DisposableHandle? {
        val token = activity.intent.getStringExtra(SESSION) ?: return null
        val result = pending[token]
        if (result == null) {
            activity.finish()
            return null
        }
        return result.invokeOnCompletion {
            if (result.isCancelled) activity.runOnUiThread { if (!activity.isDestroyed) activity.finish() }
        }
    }

    fun finish(token: String?, result: String?) {
        pending[token]?.complete(result)
    }

    suspend fun open(context: Context, bitmap: Bitmap, elements: List<UIElement>?, title: String,
                     proposed: android.graphics.Rect? = null, ocrOnly: Boolean = false): String? {
        val token = UUID.randomUUID().toString()
        val file = File(context.cacheDir, "node_editor_$token.png")
        var metadata: String? = null
        val result = CompletableDeferred<String?>()
        try {
            withContext(Dispatchers.IO) {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                if (elements != null) metadata = CaptureMetadataStore.saveForImage(file, elements, emptyList(), true)
            }
            val intent = if (ocrOnly) Intent(context, CaptureEditorActivity::class.java).apply {
                putExtra(FlowOverlayContract.EXTRA_FLOW_NODE_MODE, ScreenMLMode.OCR.name)
            } else if (elements != null) Intent(context, CaptureEditorActivity::class.java).apply {
                putExtra("A11Y_ONLY_MODE", true)
                putExtra(CaptureMetadataStore.EXTRA_METADATA_PATH, metadata)
            } else Intent(context, VisionEditorActivity::class.java).apply {
                putExtra(PROPOSED_REGION, proposed)
            }
            pending[token] = result
            context.startActivity(intent.apply {
                putExtra(SESSION, token)
                putExtra("IMAGE_PATH", file.absolutePath)
                putExtra("PRESET_NAME", title)
                putExtra("EXTRA_PRESET_NAME", title)
                putExtra(FlowOverlayContract.EXTRA_FLOW_MODE, true)
                putExtra(FlowOverlayContract.EXTRA_FLOW_NODE_ID, token)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            })
            return result.await()
        } finally {
            pending.remove(token)
            result.cancel()
            bitmap.recycle()
            file.delete()
            metadata?.let { File(it).delete() }
        }
    }
}

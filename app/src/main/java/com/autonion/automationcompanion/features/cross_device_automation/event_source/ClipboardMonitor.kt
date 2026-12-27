package com.autonion.automationcompanion.features.cross_device_automation.event_source

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Base64
import android.util.Log
import com.autonion.automationcompanion.AccessibilityFeature
import com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.UUID

/** A listener and its pending reads belong to one connected, opted-in session. */
internal class ClipboardMonitor(
    private val eventReceiver: EventReceiver,
    private val canSync: () -> Boolean,
    private val readClip: (ClipboardManager) -> ClipData? = { it.primaryClip }
) : AccessibilityFeature {
    private var session: Session? = null

    override fun onServiceConnected(service: AccessibilityService) = start(service)

    internal fun start(context: Context) {
        stop()
        if (!canSync()) return
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        val next = Session(context, manager)
        session = next
        try {
            manager.addPrimaryClipChangedListener(next.listener)
        } catch (_: RuntimeException) {
            stop()
            Log.w(TAG, "Could not register clipboard listener")
        }
    }

    override fun onServiceDisconnected() = stop()

    fun stop() {
        val previous = session ?: return
        session = null
        previous.scope.cancel()
        try {
            previous.manager.removePrimaryClipChangedListener(previous.listener)
        } catch (_: RuntimeException) {
            Log.w(TAG, "Could not remove clipboard listener")
        }
    }

    fun checkNow(context: Context?) {
        session?.read(context)
    }

    private inner class Session(val context: Context, val manager: ClipboardManager) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val listener = ClipboardManager.OnPrimaryClipChangedListener { read(null) }
        private var lastText: String? = null
        private var lastImageHash: Int? = null

        fun read(foreground: Context?) {
            // A change callback or a delayed foreground check can outlive a toggle.
            if (session !== this || !canSync()) return
            val clip = try {
                readClip(foreground?.getSystemService(ClipboardManager::class.java) ?: manager)
            } catch (_: RuntimeException) {
                // Android may deny background reads. Check again on foreground.
                null
            } ?: return
            if (clip.itemCount == 0) return
            val item = clip.getItemAt(0)
            val imageType = (0 until clip.description.mimeTypeCount)
                .map { clip.description.getMimeType(it) }.firstOrNull { it.startsWith("image/") }
            if (imageType != null) {
                val uri = item.uri ?: return
                scope.launch {
                    if (!canSync()) return@launch
                    val bytes = try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (output.size() + count > MAX_IMAGE_BYTES) return@launch
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        null
                    } ?: return@launch
                    if (bytes.isEmpty() || !canSync()) return@launch
                    val hash = bytes.contentHashCode()
                    synchronized(this@Session) {
                        if (hash == lastImageHash) return@launch
                        lastImageHash = hash
                    }
                    publish("clipboard.image_copied", mapOf(
                        "image_base64" to Base64.encodeToString(bytes, Base64.NO_WRAP),
                        "mime_type" to imageType, "size_bytes" to bytes.size.toString()
                    ))
                }
                return
            }
            val text = item.text?.toString()
            if (text.isNullOrEmpty() || text == lastText) return
            lastText = text
            scope.launch { publish("clipboard.text_copied", mapOf("text" to text)) }
        }

        private suspend fun publish(type: String, payload: Map<String, String>) {
            currentCoroutineContext().ensureActive()
            if (!canSync()) return
            eventReceiver.onEventReceived(RawEvent(
                id = UUID.randomUUID().toString(), timestamp = System.currentTimeMillis(),
                type = type, payload = payload, sourceDeviceId = "local"
            ))
        }
    }

    private companion object {
        const val TAG = "ClipboardMonitor"
        const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    }
}


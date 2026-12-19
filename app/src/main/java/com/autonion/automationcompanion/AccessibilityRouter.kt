package com.autonion.automationcompanion

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AccessibilityRouter {

    private val features = java.util.concurrent.CopyOnWriteArraySet<AccessibilityFeature>()
    private var connectedServiceRef: java.lang.ref.WeakReference<AccessibilityService>? = null

    // Observable connection state for Compose UI
    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    /** Invalidate recorder choices without reading event text or the source tree. */
    @Volatile var windowGeneration: Long = 0
        private set

    @Volatile var lastWindowChangeMs: Long = 0
        private set

    fun register(feature: AccessibilityFeature) {
        features.add(feature)
        // If service is already connected, notify the new feature immediately
        connectedServiceRef?.get()?.let {
            updateEvents(it)
            feature.onServiceConnected(it)
        }
    }

    fun unregister(feature: AccessibilityFeature) {
        if (features.remove(feature)) getService()?.let(::updateEvents)
    }

    // Keep foreground-app changes for exclusions and app triggers. Request editor and
    // recording events only for the lifetime of their respective listeners.
    internal fun eventMask(): Int = features.fold(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
        mask, feature -> mask or feature.eventTypes
    }

    private fun updateEvents(service: AccessibilityService) {
        val info = service.serviceInfo ?: return
        val mask = eventMask()
        if (info.eventTypes != mask) {
            info.eventTypes = mask
            service.serviceInfo = info
        }
    }

    fun onServiceConnected(service: AccessibilityService) {
        connectedServiceRef = java.lang.ref.WeakReference(service)
        updateEvents(service)
        _isConnected.value = true
        features.forEach { it.onServiceConnected(service) }
    }
    
    fun onServiceDestroyed() {
        connectedServiceRef = null
        _isConnected.value = false
        features.toList().forEach { it.onServiceDisconnected() }
    }
    
    fun isServiceConnected(): Boolean = connectedServiceRef?.get() != null

    fun getService(): AccessibilityService? = connectedServiceRef?.get()

    fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName != service.packageName) {
            windowGeneration++
            lastWindowChangeMs = android.os.SystemClock.uptimeMillis()
        }
        features.forEach {
            if ((it.eventTypes and event.eventType) != 0) it.onEvent(service, event)
        }
    }
}

interface AccessibilityFeature {
    val eventTypes: Int get() = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    fun onServiceConnected(service: AccessibilityService) {}
    fun onServiceDisconnected() {}
    fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {}
}

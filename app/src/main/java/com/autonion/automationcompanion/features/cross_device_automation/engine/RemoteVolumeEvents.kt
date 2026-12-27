package com.autonion.automationcompanion.features.cross_device_automation.engine

/**
 * The same press can reach Accessibility, the remote volume provider and the volume observer.
 * Ignore echoes across paths, but don't swallow a second deliberate tap on the same path.
 */
internal class RemoteVolumeEvents {
    enum class Source { KEY, PROVIDER, OBSERVER }
    private var previous: Source? = null
    private var previousAt = 0L
    private var previousButton = 0

    fun accept(button: Int, source: Source, now: Long): Boolean {
        if (button == previousButton && previous != null && previous != source && now - previousAt in 0..450) {
            return false
        }
        previous = source
        previousAt = now
        previousButton = button
        return true
    }
}

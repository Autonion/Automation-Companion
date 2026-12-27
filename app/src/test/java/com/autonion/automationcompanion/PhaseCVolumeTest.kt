package com.autonion.automationcompanion

import com.autonion.automationcompanion.automation.actions.volume.VolumeControl
import com.autonion.automationcompanion.automation.actions.volume.VolumeControl.*
import com.autonion.automationcompanion.automation.actions.volume.VolumeDevice
import com.autonion.automationcompanion.automation.actions.volume.VolumeVerifier
import com.autonion.automationcompanion.automation.actions.volume.desktopLevels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PhaseCVolumeTest {
    private class FakeDevice : VolumeDevice {
        val values = mutableMapOf(RING to 14, MEDIA to 70, ALARM to 12, MODE to 2)
        val writes = mutableListOf<VolumeControl>()
        var ignore: VolumeControl? = null
        var denied: VolumeControl? = null
        var unreadable: VolumeControl? = null
        var hardening = false
        override fun range(control: VolumeControl) = when (control) {
            RING -> 0..16
            MEDIA -> 0..160
            ALARM -> 3..16
            MODE -> 0..2
        }
        override fun read(control: VolumeControl): Int {
            check(control != unreadable)
            return values.getValue(control)
        }
        override fun write(control: VolumeControl, index: Int) {
            writes += control
            if (control == denied) throw SecurityException()
            check(!hardening)
            if (control != ignore) values[control] = index
        }
    }

    private val device = FakeDevice()
    private val verifier = VolumeVerifier { }

    @Test fun realmePartialResultDoesNotClaimSuccess() = runBlocking {
        device.ignore = MEDIA
        val result = verifier.apply(device, mapOf(RING to 13, MEDIA to 69, ALARM to 11, MODE to 2))
        assertFalse(result.matches)
        assertTrue(result.detail.contains("Media wanted 69, got 70"))
        assertEquals(mapOf(MEDIA to 69), result.retry)
        assertEquals(listOf(RING, MEDIA, ALARM), device.writes)
        assertEquals(11, device.values[ALARM])
    }

    @Test fun desktopPatchChangesOnlyNamedStreams() = runBlocking {
        val request = desktopLevels(mapOf("media_volume" to "0"))
        assertTrue(verifier.apply(device, request).matches)
        assertEquals(listOf(MEDIA), device.writes)
        assertTrue(verifier.apply(device, mapOf(MEDIA to 112)).matches)
        assertEquals(112, device.values[MEDIA])
    }

    @Test fun invalidOrEmptyDesktopRequestsDontAccidentallyMute() = runBlocking {
        for (params in listOf(emptyMap(), mapOf("media_volume" to "-1"),
                mapOf("media_volume" to "1", "ringer_mode" to "invalid"), mapOf("alarm_volume" to "oops"))) {
            assertFalse(verifier.apply(device, desktopLevels(params)).matches)
        }
        assertTrue(device.writes.isEmpty())
    }

    @Test fun limitsAreReportedEvenWhenNearestLevelWorks() = runBlocking {
        val result = verifier.apply(device, mapOf(ALARM to 0, MEDIA to 170))
        assertFalse(result.matches)
        assertTrue(result.retry.isEmpty())
        assertEquals(3, device.values[ALARM])
        assertEquals(160, device.values[MEDIA])
        assertTrue(result.detail.contains("device limit 3"))
    }

    @Test fun deniedModeDoesNotHideSuccessfulMediaChange() = runBlocking {
        device.denied = MODE
        val request = desktopLevels(mapOf("ringer_mode" to "silent", "media_volume" to "62"))
        val result = verifier.apply(device, request)
        assertFalse(result.matches)
        assertTrue(result.detail.contains("access denied"))
        assertEquals(62, device.values[MEDIA])
        assertEquals(listOf(MEDIA, MODE), device.writes)
    }

    @Test fun throwingPlatformAndFailedReadbackAreNotSuccess() = runBlocking {
        device.hardening = true
        device.unreadable = RING
        val result = verifier.apply(device, mapOf(RING to 3, MEDIA to 100))
        assertFalse(result.matches)
        assertTrue(result.detail.contains("unverified"))
        assertEquals(listOf(MEDIA), device.writes)
    }

    @Test fun delayedReadbackNeverReplaysTheWrite() = runBlocking {
        device.ignore = MEDIA
        var waits = 0
        val delayed = VolumeVerifier { if (++waits == 2) device.values[MEDIA] = 69 }
        assertTrue(delayed.apply(device, mapOf(MEDIA to 69)).matches)
        assertEquals(listOf(MEDIA), device.writes)
    }

    @Test fun concurrentRulesEachVerifyTheirOwnChanges() = runBlocking {
        val serialized = VolumeVerifier { delay(30) }
        val first = async { serialized.apply(device, mapOf(MEDIA to 43)) }
        val second = async { serialized.apply(device, mapOf(MEDIA to 99)) }
        assertTrue(first.await().matches)
        assertTrue(second.await().matches)
        assertEquals(99, device.values[MEDIA])
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagates() {
        runBlocking { VolumeVerifier { throw CancellationException() }.apply(device, mapOf(RING to 4)) }
    }
}

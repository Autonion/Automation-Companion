package com.autonion.automationcompanion

import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AgentTransportTest {
    private val desktop = Device("fixture", "Test", ipAddress = "127.0.0.1", port = 4546,
        tlsFingerprint = "a".repeat(64))

    @After fun cleanup() = AgentTransport.clear()

    @Test fun stopInvalidatesAccessImmediatelyAndCancelsOffCallerThread() = retireSession(false)
    @Test fun rotatingAccessCancelsOnlyThePreviousClient() = retireSession(true)

    @Test fun deniedGrantBlocksRequestBeforeItLeavesTheClient() =
        assertRequestBlocked { false }

    @Test fun revokedSessionCannotSendAfterAnInFlightGrantCheck() =
        assertRequestBlocked {
            AgentTransport.clear()
            true
        }

    private fun assertRequestBlocked(grant: () -> Boolean) {
        var checked = false
        AgentTransport.update(desktop, "a".repeat(43) + "=") {
            checked = true
            grant()
        }
        val access = AgentTransport.sessions.value.getValue(desktop.id)
        val client = access.client.newBuilder().addInterceptor {
            throw AssertionError("Request passed the Agent access check")
        }.build()
        val request = Request.Builder().url(access.url + "/api/tags").build()
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertTrue(checked)
    }

    private fun retireSession(replace: Boolean) {
        AgentTransport.update(desktop, "a".repeat(43) + "=")
        val old = AgentTransport.sessions.value.getValue(desktop.id)
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val cancellationThread = AtomicReference<Thread>()
        // Hold a request inside the real shared dispatcher without opening a network socket.
        val client = old.client.newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                cancellationThread.set(Thread.currentThread())
                cancelled.countDown()
            }
        }).addInterceptor {
            started.countDown()
            cancelled.await(5, TimeUnit.SECONDS)
            throw IOException("Test request finished")
        }.build()
        val request = Request.Builder().url(old.url + "/api/tags").build()
        val call = client.newCall(request)
        val worker = thread {
            try { call.execute().close() } catch (_: IOException) { }
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            if (replace) AgentTransport.update(desktop, "b".repeat(43) + "=")
            else AgentTransport.clear()
            val current = AgentTransport.sessions.value[desktop.id]
            if (replace) assertNotNull(current) else assertNull(current)
            assertNotSame(old, current)
            assertTrue(cancelled.await(5, TimeUnit.SECONDS))
            assertNotSame(Thread.currentThread(), cancellationThread.get())
            assertSame(current, AgentTransport.sessions.value[desktop.id])
        } finally {
            cancelled.countDown()
            worker.join(5000)
        }
    }
}

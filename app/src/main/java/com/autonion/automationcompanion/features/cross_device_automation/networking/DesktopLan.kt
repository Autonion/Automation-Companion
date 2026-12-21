package com.autonion.automationcompanion.features.cross_device_automation.networking

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import androidx.annotation.WorkerThread
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus

internal fun Device.canKeepSocketFrom(original: Device): Boolean =
    status == DeviceStatus.UNADVERTISED && isSelected && isConnected && isPaired &&
        !manualAddress && !isServiceOnly && discoveredNetwork != null &&
        discoveredNetwork == original.discoveredNetwork && id == original.id &&
        agentId == original.agentId && name == original.name &&
        ipAddress == original.ipAddress && port == original.port && tlsFingerprint == original.tlsFingerprint

/** A service chosen in the system picker grants a route, never general access to saved IPs. */
internal object DesktopLan {
    const val SERVICE_TYPE = "_myautomation._tcp"

    fun scoped(context: Context) =
        Build.VERSION.SDK_INT >= 37 && context.applicationInfo.targetSdkVersion >= 37

    fun canUseAddress(context: Context) = !scoped(context) ||
        context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    fun canConnect(context: Context, device: Device): Boolean {
        if (device.status == DeviceStatus.UNADVERTISED) return false
        if (!scoped(context) || device.ipAddress == "127.0.0.1") return true
        if (!device.manualAddress) return device.discoveredNetwork != null && device.status == DeviceStatus.ONLINE
        return validAddress(device.ipAddress) && device.isPaired && !device.isServiceOnly &&
            canUseAddress(context)
    }

    /**
     * Recheck the picker grant before sending an HTTPS request within a live Agent session.
     * The WebSocket and HTTPS client share the same Network, pinned peer and session lifetime.
     * Never use this to establish or reconnect the WebSocket from a remembered address.
     */
    @WorkerThread
    fun canUseAgentSession(context: Context, device: Device): Boolean {
        if (Build.VERSION.SDK_INT < 37 || !scoped(context) || device.ipAddress == "127.0.0.1") return true
        if (device.manualAddress) return canConnect(context, device)
        val network = device.discoveredNetwork ?: return false
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        if (connectivity.getNetworkCapabilities(network) == null) return false
        if (canUseAddress(context)) return true
        val nsd = context.getSystemService(NsdManager::class.java) ?: return false
        // Called on the OkHttp worker. Neither the UI nor the WebSocket event loop waits.
        val done = CountDownLatch(1)
        var granted = false
        return try {
            nsd.checkPermissionForService(device.name, SERVICE_TYPE, { it.run() }) {
                granted = it == NsdManager.SERVICE_PERMISSION_GRANTED
                done.countDown()
            }
            done.await(2, TimeUnit.SECONDS) && granted && connectivity.getNetworkCapabilities(network) != null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Agent permission check interrupted")
        } catch (_: RuntimeException) {
            false
        }
    }

    // Direct entry accepts private IPv4 literals only. Never resolve a user-supplied hostname.
    fun validAddress(text: String, allowLinkLocal: Boolean = false): Boolean {
        val parts = text.split('.')
        if (parts.size != 4) return false
        val bytes = parts.map {
            if (it.length !in 1..3 || it.any { c -> c !in '0'..'9' } ||
                (it.length > 1 && it.startsWith('0'))) return false
            it.toInt().also { value -> if (value > 255) return false }
        }
        return bytes[0] == 10 || (bytes[0] == 172 && bytes[1] in 16..31) ||
            (bytes[0] == 192 && bytes[1] == 168) ||
            (allowLinkLocal && bytes[0] == 169 && bytes[1] == 254)
    }
}

package com.autonion.automationcompanion.features.cross_device_automation.host_management

import android.net.Network
import android.net.nsd.DiscoveryRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Android 17. Only an explicit button press can open the picker. All callbacks run on Main. */
@RequiresApi(37)
internal class ScopedDesktopDiscovery(
    private val nsd: NsdManager,
    private val type: String,
    private val executor: Executor,
    private val scope: CoroutineScope,
    private val publish: suspend (NsdServiceInfo, Boolean) -> Boolean,
    private val lost: suspend (String, Network?) -> Unit,
    private val unadvertised: suspend (String, Network) -> Unit,
    private val message: (String?) -> Unit
) {
    private var discovery: NsdManager.DiscoveryListener? = null
    private var picker: Watch? = null
    private val watches = mutableMapOf<String, Watch>()
    private var running = false

    fun start() {
        running = true
        if (discovery != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (discovery !== this) return
                val existing = watches[info.serviceName]
                if (existing != null && existing.route == info.network) return
                if (existing != null) existing.invalidateRoute()
                track(info)
            }
            // The info callback owns loss and reappearance on the tracked network.
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, error: Int) = ended()
            override fun onStopDiscoveryFailed(serviceType: String, error: Int) = ended()
            override fun onDiscoveryStopped(serviceType: String) = ended()
            private fun ended() { if (discovery === this) discovery = null }
        }
        discovery = listener
        try {
            val request = DiscoveryRequest.Builder(type)
                .setFlags(DiscoveryRequest.FLAG_USER_APPROVED_ONLY).build()
            nsd.discoverServices(request, executor, listener)
        } catch (e: RuntimeException) {
            discovery = null
            Log.w("DesktopDiscovery", "Approved desktop discovery unavailable", e)
        }
    }

    private fun track(info: NsdServiceInfo): Watch {
        val watch = Watch(info.serviceName, info.network)
        watches.put(info.serviceName, watch)?.unregister()
        try {
            nsd.registerServiceInfoCallback(info, executor, watch)
        } catch (_: RuntimeException) {
            watch.failed()
        }
        return watch
    }

    fun choose() {
        if (!running || picker != null) return
        message(null)
        val watch = Watch(null)
        picker = watch
        try {
            val request = DiscoveryRequest.Builder(type)
                .setFlags(DiscoveryRequest.FLAG_SHOW_PICKER).build()
            nsd.registerServiceInfoCallback(request, executor, watch)
        } catch (e: RuntimeException) {
            watch.failed()
        }
    }

    fun refresh() {
        if (!running) return
        if (discovery == null) start()
        for ((name, watch) in watches.toMap()) checkAccess(name, watch)
    }

    private fun checkAccess(name: String, watch: Watch) {
        try {
            nsd.checkPermissionForService(name, type, executor) { permission ->
                if (watches[name] === watch && permission != NsdManager.SERVICE_PERMISSION_GRANTED) {
                    watch.failed()
                }
            }
        } catch (_: RuntimeException) {
            watch.failed()
        }
    }

    fun stop() {
        running = false
        val previous = discovery
        discovery = null
        if (previous != null) runCatching { nsd.stopServiceDiscovery(previous) }
        val active = watches.values.toList() + listOfNotNull(picker)
        picker = null
        watches.clear()
        active.forEach { it.unregister() }
        message(null)
    }

    private inner class Watch(val name: String?, val route: Network? = null) : NsdManager.ServiceInfoCallback {
        private var network: Network? = route
        private fun current() = running && (picker === this || name?.let { watches[it] === this } == true)

        fun invalidateRoute() {
            val key = name ?: return
            val old = network ?: return
            scope.launch { if (running) lost(key, old) }
        }

        override fun onServiceUpdated(info: NsdServiceInfo) {
            if (!current()) return
            if (picker === this) {
                // The picker is a one-shot request. Its unregistration must never
                // invalidate the live route or a subsequent change of address.
                picker = null
                unregister()
                track(info).update(info, true)
            } else {
                update(info, false)
            }
        }

        private fun update(info: NsdServiceInfo, chosen: Boolean) {
            if (!current()) return
            network = info.network
            scope.launch {
                if (current() && !publish(info, chosen)) {
                    lost(info.serviceName, null)
                    message("This desktop has no usable address. Check Wi-Fi and update Autonion Agent.")
                } else if (current()) message(null)
            }
        }

        override fun onServiceLost() = unavailable(network)
        override fun onServiceLost(info: NsdServiceInfo) = unavailable(info.network)
        private fun unavailable(route: Network?) {
            val key = name ?: return
            if (!current() || route != network) return
            // Android may expire a multicast record while unicast traffic is still flowing.
            // Block new pairings and reconnects. Permission loss still invalidates the live route.
            scope.launch {
                if (!current() || route != network) return@launch
                if (route == null) lost(key, null) else {
                    unadvertised(key, route)
                    checkAccess(key, this@Watch)
                }
            }
        }

        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = failed()
        override fun onServiceInfoCallbackUnregistered() {
            if (picker === this) picker = null // Cancel leaves every existing connection intact.
            else if (current()) failed()
        }

        fun failed() {
            if (!current()) return
            if (picker === this) picker = null
            name?.let { key ->
                watches.remove(key)
                scope.launch { if (running && key !in watches) lost(key, null) }
            }
            unregister()
            message("Desktop access is unavailable. Choose the desktop again to reconnect.")
        }

        fun unregister() { runCatching { nsd.unregisterServiceInfoCallback(this) } }
    }
}

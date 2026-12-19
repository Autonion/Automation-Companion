package com.autonion.automationcompanion.features.system_context_automation.wifi.engine

import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.util.Log
import androidx.core.location.LocationManagerCompat
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventBus
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.shared.executor.SlotExecutor
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState
import com.autonion.automationcompanion.features.system_context_automation.shared.utils.PermissionUtils
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

object WiFiMonitorManager {
    private const val TAG = "WiFiMonitorManager"
    private var monitor: Monitor? = null

    @Synchronized
    fun initialize(context: Context) {
        // Also called when a rule changes. Remember an existing connection for a new
        // disconnect rule without synthesizing a second connect event.
        monitor?.let {
            it.refresh()
            return
        }
        val app = context.applicationContext
        val callback = Monitor(app)
        try {
            val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request, callback)
            monitor = callback
        } catch (e: RuntimeException) {
            callback.close()
            Log.e(TAG, "Unable to register Wi-Fi monitoring", e)
        }
    }

    @Synchronized
    fun shutdown(context: Context) {
        val callback = monitor ?: return
        monitor = null
        callback.close()
        context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
    }

    private class Monitor(private val app: Context) : ConnectivityManager.NetworkCallback() {
        private val scope = CoroutineScope(Dispatchers.IO)
        private val connections = WifiConnections<Network>()
        private val events = Channel<suspend () -> Unit>(Channel.UNLIMITED)

        init {
            // A quick switch must process the old network and the new one in callback order.
            scope.launch {
                for (event in events) {
                    try {
                        event()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Wi-Fi event unavailable (${e.javaClass.simpleName})")
                    }
                }
            }
        }

        fun close() {
            events.cancel()
            scope.cancel()
        }

        fun refresh() { events.trySend { evaluate() } }
        override fun onAvailable(network: Network) { events.trySend { evaluate(network, true) } }
        override fun onLost(network: Network) { events.trySend { evaluate(network, false) } }

        private suspend fun evaluate(network: Network? = null, connected: Boolean = false) {
            val rules = AppDatabase.get(app).slotDao().getEnabledSlotsByType("WIFI")
                .mapNotNull { slot -> slot.wifiRule()?.let { slot to it } }
            val namedEvents = CrossDeviceAutomationManager.wifiNameEvents()
            val needsName = namedEvents.isNotEmpty() || rules.any { it.second.needsNetworkName }
            val reader = if (needsName && PermissionUtils.isLocationPermissionGranted(app) &&
                LocationManagerCompat.isLocationEnabled(app.getSystemService(LocationManager::class.java))
            ) ::readName else null

            if (network == null) return connections.refresh(reader)
            val change = connections.update(network, connected, reader) ?: return
            if (change.anyWifiChanged) {
                val type = if (change.state == ConnectionState.CONNECTED) "system.wifi.connected"
                    else "system.wifi.disconnected"
                val payload = if (type in namedEvents && change.name != null) mapOf("ssid" to change.name)
                    else emptyMap()
                EventBus.publish(RawEvent(UUID.randomUUID().toString(), System.currentTimeMillis(), type, "local", payload))
            }

            for ((slot, rule) in rules) {
                if (change.matches(rule)) SlotExecutor.execute(app, slot.id, slot)
            }
        }

        @Suppress("DEPRECATION")
        private fun readName(network: Network): String? = try {
            // WifiManager reports the primary Wi-Fi only. Never attribute that name
            // to a second Wi-Fi link or a callback for an already lost network.
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val current = connectivity.activeNetwork
            val matched = current == network || connectivity.allNetworks.singleOrNull {
                val caps = connectivity.getNetworkCapabilities(it)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            } == network
            if (matched) app.getSystemService(WifiManager::class.java).connectionInfo?.ssid else null
        } catch (_: SecurityException) {
            null
        }
    }
}

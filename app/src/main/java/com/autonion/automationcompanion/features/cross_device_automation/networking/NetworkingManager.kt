package com.autonion.automationcompanion.features.cross_device_automation.networking

import com.autonion.automationcompanion.features.cross_device_automation.engine.RemoteTarget
import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.cross_device_automation.data.DeviceAuthManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.*
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver
import com.google.gson.Gson
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import okhttp3.*
import java.util.concurrent.ConcurrentHashMap
import com.autonion.automationcompanion.features.flow_automation.data.ListFlowsRequest
import com.autonion.automationcompanion.features.flow_automation.data.TriggerFlowRequest

/** All connection lifecycle mutations run through one event queue. Socket callbacks carry
 * their attempt, so a late callback can never close or authenticate a replacement. */
class NetworkingManager(
    private val context: Context,
    private val deviceRepository: DeviceRepository,
    private val eventReceiver: EventReceiver,
    private val deviceAuthManager: DeviceAuthManager,
    private val retryDelayMs: Long = 250L
) {
    companion object { private const val TAG = "NetworkingManager" }

    interface NetworkingListener {
        fun onDeviceConnected(device: Device)
        fun onDeviceDisconnected(deviceId: String)
        fun onMessageReceived(deviceId: String, rawJson: String)
        fun onAgentVersionReceived(deviceId: String, agentVersion: String?, minCompanionVersion: String?) {}
        fun onPairingRequired(deviceId: String, deviceName: String) {}
        fun onPairingSuccess(deviceId: String) {}
        fun onPairingClosed(deviceId: String) {}
        fun onPairingFailed(deviceId: String, error: String) {}
    }

    private class Attempt(val device: Device, val generation: Long, val endpoint: String) {
        var socket: WebSocket? = null
        var authenticated = false
        var agentId: String? = device.agentId
        var secret = ""
        var pairingSubmitted = false
        var helperSecret = ""
        var timeout: Job? = null
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val events = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val attempts = mutableMapOf<String, Attempt>()
    private val endpoints = mutableMapOf<String, Attempt>()
    private val retryJobs = mutableMapOf<String, Job>()
    private val retryCounts = mutableMapOf<String, Int>()
    private val blockedDevices = mutableSetOf<String>()
    private data class Connection(val socket: WebSocket, val serviceOnly: Boolean)
    private val activeConnections = ConcurrentHashMap<String, Connection>()
    private val gson = Gson()
    private var collectionJob: Job? = null
    @Volatile private var enabled = false
    @Volatile private var generation = 0L
    var listener: NetworkingListener? = null

    private val _responseFlow = MutableSharedFlow<PromptResponse>(extraBufferCapacity = 16)
    val responseFlow: SharedFlow<PromptResponse> = _responseFlow.asSharedFlow()

    init {
        scope.launch {
            for (event in events) {
                try { event() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Log.e(TAG, "Connection event failed", e) }
            }
        }
    }

    private fun post(event: suspend () -> Unit) { events.trySend(event) }
    fun hasActiveConnections(): Boolean = enabled && activeConnections.isNotEmpty()
    internal fun hasClipboardPeer(): Boolean = enabled && activeConnections.values.any { !it.serviceOnly }

    // The pre-login helper is a distinct connection, never a clipboard recipient.
    internal fun broadcastClipboard(event: Any) {
        activeConnections.forEach { (id, peer) ->
            if (enabled && !peer.serviceOnly && activeConnections[id] === peer) send(id, peer.socket, event)
        }
    }
    fun connectedDeviceIds(): Set<String> = if (enabled) activeConnections.keys.toSet() else emptySet()

    @Synchronized fun start(onRestored: (() -> Unit)? = null) {
        if (enabled) return
        enabled = true
        val epoch = ++generation
        collectionJob = scope.launch {
            for (saved in deviceAuthManager.rememberedDevices()) {
                if (!enabled || generation != epoch) return@launch
                if (deviceRepository.getAllDevices().first().none { it.id == saved.id || it.agentId == saved.agentId }) {
                    deviceRepository.addOrUpdateDevice(saved)
                    // Repository auto-selection is for newly discovered peers, not a saved deselection.
                    deviceRepository.mutateDevice(saved.id) { it.copy(isSelected = saved.isSelected) }
                }
            }
            if (!enabled || generation != epoch) return@launch
            onRestored?.invoke()
            deviceRepository.getAllDevices().collect { devices ->
                devices.forEach { deviceAuthManager.rememberDevice(it) }
                val selected = devices.filter { it.isSelected }
                val observedIds = selected.map { it.id }.toSet()
                post { if (enabled && generation == epoch) {
                    blockedDevices.retainAll(observedIds)
                    reconcile()
                } }
            }
        }
    }

    fun refreshRoutes() = post { if (enabled) reconcile() }

    /** A direct address only changes the route to a previously verified identity. */
    internal fun useAddress(id: String, address: String, port: Int) = post {
        if (!enabled || !DesktopLan.validAddress(address) || port !in 1..65535 ||
            !DesktopLan.canUseAddress(context)) return@post
        val device = deviceRepository.getDeviceById(id) ?: return@post
        val agent = device.agentId ?: return@post
        val pin = deviceAuthManager.trustedPin(agent)
        if (device.isConnected || device.isServiceOnly || !device.isPaired || !AgentTransport.valid(pin) ||
            deviceAuthManager.trustedSecret(agent, requireNotNull(pin)).isNullOrBlank()) return@post
        retryJobs.remove(id)?.cancel()
        retryCounts.remove(id)
        blockedDevices.remove(id)
        deviceRepository.mutateDevice(id) {
            it.copy(ipAddress = address, port = port, tlsFingerprint = pin, isSelected = true,
                discoveredNetwork = null, manualAddress = true, status = DeviceStatus.UNKNOWN)
        }
        reconcile()
    }

    /** Fresh network/discovery evidence should not wait behind an old failure backoff. */
    fun retrySelectedConnections(deviceId: String? = null, chosen: Boolean = false) = post {
        if (!enabled) return@post
        // Explicit reselection after pairing failed can start a fresh handshake.
        if (chosen && deviceId != null) blockedDevices.remove(deviceId)
        for (device in deviceRepository.getSelectedDevices().first()) {
            if (deviceId != null && device.id != deviceId) continue
            val attempt = attempts[device.id]
            if (device.id in blockedDevices || attempt?.authenticated == true ||
                device.connectionState == ConnectionState.PAIRING) continue
            // Repeated NSD results for the same endpoint must not restart an in-flight handshake.
            if (deviceId != null && attempt != null && attempt.endpoint == endpoint(device)) continue
            retryJobs.remove(device.id)?.cancel()
            retryCounts.remove(device.id)
            attempt?.let { finish(it, false, "Network or discovery refreshed") }
            connect(device)
        }
    }

    @Synchronized fun stop() {
        enabled = false
        val epoch = ++generation
        collectionJob?.cancel()
        collectionJob = null
        // Immediately prevent callers from sending new commands during shutdown.
        activeConnections.clear()
        AgentTransport.clear()
        post {
            retryJobs.values.forEach { it.cancel() }; retryJobs.clear()
            retryCounts.clear(); blockedDevices.clear()
            attempts.values.filter { it.generation < epoch }.toList().forEach {
                finish(it, retry = false, reason = "Sync stopped")
            }
        }
    }

    private suspend fun reconcile() {
        val saved = deviceRepository.getSelectedDevices().first()
        blockedDevices.retainAll(saved.map { it.id }.toSet())
        val selected = saved.associateBy { it.id }
        for ((id, attempt) in attempts.toMap()) {
            val device = selected[id]
            if (device == null || !wanted(attempt, device)) {
                retryJobs.remove(id)?.cancel()
                finish(attempt, retry = false, reason = "Selection, network access or address changed")
            }
        }
        for (id in retryJobs.keys.toList()) if (selected[id]?.let { DesktopLan.canConnect(context, it) } != true) {
            retryJobs.remove(id)?.cancel(); retryCounts.remove(id)
            setState(id, ConnectionState.DISCONNECTED)
        }
        for (device in selected.values) {
            if (device.id !in attempts && device.id !in retryJobs && device.id !in blockedDevices) connect(device)
        }
    }

    private fun endpoint(device: Device): String =
        "${device.ipAddress}:${device.port}:${device.tlsFingerprint}:${device.isServiceOnly}:${device.discoveredNetwork}:${device.manualAddress}"
    private fun current(attempt: Attempt): Boolean = enabled && attempt.generation == generation &&
        attempts[attempt.device.id] === attempt

    private fun wanted(attempt: Attempt, device: Device): Boolean {
        if (!current(attempt) || !device.isSelected || endpoint(device) != attempt.endpoint) return false
        if (device.status != DeviceStatus.UNADVERTISED) return DesktopLan.canConnect(context, device)
        // Keep the authenticated session only while the original WebSocket is live.
        // The Agent client also checks Android access on each Ollama request.
        return attempt.authenticated && activeConnections[device.id]?.socket === attempt.socket &&
            device.canKeepSocketFrom(attempt.device)
    }

    private suspend fun wanted(attempt: Attempt): Boolean =
        deviceRepository.getDeviceById(attempt.device.id)?.let { wanted(attempt, it) } == true

    @Synchronized private fun publishOllamaAccess(attempt: Attempt, token: String?) {
        val device = attempt.device
        if (!current(attempt) || !attempt.authenticated || device.isServiceOnly) return
        // Discovery expiry alone doesn't end the paired session. wanted() still retires it
        // on route/identity changes, deselection and permission loss.
        AgentTransport.update(device, token) {
            enabled && generation == attempt.generation &&
                activeConnections[device.id]?.socket === attempt.socket &&
                DesktopLan.canUseAgentSession(context, device)
        }
    }

    private suspend fun setState(id: String, state: ConnectionState) {
        deviceRepository.mutateDevice(id) {
            if (state == ConnectionState.DISCONNECTED && it.status == DeviceStatus.UNADVERTISED)
                it.copy(connectionState = state, status = DeviceStatus.OFFLINE, discoveredNetwork = null)
            else it.copy(connectionState = state)
        }
    }

    private suspend fun connect(device: Device) {
        if (!enabled || !device.isSelected || device.id in attempts || endpoint(device) in endpoints) return
        if (!DesktopLan.canConnect(context, device)) return
        // Discovery supplies a route. Only the signed-in Agent supplies the helper certificate pin.
        val agent = device.agentId
        val helper = if (device.isServiceOnly && agent != null) deviceAuthManager.helperTrust(agent) else null
        val pin = if (device.isServiceOnly) helper?.first else device.tlsFingerprint
        if (agent.isNullOrBlank() || !AgentTransport.valid(pin)) {
            listener?.onPairingFailed(device.id, if (device.isServiceOnly)
                "Sign in to Windows and connect to the updated Agent once to enable secure remote unlock."
            else "Update Autonion Agent to connect over encrypted Wi-Fi.")
            return
        }
        val request = try {
            require(device.ipAddress.isNotBlank() && device.port in 1..65535)
            Request.Builder().url(HttpUrl.Builder().scheme("https").host(AgentTransport.host(requireNotNull(pin)))
                .port(device.port).addPathSegment("automation").build()).build()
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid endpoint for ${device.name}: ${e.message}")
            scheduleReconnect(device.id)
            return
        }
        val attempt = Attempt(device, generation, endpoint(device))
        attempt.secret = if (device.isServiceOnly) requireNotNull(helper).second
            else deviceAuthManager.trustedSecret(agent, requireNotNull(pin)).orEmpty()
        if (device.manualAddress && attempt.secret.isBlank()) return
        attempts[device.id] = attempt; endpoints[attempt.endpoint] = attempt
        setState(device.id, ConnectionState.CONNECTING)
        try {
            val transport = AgentTransport.client(device.copy(tlsFingerprint = pin))
            attempt.socket = transport.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = post {
                    if (!wanted(attempt)) { finish(attempt, false, "Obsolete connection"); return@post }
                    if (device.isServiceOnly && deviceAuthManager.helperTrust(agent) != helper) {
                        finish(attempt, false, "Unlock trust changed")
                        return@post
                    }
                    setState(device.id, ConnectionState.AUTHENTICATING)
                    val version = runCatching { context.packageManager
                        .getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "unknown"
                    val sent = webSocket.send(gson.toJson(mapOf(
                        "type" to "client_info", "app" to "AutomationCompanion", "version" to version,
                        "deviceId" to deviceAuthManager.deviceId, "deviceName" to deviceAuthManager.deviceName,
                        "deviceSecret" to attempt.secret
                    )))
                    if (!sent) finish(attempt, true, "Identity send failed")
                }
                override fun onMessage(webSocket: WebSocket, text: String) = post {
                    if (wanted(attempt)) handleMessage(attempt, text)
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    // An empty peer close frame is reported as 1005, which cannot be sent on the wire.
                    runCatching { webSocket.close(if (code == 1005) 1000 else code, null) }
                    post { closed(attempt, code, reason) }
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = post { closed(attempt, code, reason) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = post {
                    if (device.isServiceOnly && current(attempt) && t is javax.net.ssl.SSLException) {
                        listener?.onPairingFailed(device.id, "Couldn’t verify the unlock service. Update the Agent and reconnect while signed in to Windows.")
                    }
                    closed(attempt, 1006, t.message ?: "Connection failed")
                }
            })
            timeout(attempt, 20_000)
        } catch (e: Exception) { finish(attempt, true, e.message ?: "Connection setup failed") }
    }

    private fun timeout(attempt: Attempt, millis: Long) {
        attempt.timeout?.cancel()
        attempt.timeout = scope.launch {
            delay(millis)
            post { if (current(attempt)) finish(attempt, true, "Authentication timed out") }
        }
    }

    private suspend fun closed(attempt: Attempt, code: Int, reason: String) {
        if (attempts[attempt.device.id] !== attempt) return
        if (code == 4001 && attempt.authenticated && !attempt.device.isServiceOnly) revoke(attempt)
        else {
            if (code == 4003) blockedDevices.add(attempt.device.id)
            finish(attempt, retry = code != 4003, reason = reason)
        }
    }

    private suspend fun finish(attempt: Attempt, retry: Boolean, reason: String) {
        val id = attempt.device.id
        if (attempts[id] !== attempt) return
        attempts.remove(id)
        AgentTransport.update(attempt.device, null)
        if (endpoints[attempt.endpoint] === attempt) endpoints.remove(attempt.endpoint)
        attempt.timeout?.cancel()
        activeConnections[id]?.takeIf { it.socket === attempt.socket }?.let { activeConnections.remove(id, it) }
        attempt.socket?.cancel()
        // Stop dependent sessions before waiting on the repository to persist the disconnect.
        if (attempt.authenticated) listener?.onDeviceDisconnected(id)
        setState(id, ConnectionState.DISCONNECTED)
        if (!attempt.authenticated) listener?.onPairingClosed(id)
        Log.d(TAG, "Disconnected ${attempt.device.name}: $reason")
        if (retry && deviceRepository.getDeviceById(id)?.let { DesktopLan.canConnect(context, it) } == true)
            scheduleReconnect(id)
    }

    private suspend fun scheduleReconnect(id: String) {
        if (!enabled || id in retryJobs || id in blockedDevices ||
            deviceRepository.getDeviceById(id)?.isSelected != true) return
        val count = retryCounts[id] ?: 0
        retryCounts[id] = (count + 1).coerceAtMost(8)
        val wait = (retryDelayMs * (1L shl count.coerceAtMost(7))).coerceAtMost(30_000L)
        val epoch = generation
        setState(id, ConnectionState.RECONNECTING)
        retryJobs[id] = scope.launch {
            delay(wait)
            post {
                if (epoch != generation || !enabled) return@post
                retryJobs.remove(id)
                val latest = deviceRepository.getDeviceById(id)
                if (latest?.isSelected == true && id !in blockedDevices) connect(latest)
            }
        }
    }

    fun submitPairingPin(deviceId: String, pin: String, verifiedFingerprint: String?) = post {
        val attempt = attempts[deviceId] ?: return@post
        if (!wanted(attempt)) return@post
        if (attempt.device.isServiceOnly || !AgentTransport.valid(verifiedFingerprint) ||
            attempt.device.tlsFingerprint != verifiedFingerprint || attempt.authenticated ||
            !pin.matches(Regex("[0-9]{6}"))) return@post
        attempt.secret = deviceAuthManager.newSecret()
        attempt.helperSecret = deviceAuthManager.newSecret()
        attempt.pairingSubmitted = true
        attempt.socket?.send(gson.toJson(mapOf(
            "type" to "pairing_submit", "pin" to pin.trim(), "deviceId" to deviceAuthManager.deviceId,
            "deviceName" to deviceAuthManager.deviceName, "deviceSecret" to attempt.secret,
            "preloginSecret" to attempt.helperSecret
        )))
    }

    fun disconnectDevice(deviceId: String) = post {
        blockedDevices.add(deviceId)
        retryJobs.remove(deviceId)?.cancel()
        attempts[deviceId]?.let { finish(it, false, "Device disconnected by user") }
    }

    private suspend fun revoke(attempt: Attempt) {
        val id = attempt.device.id
        blockedDevices.add(id)
        attempt.agentId?.let { deviceAuthManager.unpairAgent(it) }
        deviceRepository.mutateDevice(id) {
            it.copy(isPaired = false, isPairingRequired = true, isSelected = false)
        }
        finish(attempt, false, "Pairing revoked")
        listener?.onPairingFailed(id, "Pairing revoked by desktop host.")
    }

    fun sendCommand(deviceId: String, command: Any): Boolean {
        if (!enabled) return false
        val peer = activeConnections[deviceId] ?: return false
        if (peer.serviceOnly && command !is ListFlowsRequest && command !is TriggerFlowRequest) return false
        return send(deviceId, peer.socket, command)
    }

    private fun send(deviceId: String, socket: WebSocket, command: Any): Boolean {
        val sent = socket.send(gson.toJson(command))
        if (!sent) post { attempts[deviceId]?.takeIf { it.socket === socket }?.let {
            finish(it, true, "Command send failed")
        } }
        return sent
    }

    // Keep the exact authenticated desktop connections selected when Start was pressed.
    // A pre-login helper or a newly joined desktop must never receive remote keystrokes.
    internal fun remoteTarget(): RemoteTarget {
        val peers = activeConnections.filterValues { !it.serviceOnly }
        return object : RemoteTarget {
            override fun connected() = enabled && peers.isNotEmpty() &&
                peers.all { (id, peer) -> activeConnections[id] === peer }

            override fun sendKey(key: String): Boolean {
                if (!connected()) return false
                val command = mapOf(
                    "type" to "key_press", "keyName" to key,
                    "transactionId" to java.util.UUID.randomUUID().toString()
                )
                return peers.all { (id, peer) ->
                    enabled && activeConnections[id] === peer && send(id, peer.socket, command)
                }
            }
        }
    }

    fun broadcast(event: Any) { connectedDeviceIds().forEach { sendCommand(it, event) } }

    private suspend fun handleMessage(attempt: Attempt, text: String) {
        val device = attempt.device
        try {
            val jsonObject = gson.fromJson(text, com.google.gson.JsonObject::class.java)
            val type = jsonObject.get("type")?.asString ?: return
            if (type == "auth_result" || type == "connection_ack") {
                val status = jsonObject.get("status")?.asString ?: return
                val agentId = jsonObject.get("agent_id")?.asString ?: attempt.agentId
                val isServiceOnly = jsonObject.get("prelogin")?.asBoolean == true ||
                    jsonObject.get("agent")?.asString?.contains("prelogin", ignoreCase = true) == true
                if (device.isServiceOnly && status in setOf("authentication_failed", "pairing_revoked")) {
                    listener?.onPairingFailed(device.id, "Reconnect to the signed-in Agent to refresh remote unlock access.")
                    finish(attempt, false, "Unlock access unavailable")
                    return
                }
                if (agentId == null || agentId != device.agentId ||
                    (device.isServiceOnly && (status != "authenticated" || !isServiceOnly)) ||
                    (!device.isServiceOnly && isServiceOnly)) {
                    finish(attempt, false, "Unexpected Agent identity")
                    return
                }
                when (status) {
                    "authenticated", "paired_success" -> {
                        if (attempt.authenticated) return
                        attempt.agentId = agentId
                        if (!device.isServiceOnly) {
                            val fingerprint = requireNotNull(device.tlsFingerprint)
                            if (status == "paired_success" && attempt.pairingSubmitted) {
                                if (!deviceAuthManager.saveTrust(agentId, fingerprint, attempt.secret)) {
                                    listener?.onPairingFailed(device.id, "Secure storage unavailable. Unlock and pair again.")
                                    finish(attempt, false, "Could not save Agent trust")
                                    return
                                }
                                deviceAuthManager.markAgentPaired(agentId, attempt.helperSecret)
                            } else if (status != "authenticated" || attempt.secret.isBlank() ||
                                attempt.secret != deviceAuthManager.trustedSecret(agentId, fingerprint)) {
                                finish(attempt, false, "Agent needs a verified PIN")
                                return
                            }
                            jsonObject.get("prelogin_tls_sha256")
                                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                                ?.asString?.let { deviceAuthManager.bindHelper(agentId, fingerprint, it) }
                        }
                        attempt.authenticated = true
                        attempt.timeout?.cancel()
                        retryCounts.remove(device.id)
                        activeConnections[device.id] = Connection(attempt.socket!!, isServiceOnly)
                        deviceRepository.mutateDevice(device.id) { it.copy(
                            connectionState = ConnectionState.CONNECTED, isPaired = true,
                            isPairingRequired = false, agentId = agentId, isServiceOnly = isServiceOnly
                        ) }
                        if (!isServiceOnly) listener?.onAgentVersionReceived(device.id, jsonObject.get("version")?.asString,
                            jsonObject.get("min_companion_version")?.asString)
                        listener?.onPairingSuccess(device.id)
                        deviceRepository.getDeviceById(device.id)?.let { listener?.onDeviceConnected(it) }
                    }
                    "connected" -> {
                        // Older helpers acknowledge transport without authenticating the phone.
                        blockedDevices.add(device.id)
                        finish(attempt, false, "Peer does not support authenticated connections")
                        listener?.onPairingFailed(device.id, "Update the Desktop Agent and unlock helper to connect securely.")
                    }
                    "pairing_required" -> {
                        if (device.manualAddress) {
                            blockedDevices.add(device.id)
                            finish(attempt, false, "Pair again using desktop discovery")
                            listener?.onPairingFailed(device.id, "Choose the desktop again to verify its identity.")
                            return
                        }
                        attempt.agentId = agentId
                        deviceRepository.mutateDevice(device.id) { it.copy(
                            connectionState = ConnectionState.PAIRING, isPaired = false,
                            isPairingRequired = true, agentId = agentId
                        ) }
                        timeout(attempt, 130_000)
                        listener?.onPairingRequired(device.id, device.name)
                    }
                    "pairing_revoked" -> if (attempt.secret.isNotBlank() && !attempt.pairingSubmitted) revoke(attempt)
                        else finish(attempt, false, "Unverified peer")
                    "pairing_failed" -> listener?.onPairingFailed(device.id,
                        jsonObject.get("error")?.asString ?: "Invalid PIN")
                    "pairing_busy" -> {
                        listener?.onPairingFailed(device.id, "Another pairing is in progress on this desktop.")
                        finish(attempt, true, "Pairing busy")
                    }
                    "pairing_disabled", "pairing_expired", "pairing_rejected", "outdated_companion", "authentication_failed" -> {
                        blockedDevices.add(device.id)
                        listener?.onPairingFailed(device.id, jsonObject.get("message")?.asString
                            ?: jsonObject.get("error")?.asString ?: "Pairing was not accepted. Reconnect to try again.")
                        finish(attempt, false, status)
                    }
                }
                return
            }
            if (!attempt.authenticated) return
            if (device.isServiceOnly && type != "flow_list_response" && type != "flow_trigger_response") return
            if (type == "ollama_access") {
                // A grant received just before Stop must not restore access after clear().
                publishOllamaAccess(attempt, jsonObject.get("token")?.takeUnless { it.isJsonNull }?.asString)
                return // Never log or forward session tokens to command handlers.
            }
            listener?.onMessageReceived(device.id, text)
            // 3. Handle prompt/agent responses from Desktop.
            if (type == "prompt_response" || type == "agent_step_result") {
                val transactionId = jsonObject.get("transactionId")?.asString ?: ""
                val rawStatus = jsonObject.get("status")?.asString ?: "unknown"
                val status = when {
                    type == "agent_step_result" && rawStatus.equals("success", ignoreCase = true) ->
                        if (jsonObject.get("goalComplete")?.asBoolean == true) "completed" else "in_progress"
                    type == "agent_step_result" && rawStatus.equals("failed", ignoreCase = true) -> "failed"
                    else -> rawStatus
                }
                val message = jsonObject.get("message")?.asString
                    ?: jsonObject.get("action")?.asString
                    ?: ""

                val responseStatus = try {
                    ResponseStatus.valueOf(status.uppercase())
                } catch (_: Exception) {
                    ResponseStatus.IN_PROGRESS
                }

                // Parse optional data map (e.g. action_history for Save as Flow)
                val dataMap: Map<String, String>? = try {
                    val dataObj = jsonObject.getAsJsonObject("data")
                    dataObj?.entrySet()?.associate { it.key to it.value.asString }
                } catch (_: Exception) { null }

                val response = PromptResponse(
                    transactionId = transactionId,
                    status = responseStatus,
                    message = message,
                    data = dataMap
                )

                scope.launch {
                    _responseFlow.emit(response)
                }

                Log.d(TAG, "Prompt response: $status - $message")
                DebugLogger.info(
                    context, LogCategory.CROSS_DEVICE_SYNC,
                    "Desktop Response",
                    "[$status] $message (txn=$transactionId)",
                    TAG
                )
                return
            }

            // 4. Handle Control & Non-Data Messages (Early Exit)
            if (type == "clipboard.sync_state_changed" ||
                type == "clipboard.set_sync_enabled" ||
                type == "clipboard.get_sync_state" ||
                type == "rule_triggered" ||
                type.startsWith("flow_")
            ) {
                // Handled by listener?.onMessageReceived
                return
            }

            // 5. Handle Data Events (clipboard text/image sync, external events, etc.)
            if (type == "clipboard.text_copied" ||
                type == "clipboard.image_copied" ||
                type.endsWith(".event") ||
                type == "generic_event"
            ) {
                val event = parseRawEventSafely(jsonObject, device.id)
                scope.launch {
                    eventReceiver.onEventReceived(event)
                }
            }

        } catch (e: Exception) { Log.e(TAG, "Failed to parse message from ${device.name}", e) }
    }

    private fun parseRawEventSafely(jsonObject: com.google.gson.JsonObject, defaultDeviceId: String): RawEvent {
        val id = jsonObject.get("id")?.asString ?: java.util.UUID.randomUUID().toString()
        val type = jsonObject.get("type")?.asString ?: ""
        val sourceDeviceId = if (type.startsWith("clipboard.")) defaultDeviceId else jsonObject.get("sourceDeviceId")?.asString
            ?: jsonObject.get("source_device_id")?.asString
            ?: defaultDeviceId

        val timestamp: Long = try {
            val tsElement = jsonObject.get("timestamp")
            when {
                tsElement == null || tsElement.isJsonNull -> System.currentTimeMillis()
                tsElement.isJsonPrimitive && tsElement.asJsonPrimitive.isNumber -> tsElement.asLong
                tsElement.isJsonPrimitive && tsElement.asJsonPrimitive.isString -> {
                    val str = tsElement.asString
                    try {
                        str.toLong()
                    } catch (_: NumberFormatException) {
                        try {
                            val cleanStr = str.substringBefore(".").substringBefore("Z")
                            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
                            sdf.parse(cleanStr)?.time ?: System.currentTimeMillis()
                        } catch (_: Exception) {
                            System.currentTimeMillis()
                        }
                    }
                }
                else -> System.currentTimeMillis()
            }
        } catch (_: Exception) {
            System.currentTimeMillis()
        }

        val payload = mutableMapOf<String, String>()
        try {
            val payloadObj = jsonObject.getAsJsonObject("payload")
            if (payloadObj != null) {
                for (entry in payloadObj.entrySet()) {
                    val value = entry.value
                    if (value != null && !value.isJsonNull) {
                        payload[entry.key] = if (value.isJsonPrimitive) value.asString else value.toString()
                    }
                }
            }
        } catch (_: Exception) { }

        return RawEvent(
            id = id,
            timestamp = timestamp,
            type = type,
            sourceDeviceId = sourceDeviceId,
            payload = payload
        )
    }

}

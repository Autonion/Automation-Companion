package com.autonion.automationcompanion.features.cross_device_automation

import android.content.Context
import android.util.Log
import com.autonion.automationcompanion.features.automation_debugger.DebugLogger
import com.autonion.automationcompanion.features.automation_debugger.data.LogCategory
import com.autonion.automationcompanion.features.flow_automation.data.DesktopFlowManager
import kotlinx.coroutines.launch
import com.autonion.automationcompanion.features.cross_device_automation.actions.ActionExecutor
import com.autonion.automationcompanion.features.cross_device_automation.data.InMemoryDeviceRepository
import com.autonion.automationcompanion.features.cross_device_automation.data.InMemoryRuleRepository
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventEnricher
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventPipeline
import com.autonion.automationcompanion.features.cross_device_automation.host_management.HostManager
import com.autonion.automationcompanion.features.cross_device_automation.networking.NetworkingManager
import com.autonion.automationcompanion.features.cross_device_automation.rules.RuleEngine
import com.autonion.automationcompanion.features.cross_device_automation.tagging.TaggingSystem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleCondition
import kotlinx.coroutines.flow.first

class CrossDeviceAutomationManager(private val context: Context) : NetworkingManager.NetworkingListener {
    
    // Repositories
    val deviceRepository = InMemoryDeviceRepository()
    val ruleRepository = InMemoryRuleRepository()
    val deviceAuthManager = com.autonion.automationcompanion.features.cross_device_automation.data.DeviceAuthManager(context)

    // Event Pipeline Components
    private val enricher = EventEnricher()
    private val taggingSystem = TaggingSystem()
    
    lateinit var networkingManager: NetworkingManager
    private lateinit var actionExecutor: ActionExecutor
    private lateinit var ruleEngine: RuleEngine
    private lateinit var eventPipeline: EventPipeline
    private lateinit var hostManager: HostManager
    private lateinit var clipboardMonitor: com.autonion.automationcompanion.features.cross_device_automation.event_source.ClipboardMonitor
    @Volatile private var isStarted = false

    // Desktop Flow Manager — lazy init after networkingManager is available
    val desktopFlowManager: DesktopFlowManager by lazy {
        DesktopFlowManager(context, this)
    }

    // Background Execution Locks
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    // Preferences
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val PREF_CLIPBOARD_SYNC_ENABLED = "clipboard_sync_enabled"

    // Reactive StateFlow so the ViewModel updates when desktop pushes state changes
    private val _clipboardSyncEnabled = MutableStateFlow(false)
    val clipboardSyncStateFlow: StateFlow<Boolean> = _clipboardSyncEnabled.asStateFlow()

    // Version compatibility warning — non-null when desktop requires a newer companion
    private val _compatibilityWarning = MutableStateFlow<String?>(null)
    val compatibilityWarning: StateFlow<String?> = _compatibilityWarning.asStateFlow()

    // Active Pairing State
    private val _activePairingDevice = MutableStateFlow<com.autonion.automationcompanion.features.cross_device_automation.domain.Device?>(null)
    val activePairingDevice: StateFlow<com.autonion.automationcompanion.features.cross_device_automation.domain.Device?> = _activePairingDevice.asStateFlow()

    private val _pairingError = MutableStateFlow<String?>(null)
    val pairingError: StateFlow<String?> = _pairingError.asStateFlow()

    init {
        // One-time migration: reset clipboard sync for users who had it
        // implicitly enabled under the old default=true behavior.
        val MIGRATION_KEY = "clipboard_sync_default_migrated_v1"
        if (!prefs.getBoolean(MIGRATION_KEY, false)) {
            prefs.edit()
                .putBoolean("clipboard_sync_enabled", false)
                .putBoolean(MIGRATION_KEY, true)
                .apply()
        }
        // Seed reactive StateFlow with persisted value
        _clipboardSyncEnabled.value = prefs.getBoolean(PREF_CLIPBOARD_SYNC_ENABLED, false)
    }

    fun initialize() {
        // ... (Existing initialization logic) ...
        
        // 3. Components
        val eventReceiverProxy = object : com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventReceiver {
            override suspend fun onEventReceived(event: com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent) {
                // Route through Manager's handler to catch specific logic (like Clipboard Sync)
                onExternalEvent(event)
            }
        }
        
        networkingManager = NetworkingManager(context, deviceRepository, eventReceiverProxy, deviceAuthManager)
        networkingManager.listener = this
        actionExecutor = ActionExecutor(context, networkingManager)
        
        ruleEngine = RuleEngine(context, ruleRepository, actionExecutor) 
        
        eventPipeline = EventPipeline(context, enricher, taggingSystem) { event ->
            if (::networkingManager.isInitialized) {
                networkingManager.broadcast(event)
            }
        }
        
        hostManager = HostManager(context, deviceRepository,
            onNetworkReady = { networkingManager.retrySelectedConnections() },
            onDeviceResolved = { networkingManager.retrySelectedConnections(it) })
        
        val stateEvaluator = com.autonion.automationcompanion.features.cross_device_automation.state.StateEvaluator()

        clipboardMonitor = com.autonion.automationcompanion.features.cross_device_automation.event_source.ClipboardMonitor(context, eventPipeline)
        com.autonion.automationcompanion.AccessibilityRouter.register(clipboardMonitor)
    }

    fun isFeatureEnabled(): Boolean {
        return prefs.getBoolean(PREF_FEATURE_ENABLED, false) // Default false
    }

    fun setFeatureEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_FEATURE_ENABLED, enabled).apply()
        if (enabled) {
            start()
        } else {
            stop()
        }
    }

    fun isClipboardSyncEnabled(): Boolean {
        return prefs.getBoolean(PREF_CLIPBOARD_SYNC_ENABLED, false)
    }

    fun setClipboardSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CLIPBOARD_SYNC_ENABLED, enabled).apply()
        _clipboardSyncEnabled.value = enabled

        // Send one-shot command to desktop (no polling)
        if (::networkingManager.isInitialized && isStarted) {
            val command = mapOf(
                "type" to "clipboard.set_sync_enabled",
                "payload" to mapOf("enabled" to enabled)
            )
            networkingManager.broadcast(command)
            Log.d(TAG, "Sent clipboard sync ${if (enabled) "enabled" else "disabled"} to desktop")
        }
    }

    @Synchronized fun start() {
        if (isStarted) {
            acquireLocksIfNeeded()
            return
        }
        if (!isFeatureEnabled()) {
            Log.d(TAG, "Feature disabled by user. Not starting.")
            DebugLogger.info(
                context, LogCategory.CROSS_DEVICE_SYNC,
                "Cross-device manager not started",
                "Feature disabled by user.",
                TAG
            )
            return
        }

        isStarted = true
        Log.i(TAG, "CrossDeviceAutomationManager started")
        DebugLogger.info(
            context, LogCategory.CROSS_DEVICE_SYNC,
            "Cross-device manager started",
            "Initializing networking, event pipeline, and rule engine",
            TAG
        )
        acquireLocksIfNeeded()
        hostManager.startDiscovery()
        networkingManager.start()
    }

    @Synchronized fun stop() {
        if (!isStarted) return
        isStarted = false
        Log.i(TAG, "CrossDeviceAutomationManager stopped")
        DebugLogger.info(
            context, LogCategory.CROSS_DEVICE_SYNC,
            "Cross-device manager stopped",
            "Shutting down networking and event pipeline",
            TAG
        )
        hostManager.stopDiscovery()
        networkingManager.stop()
        releaseLocks()
        // Mark devices offline while preserving selection and pairing for reconnection.
        scope.launch {
            deviceRepository.markAllDevicesOffline()
        }
        _compatibilityWarning.value = null
        _activePairingDevice.value = null
        _pairingError.value = null
    }

    // Preserve the previous lifetime of background locks. Foreground-only
    // Agent users do not need the phone held awake after they leave the app.
    private fun acquireLocksIfNeeded() {
        if (!com.autonion.automationcompanion.AccessibilityRouter.isServiceConnected() ||
            wakeLock?.isHeld == true || wifiLock?.isHeld == true) return
        try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wakeLock = powerManager.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AutomationCompanion::CrossDeviceWakeLock")
            wakeLock?.acquire() // No timeout — released explicitly in releaseLocks()/stop()

            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            wifiLock = wifiManager.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "AutomationCompanion::CrossDeviceWifiLock")
            wifiLock?.acquire()
            
            Log.d(TAG, "Acquired WakeLock and WifiLock")
            DebugLogger.info(
                context, LogCategory.CROSS_DEVICE_SYNC,
                "Acquired background execution locks",
                "WakeLock and WifiLock obtained to ensure continuous operation.",
                TAG
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to acquire locks", e)
            DebugLogger.error(
                context, LogCategory.CROSS_DEVICE_SYNC,
                "Failed to acquire background execution locks",
                "Error: ${e.message}",
                TAG
            )
        }
    }

    @Synchronized fun onAccessibilityDisconnected() {
        releaseLocks()
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            if (wifiLock?.isHeld == true) wifiLock?.release()
            Log.d(TAG, "Released WakeLock and WifiLock")
            DebugLogger.info(
                context, LogCategory.CROSS_DEVICE_SYNC,
                "Released background execution locks",
                "WakeLock and WifiLock released.",
                TAG
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to release locks", e)
            DebugLogger.error(
                context, LogCategory.CROSS_DEVICE_SYNC,
                "Failed to release background execution locks",
                "Error: ${e.message}",
                TAG
            )
        }
    }

    // Called by AutomationService (Accessibility Service) which has permission to read clipboard in background
    fun injectClipboardEvent(text: String) {
        if (!isStarted || !isClipboardSyncEnabled()) return
        // No-op for now, waiting for implementation
    }

    // --- Rule Sync Logic ---

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())

    fun syncRulesToDesktop(deviceId: String? = null) {
        // Launch in IO scope to avoid blocking main thread
        scope.launch {
            val allRules = ruleRepository.getAllRules().first()
            val desktopRules = allRules.filter { it.trigger.eventType == "browser.navigation" }
            
            val payloadRules = desktopRules.mapNotNull { rule ->
                // Map the first condition to the criteria
                val condition = rule.conditions.firstOrNull() as? com.autonion.automationcompanion.features.cross_device_automation.domain.RuleCondition.PayloadContains
                if (condition != null) {
                    val criteriaType = if (condition.key == "url") "url_contains" else "category"
                    mapOf(
                        "id" to rule.id,
                        "criteria" to mapOf(
                            "type" to criteriaType,
                            "value" to condition.value
                        )
                    )
                } else null
            }

            run {
                val command = mapOf(
                    "type" to "register_triggers",
                    "payload" to mapOf("rules" to payloadRules)
                )
                
                Log.i(TAG, "Synchronizing ${payloadRules.size} rules to desktop")
                DebugLogger.info(
                    context, LogCategory.CROSS_DEVICE_SYNC,
                    "Syncing ${payloadRules.size} rules to desktop",
                    "Rule synchronization triggered",
                    TAG
                )
                if (deviceId == null) networkingManager.broadcast(command)
                else networkingManager.sendCommand(deviceId, command)
            }
        }
    }

    fun stopRemoteAutomation(transactionId: String? = null) {
        val command = mutableMapOf<String, Any>("type" to "kill_switch")
        if (!transactionId.isNullOrEmpty()) {
            command["transactionId"] = transactionId
        }
        networkingManager.broadcast(command)
        Log.i(TAG, "Sent kill_switch to remote devices (txn=$transactionId)")
    }

    // --- Networking Events ---

    override fun onDeviceConnected(device: com.autonion.automationcompanion.features.cross_device_automation.domain.Device) {
        Log.d("CrossDeviceManager", "Device connected: ${device.name}")
        syncRulesToDesktop(device.id)
        desktopFlowManager.requestFlowList(device.id)
        // Push clipboard sync state to desktop on connect (one-shot, no polling)
        if (!device.isServiceOnly) syncClipboardStateToDesktop(device.id)
    }

    override fun onDeviceDisconnected(deviceId: String) {
        Log.d("CrossDeviceManager", "Device disconnected: $deviceId")
        _compatibilityWarning.value = null // Clear stale warnings
        desktopFlowManager.onDeviceDisconnected(deviceId)
    }

    override fun onAgentVersionReceived(deviceId: String, agentVersion: String?, minCompanionVersion: String?) {
        Log.d(TAG, "Desktop agent v$agentVersion (requires companion >= $minCompanionVersion)")

        // Old desktop that doesn't send version at all → definitely outdated
        if (agentVersion == null) {
            _compatibilityWarning.value =
                "Connected Desktop Agent is outdated and missing features like Flows. " +
                "Please update to v$MIN_REQUIRED_AGENT_VERSION+ for full compatibility."
            Log.w(TAG, _compatibilityWarning.value!!)
            return
        }

        // New desktop, check if OUR version meets their minimum
        if (minCompanionVersion != null) {
            val ourVersion = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
            } catch (_: Exception) { "0.0.0" }

            if (compareVersions(ourVersion, minCompanionVersion) < 0) {
                _compatibilityWarning.value =
                    "Desktop Agent v$agentVersion requires Companion v$minCompanionVersion+. " +
                    "You have v$ourVersion. Please update for full compatibility."
                Log.w(TAG, _compatibilityWarning.value!!)
            } else {
                _compatibilityWarning.value = null
            }
        } else {
            _compatibilityWarning.value = null
        }
    }

    override fun onPairingRequired(deviceId: String, deviceName: String) {
        Log.d(TAG, "Pairing required for device: $deviceName ($deviceId)")
        scope.launch {
            val device = deviceRepository.getDeviceById(deviceId)
            _activePairingDevice.value = device
            _pairingError.value = null
        }
    }

    override fun onPairingSuccess(deviceId: String) {
        Log.d(TAG, "Pairing succeeded for device: $deviceId")
        if (_activePairingDevice.value?.id == deviceId) {
            _activePairingDevice.value = null
            _pairingError.value = null
        }
    }

    override fun onPairingFailed(deviceId: String, error: String) {
        Log.w(TAG, "Pairing failed for device $deviceId: $error")
        _pairingError.value = error
    }

    fun submitPairingPin(deviceId: String, pin: String) {
        if (::networkingManager.isInitialized) {
            _pairingError.value = null
            val shown = _activePairingDevice.value?.takeIf { it.id == deviceId } ?: return
            networkingManager.submitPairingPin(deviceId, pin, shown.tlsFingerprint)
        }
    }

    fun dismissPairing() {
        val deviceId = _activePairingDevice.value?.id
        if (deviceId != null) scope.launch {
            deviceRepository.mutateDevice(deviceId) { it.copy(isSelected = false) }
            networkingManager.disconnectDevice(deviceId)
        }
        _activePairingDevice.value = null
        _pairingError.value = null
    }

    fun unpairDevice(deviceId: String) {
        scope.launch {
            // 1. Send unpair command to desktop over active connection
            if (::networkingManager.isInitialized) {
                networkingManager.sendCommand(
                    deviceId,
                    mapOf("type" to "unpair_device")
                )
            }

            // 2. Query latest device record from repository
            val device = deviceRepository.getDeviceById(deviceId)
            if (device != null) {
                // 3. Revoke this agent's credential while retaining its stable identity.
                if (device.agentId != null) {
                    deviceAuthManager.unpairAgent(device.agentId)
                }

                // unpairAgent rotates only this peer's credential, preserving other pairings.

                // 5. Cleanly disconnect socket
                if (::networkingManager.isInitialized) {
                    networkingManager.disconnectDevice(deviceId)
                }

                // 6. Update repository with reset pairing state
                deviceRepository.mutateDevice(deviceId) {
                    it.copy(
                        isPaired = false,
                        isSelected = false,
                        isPairingRequired = true
                    )
                }
            }
        }
    }

    override fun onMessageReceived(deviceId: String, message: String) {
        try {
            val json = org.json.JSONObject(message)
            val type = json.optString("type")
            
            if (type == "rule_triggered") {
                val payload = json.optJSONObject("payload")
                val ruleId = payload?.optString("rule_id")
                if (ruleId != null) {
                    Log.d("CrossDeviceManager", "Received remote trigger for rule: $ruleId")
                    executeRuleById(ruleId)
                }
                return
            }

            // ── Flow System messages from Desktop ──
            if (type == "flow_list_response" || type == "flow_trigger_response") {
                desktopFlowManager.handleIncomingMessage(message, deviceId)
                return
            }

            // ── Clipboard sync state pushed from Desktop ──
            if (type == "clipboard.sync_state_changed") {
                val payload = json.optJSONObject("payload")
                val enabled = payload?.optBoolean("enabled", true) ?: true
                // Update local preference and reactive state without echoing back
                prefs.edit().putBoolean(PREF_CLIPBOARD_SYNC_ENABLED, enabled).apply()
                _clipboardSyncEnabled.value = enabled
                Log.d(TAG, "Clipboard sync state updated from desktop: $enabled")
                return
            }
        } catch (e: Exception) {
            Log.e("CrossDeviceManager", "Error parsing message", e)
        }
    }

    private fun executeRuleById(ruleId: String) {
         scope.launch {
             val rule = ruleRepository.getAllRules().first().find { it.id == ruleId }
             if (rule != null) {
                 Log.i("CrossDeviceManager", "Executing remote-triggered rule: ${rule.name}")
                 rule.actions.forEach { action ->
                     actionExecutor.execute(action)
                 }
             } else {
                 Log.w("CrossDeviceManager", "Rule not found for ID: $ruleId")
             }
         }
    }
    fun syncClipboard(context: Context? = null) {
        if (::clipboardMonitor.isInitialized && isFeatureEnabled() && isClipboardSyncEnabled()) {
            clipboardMonitor.checkNow(context)
        }
    }

    /// Push clipboard sync preference to desktop on connect (one-shot, no polling).
    private fun syncClipboardStateToDesktop(deviceId: String) {
        if (!::networkingManager.isInitialized || !isStarted) return
        val command = mapOf(
            "type" to "clipboard.set_sync_enabled",
            "payload" to mapOf("enabled" to isClipboardSyncEnabled())
        )
        networkingManager.sendCommand(deviceId, command)
        Log.d(TAG, "Pushed clipboard sync state to desktop on connect: ${isClipboardSyncEnabled()}")
    }

    fun onExternalEvent(event: com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent) {
        if (!isStarted || !::eventPipeline.isInitialized) return
        
        // Incoming Clipboard Logic (Desktop -> Android)
        if (event.type == "clipboard.text_copied" && 
            isClipboardSyncEnabled() && 
            event.sourceDeviceId != "local") {
            
            val text = event.payload["text"]
            if (!text.isNullOrEmpty()) {
                Log.d("CrossDeviceManager", "Received Remote Clipboard Event: $text")
                // Execute on Main Thread as ClipboardManager requires it (sometimes) or just to be safe
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                    actionExecutor.execute(
                        com.autonion.automationcompanion.features.cross_device_automation.domain.RuleAction(
                            type = "set_clipboard",
                            parameters = mapOf("text" to text),
                            targetDeviceId = "local"
                        )
                    )
                }
                return // Stop processing to avoid loops or redundant rule checks
            }
        }

        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
             eventPipeline.onEventReceived(event)
        }
    }
    
    companion object {
        private const val TAG = "CrossDeviceManager"
        /** Minimum Autonion Agent version required for full feature compatibility. */
        private const val MIN_REQUIRED_AGENT_VERSION = "2.1.0"
        @Volatile
        private var instance: CrossDeviceAutomationManager? = null

        private const val PREFS_NAME = "cross_device_prefs"
        private const val PREF_FEATURE_ENABLED = "feature_enabled"

        internal suspend fun wifiNameEvents(): Set<String> {
            val manager = instance?.takeIf { it.isStarted } ?: return emptySet()
            return manager.ruleRepository.getAllRules().first().filter { rule ->
                rule.isEnabled && rule.trigger.eventType.startsWith("system.wifi.") &&
                    rule.conditions.any { it is RuleCondition.PayloadContains && it.key == "ssid" }
            }.mapTo(mutableSetOf()) { it.trigger.eventType }
        }

        fun restoreIfEnabled(context: Context) {
            if (context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(PREF_FEATURE_ENABLED, false)) {
                getInstance(context).start()
            }
        }

        fun getInstance(context: Context): CrossDeviceAutomationManager {
            return instance ?: synchronized(this) {
                instance ?: CrossDeviceAutomationManager(context.applicationContext).also {
                    it.initialize()
                    instance = it
                }
            }
        }

        /** Compare two semver strings (e.g. "1.1.0" vs "1.0.9"). Returns -1, 0, or 1. */
        fun compareVersions(a: String, b: String): Int {
            val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
            val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until 3) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va < vb) return -1
                if (va > vb) return 1
            }
            return 0
        }
    }
}

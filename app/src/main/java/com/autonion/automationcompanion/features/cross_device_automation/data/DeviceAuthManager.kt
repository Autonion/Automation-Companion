package com.autonion.automationcompanion.features.cross_device_automation.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom
import java.util.UUID
import com.autonion.automationcompanion.features.cross_device_automation.networking.AgentTransport
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceStatus
import com.autonion.automationcompanion.features.cross_device_automation.domain.ConnectionState
import com.autonion.automationcompanion.features.cross_device_automation.domain.DeviceRole

/**
 * Generates and securely persists this companion device's identity (UUID & secret token)
 * and tracks trusted paired desktop agents.
 */
class DeviceAuthManager(private val context: Context) {

    companion object {
        private const val TAG = "DeviceAuthManager"
        private const val PREFS_FILE = "autonion_secure_auth_prefs"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_SECRET = "device_secret"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_PAIRED_AGENTS = "paired_agent_ids"
    }

    // Do not use the legacy preference fallback for signed-in Agent credentials.
    private val secureAgents by lazy {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context, "agent_tls_v1", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    fun trustedPin(agent: String): String? = runCatching { secureAgents.getString("pin_$agent", null) }.getOrNull()

    fun trustedSecret(agent: String, pin: String): String? = runCatching {
        if (isAgentPaired(agent) && trustedPin(agent) == pin) secureAgents.getString("key_$agent", null) else null
    }.getOrNull()

    // Only the authenticated primary Agent can vouch for the sign-in helper.
    @Synchronized
    internal fun bindHelper(agent: String, primary: String, pin: String): Boolean = runCatching {
        val key = trustedSecret(agent, primary)
        if (key.isNullOrBlank() || primary == pin || !AgentTransport.valid(pin)) return false
        // Upgrade a previously paired desktop on its first authenticated reconnect.
        val token = secureAgents.getString("helper_key_$agent", null)
            ?: prefs.getString("agent_secret_$agent", null) ?: return false
        if (token.isBlank() || token == key) return false
        if (helperTrust(agent)?.first == pin) return true
        val saved = secureAgents.edit().putString("helper_pin_$agent", pin)
            .putString("helper_key_$agent", token).commit()
        if (saved) prefs.edit().remove("agent_secret_$agent").apply()
        saved
    }.getOrDefault(false)

    @Synchronized
    internal fun helperTrust(agent: String): Pair<String, String>? = runCatching {
        if (!isAgentPaired(agent) || trustedPin(agent) == null) return null
        val pin = secureAgents.getString("helper_pin_$agent", null) ?: return null
        val token = secureAgents.getString("helper_key_$agent", null) ?: return null
        pin to token
    }.getOrNull()

    @Synchronized
    fun saveTrust(agent: String, pin: String, secret: String): Boolean = runCatching {
        secureAgents.edit().remove("helper_pin_$agent").remove("helper_key_$agent")
            .putString("pin_$agent", pin).putString("key_$agent", secret).commit()
    }.getOrDefault(false)

    private val prefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                context,
                PREFS_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize EncryptedSharedPreferences, falling back to standard prefs", e)
            context.getSharedPreferences(PREFS_FILE + "_fallback", Context.MODE_PRIVATE)
        }
    }

    val deviceId: String
        get() {
            var id = prefs.getString(KEY_DEVICE_ID, null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            }
            return id
        }

    val deviceSecret: String
        get() {
            var secret = prefs.getString(KEY_DEVICE_SECRET, null)
            if (secret == null) {
                val randomBytes = ByteArray(32)
                SecureRandom().nextBytes(randomBytes)
                secret = Base64.encodeToString(randomBytes, Base64.NO_WRAP)
                prefs.edit().putString(KEY_DEVICE_SECRET, secret).apply()
            }
            return secret
        }

    fun rotateSecret(): String {
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        val newSecret = Base64.encodeToString(randomBytes, Base64.NO_WRAP)
        prefs.edit().putString(KEY_DEVICE_SECRET, newSecret).apply()
        Log.i(TAG, "Rotated companion device secret")
        return newSecret
    }

    val deviceName: String
        get() {
            val customName = prefs.getString(KEY_DEVICE_NAME, null)
            if (!customName.isNullOrBlank()) return customName

            val manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
            val model = Build.MODEL
            return if (model.startsWith(manufacturer, ignoreCase = true)) {
                model
            } else {
                "$manufacturer $model"
            }
        }

    fun isAgentPaired(agentId: String): Boolean {
        if (agentId.isBlank()) return false
        val paired = prefs.getStringSet(KEY_PAIRED_AGENTS, emptySet()) ?: emptySet()
        return paired.contains(agentId)
    }

    /** Remember only trusted endpoints; every restored connection must authenticate again. */
    @Synchronized
    fun rememberDevice(device: Device) {
        val agentId = device.agentId ?: return
        if (!isAgentPaired(agentId) || device.ipAddress.isBlank() || device.port !in 1..65535) return
        val key = "agent_endpoint_$agentId"
        // Explicit keys keep the on-disk format stable across optimized app builds.
        val json = Gson().toJson(mapOf("id" to device.id, "agentId" to agentId,
            "name" to device.name, "ip" to device.ipAddress, "port" to device.port,
            "selected" to device.isSelected, "serviceOnly" to device.isServiceOnly,
            "manual" to device.manualAddress, "role" to device.role.name))
        // Called by the IO repository collector. Persist a route change before Android
        // can stop the process on a Nearby devices permission change.
        if (prefs.getString(key, null) != json && !prefs.edit().putString(key, json).commit()) {
            Log.w(TAG, "Could not save paired desktop address")
        }
    }

    @Synchronized
    fun rememberedDevices(): List<Device> =
        (prefs.getStringSet(KEY_PAIRED_AGENTS, emptySet()) ?: emptySet()).mapNotNull { agentId ->
            runCatching {
                val json = prefs.getString("agent_endpoint_$agentId", null) ?: return@mapNotNull null
                val data = Gson().fromJson(json, JsonObject::class.java)
                Device(id = data.get("id").asString, agentId = data.get("agentId").asString,
                    name = data.get("name").asString, ipAddress = data.get("ip").asString,
                    port = data.get("port").asInt, isSelected = data.get("selected").asBoolean,
                    isServiceOnly = data.get("serviceOnly").asBoolean,
                    manualAddress = data.get("manual")?.asBoolean == true,
                    tlsFingerprint = if (data.get("serviceOnly").asBoolean) null else trustedPin(agentId),
                    role = DeviceRole.valueOf(data.get("role").asString)).takeIf {
                    it.agentId == agentId && it.ipAddress.isNotBlank() && it.port in 1..65535
                }?.copy(status = DeviceStatus.OFFLINE, connectionState = ConnectionState.DISCONNECTED,
                    isPaired = true, isPairingRequired = false)
            }.getOrNull()
        }

    @Synchronized
    fun markAgentPaired(agentId: String, secret: String = secretForAgent(agentId)) {
        if (agentId.isBlank()) return
        val current = prefs.getStringSet(KEY_PAIRED_AGENTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.add(agentId)
        prefs.edit().putStringSet(KEY_PAIRED_AGENTS, current)
            .putString("agent_secret_$agentId", secret).apply()
        Log.d(TAG, "Marked agent as paired: $agentId")
    }

    /** Existing pairings retain their legacy token; new pairings get independent credentials. */
    @Synchronized
    fun secretForAgent(agentId: String?): String {
        if (agentId.isNullOrBlank()) return deviceSecret
        val key = "agent_secret_$agentId"
        helperTrust(agentId)?.let { return it.second }
        prefs.getString(key, null)?.let { return it }
        val secret = if (isAgentPaired(agentId)) deviceSecret else newSecret()
        prefs.edit().putString(key, secret).apply()
        return secret
    }

    internal fun newSecret(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    @Synchronized
    fun unpairAgent(agentId: String) {
        if (agentId.isBlank()) return
        val current = prefs.getStringSet(KEY_PAIRED_AGENTS, emptySet())?.toMutableSet() ?: mutableSetOf()
        current.remove(agentId)
        runCatching { secureAgents.edit().remove("pin_$agentId").remove("key_$agentId")
            .remove("helper_pin_$agentId").remove("helper_key_$agentId").commit() }
        prefs.edit().putStringSet(KEY_PAIRED_AGENTS, current)
            .remove("agent_endpoint_$agentId")
            .putString("agent_secret_$agentId", newSecret()).commit()
        Log.d(TAG, "Removed paired agent: $agentId")
    }
}

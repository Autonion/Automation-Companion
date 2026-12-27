package com.autonion.automationcompanion.features.semantic_automation.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Provides encrypted SharedPreferences for storing sensitive data like API keys.
 *
 * Uses Android's EncryptedSharedPreferences backed by the Android Keystore,
 * ensuring API keys are encrypted at rest with AES-256 GCM.
 */
object SecurePrefsHelper {

    private const val TAG = "SecurePrefs"
    private const val PREFS_FILE = "cloud_api_secure_prefs"

    // ── Keys ──
    const val KEY_API_KEY = "cloud_api_key"
    const val KEY_BASE_URL = "cloud_api_base_url"
    const val KEY_MODEL_NAME = "cloud_api_model"
    const val KEY_PROVIDER_ID = "cloud_api_provider_id"

    @Volatile
    private var instance: SharedPreferences? = null

    /** Opening the keystore can fail while the device is locked. Never write a plaintext fallback. */
    fun getSecurePrefs(context: Context): SharedPreferences = instance ?: synchronized(this) {
        instance ?: openEncrypted(context.applicationContext).also { instance = it }
    }

    private fun openEncrypted(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val encrypted = EncryptedSharedPreferences.create(
            context, PREFS_FILE, masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        migrateLegacyEntries(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE), encrypted)
        return encrypted
    }

    // Older builds wrote unencrypted entries to this same file on a keystore error.
    // Copy only known keys, never clear the keysets or overwrite an existing encrypted value.
    internal fun migrateLegacyEntries(raw: SharedPreferences, encrypted: SharedPreferences) {
        val keys = listOf(KEY_API_KEY, KEY_BASE_URL, KEY_MODEL_NAME, KEY_PROVIDER_ID)
        val legacy = keys.filter(raw::contains)
        if (legacy.isEmpty()) return
        // A stale plaintext host must never be paired with an encrypted key, or vice versa.
        if (keys.none(encrypted::contains)) {
            val writer = encrypted.edit()
            for (key in legacy) writer.putString(key, raw.getString(key, null))
            check(writer.commit())
        }
        val cleanup = raw.edit()
        legacy.forEach { cleanup.remove(it) }
        check(cleanup.commit())
    }

    private inline fun <T> withStorage(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "Encrypted storage unavailable (${e.javaClass.simpleName})")
        fallback
    }

    fun available(context: Context) = withStorage(false) {
        getSecurePrefs(context)
        true
    }

    private fun read(context: Context, key: String, default: String = "") = withStorage(default) {
        getSecurePrefs(context).getString(key, default) ?: default
    }

    fun getApiKey(context: Context) = read(context, KEY_API_KEY)
    fun getBaseUrl(context: Context) = read(context, KEY_BASE_URL)
    fun getModelName(context: Context) = read(context, KEY_MODEL_NAME)
    fun getProviderId(context: Context) = read(context, KEY_PROVIDER_ID, "custom")

    // Keep a request's key and destination together even if another screen saves settings.
    internal class Configuration(val baseUrl: String, val apiKey: String, val modelName: String)

    @Synchronized
    internal fun configuration(context: Context) = withStorage(Configuration("", "", "")) {
        val prefs = getSecurePrefs(context)
        Configuration(
            prefs.getString(KEY_BASE_URL, null).orEmpty(),
            prefs.getString(KEY_API_KEY, null).orEmpty(),
            prefs.getString(KEY_MODEL_NAME, null).orEmpty()
        )
    }

    @Synchronized
    fun saveConfiguration(context: Context, provider: String, url: String, model: String, key: String) =
        withStorage(false) {
            getSecurePrefs(context).edit()
                .putString(KEY_PROVIDER_ID, provider)
                .putString(KEY_BASE_URL, url)
                .putString(KEY_MODEL_NAME, model)
                .putString(KEY_API_KEY, key)
                .commit()
        }

    @Synchronized
    fun clearAll(context: Context) = withStorage(false) {
        getSecurePrefs(context).edit().clear().commit()
    }
}

package com.autonion.automationcompanion.core.tutorials

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.WorkerThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class TutorialRepository(
    private val defaults: () -> String,
    private val readCache: () -> Cache,
    private val saveCache: (Cache) -> Unit,
    private val online: () -> Boolean,
    private val fetch: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis
) {
    internal data class Cache(val data: String?, val lastCheck: Long)
    private val current = MutableStateFlow(TutorialCatalog.empty)
    val catalog = current.asStateFlow()
    private var lastCheck: Long? = null

    // Multiple activities can resume together on a foldable. Publish local data before
    // fetching and keep the time of failed requests so reopening never causes a retry loop.
    @WorkerThread
    @Synchronized
    fun refresh() {
        if (lastCheck == null) {
            val bundled = try {
                TutorialCatalog.empty.tryUpdate(defaults())
            } catch (_: IOException) {
                null
            } ?: TutorialCatalog.empty
            val cached = readCache()
            val restored = cached.data?.let { bundled.tryUpdate(it) }
            current.value = restored ?: bundled
            lastCheck = if (restored != null) cached.lastCheck else 0L
        }
        val now = clock()
        val previous = lastCheck ?: 0L
        if (previous > 0 && now - previous in 0 until DAY_MS) return
        val body = try {
            if (!online()) return
            fetch()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        lastCheck = now
        body?.let { current.value.tryUpdate(it) }?.let { current.value = it }
        saveCache(Cache(current.value.encode(), now))
    }

    private fun TutorialCatalog.tryUpdate(source: String) = try {
        updated(source)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val FILE = "tutorials-v1.json"
        private const val MAX_BYTES = 32L * 1024
        private val request = Request.Builder()
            .url("https://autonion.github.io/autonion-config/" + FILE)
            .build()
        private val client by lazy {
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(6, TimeUnit.SECONDS)
                .build()
        }

        fun create(app: Context): TutorialRepository {
            val prefs by lazy { app.getSharedPreferences("tutorials-v1", Context.MODE_PRIVATE) }
            return TutorialRepository(
                defaults = { app.assets.open(FILE).bufferedReader().use { it.readText() } },
                readCache = { Cache(prefs.getString("catalog", null), prefs.getLong("checked", 0L)) },
                saveCache = {
                    prefs.edit().putString("catalog", it.data).putLong("checked", it.lastCheck).apply()
                },
                online = {
                    val network = app.getSystemService(ConnectivityManager::class.java)
                    network.getNetworkCapabilities(network.activeNetwork)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                },
                fetch = { download() }
            )
        }

        internal fun download(http: OkHttpClient = client): String? =
            http.newCall(request).execute().use { response ->
                val body = response.body
                val type = body.contentType()
                if (response.code != 200 || type?.type != "application" || type.subtype != "json" ||
                    body.contentLength() > MAX_BYTES || body.source().request(MAX_BYTES + 1)) return null
                body.string()
            }
    }
}

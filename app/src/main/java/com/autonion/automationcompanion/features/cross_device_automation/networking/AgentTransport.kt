package com.autonion.automationcompanion.features.cross_device_automation.networking

import com.autonion.automationcompanion.features.cross_device_automation.domain.Device
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** A DNS-SD fingerprint is a candidate only. Never send credentials until the user has verified
 * its comparison code or the entire fingerprint matches the encrypted record for this Agent. */
internal object AgentTransport {
    private val pinFormat = Regex("[0-9a-f]{64}")
    fun valid(pin: String?) = pin != null && pinFormat.matches(pin)
    fun host(pin: String) = "${pin.take(48)}.autonion.invalid"
    fun code(pin: String) = pin.take(20).uppercase().chunked(4).joinToString(" ")

    fun client(device: Device): OkHttpClient {
        val pin = requireNotNull(device.tlsFingerprint)
        require(valid(pin))
        val hostname = host(pin)
        val address = device.ipAddress.split('.').map { it.toInt().also { octet -> require(octet in 0..255) }.toByte() }
        require(address.size == 4)
        val ip = InetAddress.getByAddress(address.toByteArray())
        val expected = pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("Client certificates are not accepted")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val leaf = chain.firstOrNull() ?: throw CertificateException("Missing Agent certificate")
                leaf.checkValidity()
                if (!MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(leaf.encoded))) {
                    throw CertificateException("Agent certificate changed")
                }
            }
        }
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        // Use OkHttp's regular hostname verification against the Agent certificate's SAN.
        // A per-client DNS mapping prevents DHCP changes from changing the saved destination.
        return OkHttpClient.Builder()
            .apply { device.discoveredNetwork?.let { socketFactory(it.socketFactory) } }
            .sslSocketFactory(tls.socketFactory, trust)
            .dns { if (it == hostname) listOf(ip) else throw UnknownHostException() }
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS).build()
    }

    class Access(val device: Device, private val token: String, private val authorized: () -> Boolean) {
        val host = AgentTransport.host(requireNotNull(device.tlsFingerprint))
        val url = "https://$host:${device.port}/ollama"
        val client = AgentTransport.client(device).newBuilder()
            .readTimeout(300, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val target = request.url
                if (active.value[device.id] !== this || !target.isHttps || target.host != host ||
                    target.port != device.port || target.query != null ||
                    target.encodedPath !in setOf("/ollama/api/tags", "/ollama/api/chat")) {
                    throw IOException("Agent session ended or destination changed")
                }
                // The grant check can race a disconnect or a token rotation.
                if (!authorized() || active.value[device.id] !== this) throw IOException("Agent access unavailable")
                chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
            }.build()
    }
    private val active = MutableStateFlow<Map<String,Access>>(emptyMap())
    val sessions = active.asStateFlow()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun retire(access: Access) {
        // Cancelling a call or closing an idle TLS socket can write to the network.
        // Always close the captured client, even if the same desktop has reconnected.
        cleanup.launch {
            access.client.dispatcher.cancelAll()
            access.client.connectionPool.evictAll()
        }
    }

    @Synchronized fun update(device: Device, token: String?, authorized: () -> Boolean = { device.discoveredNetwork == null }) {
        val old = active.value[device.id]
        val next = active.value - device.id
        active.value = if (token != null && token.matches(Regex("[A-Za-z0-9_-]{43}=")) &&
            !device.isServiceOnly && valid(device.tlsFingerprint)) next + (device.id to Access(device, token, authorized)) else next
        if (old != null) retire(old)
    }

    @Synchronized fun clear() {
        // Revoke every interceptor's access before returning to the switch handler.
        val previous = active.value
        active.value = emptyMap()
        previous.values.forEach(::retire)
    }
}

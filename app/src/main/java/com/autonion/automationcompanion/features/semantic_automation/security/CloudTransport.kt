package com.autonion.automationcompanion.features.semantic_automation.security

import com.autonion.automationcompanion.BuildConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Cloud traffic includes credentials even on model discovery and connection checks. */
internal object CloudTransport : Interceptor {
    const val REQUIRE_HTTPS = "Use an HTTPS cloud endpoint without embedded credentials."

    fun allowed(endpoint: String, debug: Boolean = BuildConfig.DEBUG): Boolean =
        endpoint.toHttpUrlOrNull()?.let { allowed(it, debug) } == true

    private fun allowed(url: HttpUrl, debug: Boolean) =
        url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
            (url.isHttps || (debug && url.host == "127.0.0.1"))

    override fun intercept(chain: Interceptor.Chain): Response {
        if (!allowed(chain.request().url, BuildConfig.DEBUG)) throw IOException(REQUIRE_HTTPS)
        return chain.proceed(chain.request())
    }
}

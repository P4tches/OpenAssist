package dev.openassist.core.provider

import dev.openassist.core.model.ProviderConfig
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

object HttpClientFactory {
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val clients = ConcurrentHashMap<Boolean, OkHttpClient>()

    fun build(config: ProviderConfig): OkHttpClient =
        buildForUrl(config.baseUrl.trim(), config.allowInsecureTls)

    fun buildForUrl(baseUrl: String, allowInsecureTls: Boolean): OkHttpClient {
        val trimmed = baseUrl.trim()
        if (!allowInsecureTls && trimmed.startsWith("http://", ignoreCase = true)) {
            throw ProviderException(
                ErrorKind.INSECURE,
                "Plain HTTP is disabled for this profile. Enable \"Allow insecure connections\" to use $trimmed"
            )
        }
        if (allowInsecureTls && trimmed.startsWith("http://", ignoreCase = true)) {
            // The manifest disables cleartext globally. Permit plain HTTP only
            // for the host this profile/server explicitly opted into.
            trimmed.toHttpUrlOrNull()?.host?.let(CleartextHosts::allow)
        }
        return clients.computeIfAbsent(allowInsecureTls) { insecure -> buildClient(insecure) }
    }

    private fun buildClient(allowInsecureTls: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            // Never follow HTTP redirects for API, MCP, or OAuth requests.
            // OkHttp only strips Authorization/Cookie across origins; custom
            // headers (e.g. Anthropic x-api-key, MCP API-key headers) and
            // 307/308 POST bodies would otherwise be forwarded to the redirect
            // target, leaking credentials or private chat/tool data.
            .followRedirects(false)
            .followSslRedirects(false)
        if (allowInsecureTls) {
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }
}

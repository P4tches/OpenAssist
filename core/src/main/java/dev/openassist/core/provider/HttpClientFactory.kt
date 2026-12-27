package dev.openassist.core.provider

import dev.openassist.core.model.ProviderConfig
import java.security.SecureRandom
import java.security.cert.X509Certificate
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
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            // Prevent an https endpoint from redirecting down to cleartext when
            // insecure connections are not explicitly enabled.
            .followSslRedirects(allowInsecureTls)
        if (allowInsecureTls) {
            // The manifest disables cleartext globally. Permit plain HTTP only
            // for the host this profile/server explicitly opted into.
            if (trimmed.startsWith("http://", ignoreCase = true)) {
                trimmed.toHttpUrlOrNull()?.host?.let(CleartextHosts::allow)
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustAll), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustAll)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }
}

package com.naryzach.skilog.data.backup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.security.MessageDigest
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * NAS boxes commonly use self-signed certificates. Rather than switching certificate checks off,
 * the user can pin ONE specific certificate (by SHA-256 fingerprint) that they've looked at and approved;
 * any other invalid certificate is still rejected.
 */
object PinnedTls {
    fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":") { "%02X".format(it) }

    private fun systemTrustManager(): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    fun apply(builder: OkHttpClient.Builder, pinnedSha256: String) {
        if (pinnedSha256.isBlank()) return
        val system = systemTrustManager()
        val manager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = system.checkClientTrusted(chain, authType)
            override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                try {
                    system.checkServerTrusted(chain, authType)
                } catch (e: CertificateException) {
                    val leaf = chain.firstOrNull()
                    if (leaf == null || !fingerprint(leaf).equals(pinnedSha256, ignoreCase = true)) throw e
                }
            }
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(manager), null) }
        builder.sslSocketFactory(context.socketFactory, manager)
        builder.hostnameVerifier { host, session ->
            OkHostnameVerifier.verify(host, session) ||
                (session.peerCertificates.firstOrNull() as? X509Certificate)?.let { fingerprint(it).equals(pinnedSha256, ignoreCase = true) } == true
        }
    }

    /**
     * Connects to [url] and reports the server's leaf certificate fingerprint so the user can decide whether to trust it.
     * The handshake is refused on purpose as soon as the certificate has been read, so no credentials or data are ever sent
     * and nothing is trusted by looking.
     */
    suspend fun fetchFingerprint(url: String): String = withContext(Dispatchers.IO) {
        val capture = object : X509TrustManager {
            @Volatile var leaf: X509Certificate? = null
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("SkiLog does not send a client certificate")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                leaf = chain.firstOrNull()
                throw CertificateException("Only reading the certificate; nothing is sent")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(capture), null) }
        val client = OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, capture)
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .build()
        try {
            client.newCall(Request.Builder().url(url).head().build()).execute().close()
        } catch (e: IOException) {
            // expected for an HTTPS address: the handshake was refused after the certificate was read; anything else is a real failure
            if (capture.leaf == null) throw e
        }
        capture.leaf?.let { fingerprint(it) }
            ?: throw BackupException("That address isn't using HTTPS, so there is no certificate to trust.")
    }
}

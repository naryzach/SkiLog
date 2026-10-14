package com.naryzach.skilog.data

import com.naryzach.skilog.data.backup.BackupException
import com.naryzach.skilog.data.backup.PinnedTls
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import javax.net.ssl.SSLException

/** A NAS with a self-signed certificate: reading its fingerprint, then trusting that one certificate and nothing else. */
class PinnedTlsTest {
    private lateinit var server: MockWebServer
    private val held = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()

    @Before fun start() {
        server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), false)
        repeat(4) { server.enqueue(MockResponse().setBody("ok")) }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun httpsUrl() = server.url("/").toString()

    @Test fun fingerprintOfASelfSignedServerIsReadWithoutTrustingIt() = runBlocking {
        assertEquals(PinnedTls.fingerprint(held.certificate), PinnedTls.fetchFingerprint(httpsUrl()))
        // nothing was sent: the handshake was refused, so the server saw no request
        assertEquals(0, server.requestCount)
    }

    @Test fun anUnpinnedClientRejectsASelfSignedServer() {
        try {
            OkHttpClient().newCall(Request.Builder().url(httpsUrl()).build()).execute().close()
            fail("a self-signed certificate must not be trusted by default")
        } catch (expected: SSLException) { }
    }

    @Test fun theApprovedCertificateIsTrusted() {
        val builder = OkHttpClient.Builder()
        PinnedTls.apply(builder, PinnedTls.fingerprint(held.certificate))
        builder.build().newCall(Request.Builder().url(httpsUrl()).build()).execute().use { assertTrue(it.isSuccessful) }
    }

    @Test fun anyOtherCertificateIsStillRejected() {
        val builder = OkHttpClient.Builder()
        PinnedTls.apply(builder, "00:11:22:33")
        try {
            builder.build().newCall(Request.Builder().url(httpsUrl()).build()).execute().close()
            fail("a certificate that was not approved must be rejected")
        } catch (expected: SSLException) { }
    }

    @Test fun plainHttpHasNoCertificateToTrust() = runBlocking {
        val plain = MockWebServer().apply { enqueue(MockResponse()); start() }
        try {
            PinnedTls.fetchFingerprint(plain.url("/").toString())
            fail("expected an explanation that there is no HTTPS")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("HTTPS"))
        } finally { plain.shutdown() }
    }
}

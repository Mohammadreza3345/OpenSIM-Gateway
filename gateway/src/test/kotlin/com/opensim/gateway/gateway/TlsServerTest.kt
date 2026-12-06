package com.opensim.gateway.gateway

import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.FileInputStream
import java.net.ServerSocket
import java.net.URL
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.TrustManagerFactory

/**
 * TLS-level tests for the embedded server.
 *
 * The fixture is a throwaway self-signed PKCS#12 bundle created with
 * `keytool` for tests only (`gateway/src/test/resources/tls/test-gateway.p12`,
 * password `test-only-password`). It is not a release key and the app never
 * bundles it: production certificates are supplied by the owner.
 */
class TlsServerTest {

    private val keyStorePath = requireNotNull(
        javaClass.classLoader?.getResource("tls/test-gateway.p12"),
    ).path

    private lateinit var server: EmbeddedGatewayServer
    private var port = 0

    @Before
    fun setUp() {
        port = ServerSocket(0).use { it.localPort }
        server = EmbeddedGatewayServer(
            config = ServerConfig(
                host = "127.0.0.1",
                port = port,
                tls = TlsMaterial(keyStorePath, "test-only-password".toCharArray()),
            ),
            router = Router { throw IllegalStateException("TLS test router is not used") }.apply {
                add(HttpMethod.GET, "/health", emptySet()) {
                    HttpResponse.json(200, kotlinx.serialization.json.buildJsonObject {
                        put("status", "ok")
                    })
                }
            },
            assets = object : WebAssetLoader {
                override fun open(path: String): WebAsset? = null
            },
            apiKeyResolver = { null },
        )
        server.start(5_000, true)
        awaitListening()
    }

    @After
    fun tearDown() {
        runCatching { server.stop() }
    }

    @Test
    fun serverReportsTlsAndFingerprint() {
        assertTrue(server.secure)
        val fingerprint = server.tlsFingerprint
        assertNotNull(fingerprint)
        assertTrue("fingerprint must be a SHA-256 hex string: $fingerprint", fingerprint!!.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
    }

    @Test
    fun httpsRequestSucceedsWithTheConfiguredCertificate() {
        val connection = https("/api/v1/health", trusting = true)
        assertEquals(200, connection.responseCode)
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        assertTrue(body.contains("\"status\":\"ok\""))
    }

    @Test
    fun anUntrustedCertificateIsRejectedByAClientThatDoesNotTrustIt() {
        // The default JVM trust store does not contain the self-signed fixture,
        // so a normal client must fail the handshake — proof that serving TLS
        // does not by itself make the certificate trusted.
        val failure = runCatching {
            val connection = https("/api/v1/health", trusting = false)
            connection.responseCode
        }.exceptionOrNull()
        assertTrue("expected a handshake failure, got $failure", failure is SSLHandshakeException || failure is java.io.IOException)
    }

    @Test
    fun plainHttpClientCannotTalkToTheTlsPort() {
        val response = runCatching {
            java.net.Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 3_000
                socket.getOutputStream().apply {
                    write("GET /api/v1/health HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n".toByteArray())
                    flush()
                }
                val buffer = ByteArray(64)
                val read = runCatching { socket.getInputStream().read(buffer) }.getOrDefault(-1)
                if (read <= 0) "" else String(buffer, 0, read, Charsets.US_ASCII)
            }
        }.getOrDefault("")
        // A cleartext request is answered by the TLS layer (alert/close), never
        // by the router: no HTTP status line may come back.
        assertFalse("cleartext HTTP must not be served on the TLS port: $response", response.startsWith("HTTP/"))
    }

    @Test
    fun lanWithoutTlsIsRejectedUnlessExplicitlyAllowed() {
        assertNotNull(TlsSupport.lanRejectionReason(allowLan = true, tlsReady = false, allowInsecureLan = false))
        assertEquals(null, TlsSupport.lanRejectionReason(allowLan = false, tlsReady = false, allowInsecureLan = false))
        assertEquals(null, TlsSupport.lanRejectionReason(allowLan = true, tlsReady = true, allowInsecureLan = false))
        assertEquals(null, TlsSupport.lanRejectionReason(allowLan = true, tlsReady = false, allowInsecureLan = true))
    }

    @Test
    fun aWrongKeyStorePasswordIsReportedAsAProblemNotASuccess() {
        val info = TlsSupport.describe(TlsMaterial(keyStorePath, "wrong-password".toCharArray()))
        assertTrue(!info.enabled)
        assertNotNull(info.problem)
    }

    private fun https(path: String, trusting: Boolean): HttpsURLConnection {
        val context = if (trusting) trustContext() else SSLContext.getDefault()
        val url = URL("https://127.0.0.1:$port$path")
        return (url.openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = context.socketFactory
            hostnameVerifier = if (trusting) {
                javax.net.ssl.HostnameVerifier { _, _ -> true }
            } else {
                HttpsURLConnection.getDefaultHostnameVerifier()
            }
            connectTimeout = 5_000
            readTimeout = 5_000
            requestMethod = "GET"
        }
    }

    private fun trustContext(): SSLContext {
        val store = KeyStore.getInstance("PKCS12")
        FileInputStream(keyStorePath).use { store.load(it, "test-only-password".toCharArray()) }
        val certificate = store.getCertificate(store.aliases().toList().first()) as X509Certificate
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("gateway-test", certificate)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }
        return SSLContext.getInstance("TLS").apply {
            init(null, factory.trustManagers, null)
        }
    }

    private fun awaitListening() {
        repeat(100) {
            val reachable = runCatching {
                java.net.Socket("127.0.0.1", port).close()
                true
            }.getOrDefault(false)
            if (reachable) return
            Thread.sleep(50)
        }
        error("The TLS server never started listening on $port")
    }
}

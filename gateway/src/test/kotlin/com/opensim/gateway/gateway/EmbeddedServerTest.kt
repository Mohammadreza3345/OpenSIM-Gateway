package com.opensim.gateway.gateway

import com.opensim.gateway.core.security.Scope
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Socket-level integration tests for the embedded server.
 *
 * These talk to a real NanoHTTPD/NanoWSD instance on 127.0.0.1 over TCP, so they
 * cover the parts a pure unit test cannot: the router, the authentication
 * middleware, the origin/rebinding guard, the body-size limit, concurrent
 * requests and the WebSocket handshake.
 */
class EmbeddedServerTest {

    private companion object {
        const val PASSWORD = "correct-horse-battery-staple"
    }

    private lateinit var auth: AuthService
    private lateinit var security: InMemorySecurityDao
    private lateinit var server: EmbeddedGatewayServer
    private var port = 0

    private class RawResponse(val status: Int, val body: String, val headers: Map<String, String>) {
        fun jsonString(key: String): String? =
            Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)
    }

    @Before
    fun setUp() = runBlocking {
        val clock = FakeClock()
        security = InMemorySecurityDao()
        auth = AuthService(security, clock)
        val created = auth.createAdministrator(PASSWORD.toCharArray())
        assertTrue("administrator must be created", created.isSuccess)

        port = java.net.ServerSocket(0).use { it.localPort }
        val authenticator = RequestAuthenticator(auth)
        server = EmbeddedGatewayServer(
            config = ServerConfig(host = "127.0.0.1", port = port),
            router = buildTestRouter(auth),
            assets = object : WebAssetLoader {
                override fun open(path: String): WebAsset? = null
            },
            apiKeyResolver = { request ->
                runBlocking { authenticator.authenticateApiKey(request) }.valueOrNull()
            },
        )
        server.start(5_000, true)
        awaitListening()
    }

    @After
    fun tearDown() {
        runCatching { server.stop() }
    }

    // ------------------------------------------------------------------ http

    @Test
    fun healthEndpointIsAnonymousAndServedOverTcp() {
        val response = raw("GET", "/api/v1/health")
        assertEquals(200, response.status)
        assertEquals("ok", response.jsonString("status"))
    }

    @Test
    fun protectedEndpointWithoutCredentialsIs401() {
        val response = raw("GET", "/api/v1/device/status")
        assertEquals(401, response.status)
        assertTrue(response.body.contains("unauthorized"))
    }

    @Test
    fun unknownPathIs404AndWrongMethodIs405() {
        assertEquals(404, raw("GET", "/api/v1/does-not-exist").status)
        assertEquals(405, raw("POST", "/api/v1/health").status)
    }

    @Test
    fun apiKeyScopesAreEnforced() = runBlocking {
        val readOnly = createKey(setOf(Scope.DEVICE_READ))
        assertEquals(200, raw("GET", "/api/v1/device/status", bearer(readOnly)).status)

        val forbidden = raw("POST", "/api/v1/sms/send", bearer(readOnly), """{"to":"+15550001111","message":"hi"}""")
        assertEquals(403, forbidden.status)
        assertTrue(forbidden.body.contains("insufficient_scope"))
        assertTrue(forbidden.body.contains("sms:send"))
    }

    @Test
    fun validApiKeyIsAcceptedAndJsonIsValidated() = runBlocking {
        val sender = createKey(setOf(Scope.SMS_SEND))

        val ok = raw("POST", "/api/v1/sms/send", bearer(sender), """{"to":"+15550001111","message":"hello"}""")
        assertEquals(202, ok.status)
        assertEquals("QUEUED", ok.jsonString("status"))

        val invalid = raw("POST", "/api/v1/sms/send", bearer(sender), """{"to":"+15550001111"}""")
        assertEquals(422, invalid.status)
        assertTrue(invalid.body.contains("message is required"))

        val notJson = raw("POST", "/api/v1/sms/send", bearer(sender), "not json at all")
        assertEquals(422, notJson.status)
    }

    @Test
    fun oversizedBodyIsRejectedWith413() = runBlocking {
        val sender = createKey(setOf(Scope.SMS_SEND))
        val hugeBody = "{\"to\":\"+15550001111\",\"message\":\"" + "a".repeat(400_000) + "\"}"
        val response = raw("POST", "/api/v1/sms/send", bearer(sender), hugeBody)
        assertEquals(413, response.status)
        assertTrue(response.body.contains("payload_too_large"))
    }

    @Test
    fun crossSiteOriginIsRejected() {
        val response = raw(
            "GET",
            "/api/v1/health",
            headers = mapOf("Origin" to "https://evil.example"),
        )
        assertEquals(403, response.status)
        assertTrue(response.body.contains("origin_rejected"))
    }

    @Test
    fun nullOriginIsRejected() {
        val response = raw("GET", "/api/v1/health", headers = mapOf("Origin" to "null"))
        assertEquals(403, response.status)
    }

    @Test
    fun sameOriginRequestIsAccepted() {
        val response = raw("GET", "/api/v1/health", headers = mapOf("Origin" to "http://127.0.0.1:$port"))
        assertEquals(200, response.status)
    }

    @Test
    fun dnsRebindingHostHeaderIsRejected() {
        // A public name that resolves to the phone is exactly how a browser
        // would be tricked into calling the gateway.
        val response = raw("GET", "/api/v1/health", hostHeader = "attacker.example:$port")
        assertEquals(403, response.status)
        assertTrue(response.body.contains("origin_rejected") || response.body.contains("loopback"))
    }

    @Test
    fun sessionCookieRequiresCsrfForMutations() {
        val login = raw("POST", "/api/v1/auth/login", body = """{"password":"$PASSWORD"}""")
        assertEquals(200, login.status)
        val cookie = login.headers["set-cookie"].orEmpty().substringBefore(';')
        assertTrue("a session cookie must be issued", cookie.startsWith("osg_session="))
        val csrf = login.jsonString("csrf_token")
        assertNotNull(csrf)

        val withoutCsrf = raw(
            "POST",
            "/api/v1/sms/send",
            headers = mapOf("Cookie" to cookie),
            body = """{"to":"+15550001111","message":"hi"}""",
        )
        assertEquals(403, withoutCsrf.status)
        assertTrue(withoutCsrf.body.contains("csrf_failed"))

        val withCsrf = raw(
            "POST",
            "/api/v1/sms/send",
            headers = mapOf("Cookie" to cookie, "X-OSG-CSRF" to csrf!!),
            body = """{"to":"+15550001111","message":"hi"}""",
        )
        assertEquals(202, withCsrf.status)

        val sessionOnlyWithCookie = raw("GET", "/api/v1/session/only", headers = mapOf("Cookie" to cookie))
        assertEquals(200, sessionOnlyWithCookie.status)
    }

    @Test
    fun sessionOnlyRouteRejectsApiKeys() = runBlocking {
        val key = createKey(Scope.all())
        val response = raw("GET", "/api/v1/session/only", bearer(key))
        assertEquals(403, response.status)
    }

    @Test
    fun wrongPasswordIsRejected() {
        val response = raw("POST", "/api/v1/auth/login", body = """{"password":"definitely-wrong"}""")
        assertEquals(401, response.status)
    }

    @Test
    fun revokedAndExpiredKeysAreRejected() = runBlocking {
        val revokedKey = createKey(setOf(Scope.DEVICE_READ))
        assertEquals(200, raw("GET", "/api/v1/device/status", bearer(revokedKey)).status)
        val prefix = AuthService.parseKey(revokedKey)!!.first
        val keyId = security.allKeys().single { it.prefix == prefix }.id
        auth.revokeApiKey(keyId)
        assertEquals(401, raw("GET", "/api/v1/device/status", bearer(revokedKey)).status)

        val expired = auth.createApiKey("expired", setOf(Scope.DEVICE_READ), expiresAt = 1_000L)
        val plaintext = (expired as com.opensim.gateway.core.common.ApiResult.Success).value.first
        assertEquals(401, raw("GET", "/api/v1/device/status", bearer(plaintext)).status)
    }

    @Test
    fun concurrentRequestsAreServedIndependently() = runBlocking {
        val sender = createKey(setOf(Scope.SMS_SEND))
        val threads = 20
        val start = CountDownLatch(1)
        val failures = AtomicInteger(0)
        val workers = (1..threads).map { index ->
            Thread {
                start.await()
                val response = raw(
                    "POST",
                    "/api/v1/sms/send",
                    bearer(sender),
                    """{"to":"+1555000$index","message":"message $index"}""",
                )
                if (response.status != 202) failures.incrementAndGet()
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join(20_000) }
        assertEquals("every concurrent request must succeed", 0, failures.get())
    }

    // ------------------------------------------------------------- websocket

    @Test
    fun websocketRequiresAuthentication() {
        val client = WsClient.connect(port, "/events")
        try {
            // NanoWSD completes the upgrade before the application sees it, so
            // the server accepts the socket and immediately closes it with a
            // policy violation instead of sending a welcome frame.
            assertEquals(101, client.handshakeStatus)
            assertNull("an unauthenticated socket must not receive events", client.readText(2_000))
            assertEquals(
                "the socket must be closed with 1008 (policy violation)",
                1008,
                client.closeCode,
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun websocketAcceptsAValidApiKey() = runBlocking {
        val key = createKey(setOf(Scope.DEVICE_READ))
        val client = WsClient.connect(port, "/events?token=$key")
        try {
            assertEquals(101, client.handshakeStatus)
            val welcome = client.readText(5_000)
            assertNotNull("the socket must receive a welcome frame", welcome)
            assertTrue(welcome!!.contains("welcome"))
        } finally {
            client.close()
        }
    }

    @Test
    fun broadcastDoesNotLeakEventsOutsideTheClientScope() = runBlocking {
        val key = createKey(setOf(Scope.SMS_READ))
        val client = WsClient.connect(port, "/events?token=$key")
        try {
            assertEquals(101, client.handshakeStatus)
            assertNotNull(client.readText(5_000))

            // A call event must not reach an sms:read client.
            server.broadcast(
                GatewayEvent(
                    id = "evt_1",
                    type = com.opensim.gateway.core.models.GatewayEventType.CALL_INCOMING,
                    createdAt = 1,
                    payload = mapOf("call_id" to "c1"),
                ),
            )
            // An SMS event must.
            server.broadcast(
                GatewayEvent(
                    id = "evt_2",
                    type = com.opensim.gateway.core.models.GatewayEventType.SMS_RECEIVED,
                    createdAt = 1,
                    payload = mapOf("from" to "+1555"),
                ),
            )
            val next = client.readText(3_000)
            assertNotNull(next)
            assertTrue("expected the SMS event, got: $next", next!!.contains("sms.received"))
            assertFalse(next.contains("call.incoming"))
        } finally {
            client.close()
        }
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun createKey(scopes: Set<Scope>): String {
        val result = auth.createApiKey("test-client", scopes, null)
        return (result as com.opensim.gateway.core.common.ApiResult.Success).value.first
    }

    private fun bearer(key: String) = mapOf("Authorization" to "Bearer $key")

    private fun awaitListening() {
        repeat(100) {
            runCatching {
                Socket("127.0.0.1", port).close()
                return
            }
            Thread.sleep(50)
        }
        error("The embedded server never started listening on port $port")
    }

    private fun raw(
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        hostHeader: String? = null,
    ): RawResponse {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            val request = StringBuilder()
            request.append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
            val all = LinkedHashMap<String, String>()
            all["Host"] = hostHeader ?: "127.0.0.1:$port"
            all["Connection"] = "close"
            all.putAll(headers)
            if (body != null) all["Content-Length"] = body.toByteArray(Charsets.UTF_8).size.toString()
            all.forEach { (key, value) -> request.append(key).append(": ").append(value).append("\r\n") }
            request.append("\r\n")
            val output = socket.getOutputStream()
            output.write(request.toString().toByteArray(Charsets.UTF_8))
            // The server may legitimately answer early (413 before reading the
            // body) and close the socket while this write is still in flight.
            runCatching {
                if (body != null) output.write(body.toByteArray(Charsets.UTF_8))
                output.flush()
            }

            val buffer = ByteArrayOutputStream()
            val input = socket.getInputStream()
            val chunk = ByteArray(8192)
            try {
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, read)
                    val soFar = buffer.toString("UTF-8")
                    if (soFar.contains("\r\n\r\n")) {
                        val declared = Regex("(?i)content-length:\\s*(\\d+)")
                            .find(soFar)?.groupValues?.get(1)?.toIntOrNull()
                        val received = soFar.substringAfter("\r\n\r\n").toByteArray(Charsets.UTF_8).size
                        if (declared != null && received >= declared) break
                    }
                }
            } catch (_: java.net.SocketTimeoutException) {
            }

            val text = buffer.toString("UTF-8")
            val statusLine = text.substringBefore("\r\n")
            val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
            val headerBlock = text.substringAfter("\r\n").substringBefore("\r\n\r\n")
            val headerMap = headerBlock.lineSequence()
                .filter { it.contains(':') }
                .associate {
                    it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim()
                }
            val bodyText = text.substringAfter("\r\n\r\n", "")
            return RawResponse(status, bodyText, headerMap)
        }
    }

}


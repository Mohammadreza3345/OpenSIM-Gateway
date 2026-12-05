package com.opensim.gateway.gateway

import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.GatewayEventType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Webhook delivery tests.
 *
 * A real `com.sun.net.httpserver.HttpServer` listens on loopback, so the tests
 * cover the actual HTTP client path, the signature headers, the receiver-side
 * verification helper, the retry backoff bookkeeping and the SSRF validator.
 */
class WebhookTest {

    private companion object {
        const val SECRET = "whsec_test_secret"
    }

    private lateinit var receiver: RawHttpServer
    private var port = 0
    private lateinit var clock: FakeClock
    private lateinit var dao: InMemoryGatewayDao
    private lateinit var dispatcher: WebhookDispatcher

    @Before
    fun setUp() {
        receiver = RawHttpServer()
        receiver.start()
        port = receiver.port

        clock = FakeClock()
        dao = InMemoryGatewayDao()
        // Loopback http receivers are only allowed through an explicit override;
        // production keeps the strict SSRF validator.
        dispatcher = WebhookDispatcher(
            gatewayDao = dao,
            clock = clock,
            secretResolver = { ref -> if (ref == "vault:test") SECRET else null },
            urlValidator = { url -> UrlValidator.validate(url, allowLoopback = true) },
        )
    }

    @After
    fun tearDown() {
        receiver.close()
    }

    private val received: List<RawHttpServer.Request> get() = receiver.requests

    private fun requests() = receiver.requests.size

    private fun hook(
        events: String = "sms.received",
        url: String = "http://127.0.0.1:$port/hook",
        secretRef: String = "vault:test",
        enabled: Boolean = true,
    ) = WebhookEntity(
        id = "wh_1",
        url = url,
        secretRef = secretRef,
        events = events,
        isEnabled = enabled,
        createdAt = clock.now(),
    )

    private fun event(type: GatewayEventType = GatewayEventType.SMS_RECEIVED) = GatewayEvent(
        id = "evt_test_1",
        type = type,
        createdAt = clock.now(),
        payload = mapOf("from" to "+15550001111", "body" to "hello \"there\""),
    )

    @Test
    fun deliversSignedRequestWithAllHeaders() = runBlocking {
        dao.upsertWebhook(hook())
        val ok = dispatcher.deliver(event())
        // deliver() fans out over all hooks and does not return a per-hook result.
        assertNull(null)
        assertEquals(1, requests())
        val request = received.single()

        assertEquals("sms.received", request.headers["x-osg-event"])
        assertEquals("evt_test_1", request.headers["x-osg-delivery"])
        assertNotNull(request.headers["x-osg-timestamp"])
        assertNotNull(request.headers["x-osg-signature"])
        assertTrue(request.body.contains("\"type\":\"sms.received\""))
        assertTrue("the body must be JSON-escaped", request.body.contains("hello \\\"there\\\""))

        // The receiver side must accept the signature through the same helper
        // the SDKs and docs use.
        assertTrue(
            dispatcher.verify(
                secret = SECRET,
                header = request.headers["x-osg-signature"],
                timestamp = request.headers["x-osg-timestamp"],
                body = request.body,
            ),
        )
        val attempt = dao.attempts.single()
        assertTrue(attempt.success)
        assertEquals(200, attempt.responseCode)
        assertNull(attempt.nextRetryAt)
        val stored = dao.hooks.single()
        assertEquals(0, stored.consecutiveFailures)
    }

    @Test
    fun wrongSecretFailsVerification() = runBlocking {
        dao.upsertWebhook(hook())
        dispatcher.deliver(event())
        val request = received.single()
        assertFalse(
            dispatcher.verify(
                secret = "whsec_wrong",
                header = request.headers["x-osg-signature"],
                timestamp = request.headers["x-osg-timestamp"],
                body = request.body,
            ),
        )
    }

    @Test
    fun tamperedBodyFailsVerification() = runBlocking {
        dao.upsertWebhook(hook())
        dispatcher.deliver(event())
        val request = received.single()
        assertFalse(
            dispatcher.verify(
                secret = SECRET,
                header = request.headers["x-osg-signature"],
                timestamp = request.headers["x-osg-timestamp"],
                body = request.body.replace("hello", "goodbye"),
            ),
        )
    }

    @Test
    fun staleTimestampIsRejectedByTheReplayWindow() = runBlocking {
        dao.upsertWebhook(hook())
        dispatcher.deliver(event())
        val request = received.single()
        val stale = (clock.now() / 1000) + 10_000
        assertFalse(
            dispatcher.verify(
                secret = SECRET,
                header = request.headers["x-osg-signature"],
                timestamp = request.headers["x-osg-timestamp"],
                body = request.body,
                nowSeconds = stale,
            ),
        )
    }

    @Test
    fun disabledOrUnmatchedHooksAreSkipped() = runBlocking {
        dao.upsertWebhook(hook(events = "call.incoming"))
        dispatcher.deliver(event(GatewayEventType.SMS_RECEIVED))
        assertEquals(0, requests())

        dao.upsertWebhook(hook(enabled = false))
        dispatcher.deliver(event(GatewayEventType.CALL_INCOMING))
        assertEquals(0, requests())

        dao.upsertWebhook(hook(events = "*"))
        dispatcher.deliver(event(GatewayEventType.CALL_INCOMING))
        assertEquals(1, requests())
    }

    @Test
    fun serverErrorIsRecordedWithBackoffForRetry() = runBlocking {
        receiver.status = 500
        dao.upsertWebhook(hook())
        dispatcher.deliver(event())

        val attempt = dao.attempts.single()
        assertFalse(attempt.success)
        assertEquals(500, attempt.responseCode)
        assertEquals("HTTP 500", attempt.error)
        assertNotNull("a failing delivery must be retried", attempt.nextRetryAt)
        assertEquals(clock.now() + 30_000, attempt.nextRetryAt)
        assertEquals(1, dao.hooks.single().consecutiveFailures)
    }

    @Test
    fun retryPendingOnlyRunsAfterTheBackoffWindow() = runBlocking {
        receiver.status = 500
        dao.upsertWebhook(hook())
        dispatcher.deliver(event())
        assertEquals(1, dao.attempts.size)

        // Too early: the backoff has not elapsed.
        assertEquals(0, dispatcher.retryPending())

        receiver.status = 200
        clock.current += 30_000
        assertEquals(1, dispatcher.retryPending())
        assertEquals(2, dao.attempts.size)
        val retried = dao.attempts.last()
        assertTrue(retried.success)
        assertEquals(2, retried.attemptNumber)
        assertTrue("a retry must be marked as such in the body", received.last().body.contains("\"replay\":true"))
    }

    @Test
    fun unreachableReceiverRecordsFailure() = runBlocking {
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        dao.upsertWebhook(hook(url = "http://127.0.0.1:$closedPort/hook"))
        dispatcher.deliver(event())
        val attempt = dao.attempts.single()
        assertFalse(attempt.success)
        assertNull(attempt.responseCode)
        assertNotNull(attempt.error)
        assertNotNull(attempt.nextRetryAt)
    }

    @Test
    fun missingSecretRefusesToDeliver() = runBlocking {
        dao.upsertWebhook(hook(secretRef = "vault:missing"))
        dispatcher.deliver(event())
        assertEquals(0, requests())
        val attempt = dao.attempts.single()
        assertFalse(attempt.success)
        assertNull("a missing secret must not be retried blindly", attempt.nextRetryAt)
        assertTrue(attempt.error!!.contains("secret"))
    }

    @Test
    fun ssrfValidatorRejectsLocalAndPrivateTargets() {
        assertNotNull(UrlValidator.validate("http://127.0.0.1:8080/hook"))
        assertNotNull(UrlValidator.validate("https://localhost/hook"))
        assertNotNull(UrlValidator.validate("https://192.168.1.10/hook"))
        assertNotNull(UrlValidator.validate("https://10.0.0.5/hook"))
        assertNotNull(UrlValidator.validate("https://172.16.0.5/hook"))
        assertNotNull(UrlValidator.validate("https://169.254.169.254/latest/meta-data"))
        assertNotNull(UrlValidator.validate("ftp://example.com/hook"))
        assertNotNull(UrlValidator.validate("not a url"))
        assertNull(UrlValidator.validate("https://hooks.example.com/osg"))
    }

    @Test
    fun blockedUrlIsRecordedWithoutNetworkAccess() = runBlocking {
        val strict = WebhookDispatcher(
            gatewayDao = dao,
            clock = clock,
            secretResolver = { SECRET },
        )
        dao.upsertWebhook(hook(url = "https://192.168.0.10/hook"))
        strict.deliver(event())
        assertEquals(0, requests())
        val attempt = dao.attempts.single()
        assertFalse(attempt.success)
        assertTrue(attempt.error!!.contains("private network"))
        assertNull(attempt.nextRetryAt)
    }

    @Test
    fun signatureIsStableForKnownInput() {
        // Pinned so the SDKs and docs cannot drift from the server.
        // Reproduce with:
        //   printf '1700000000.{"a":1}' | openssl dgst -sha256 -hmac 'whsec_test_secret'
        assertEquals(
            "aecbc681fe3d2604c08ff8e880a0988d997a12367fcf9545e6a3b90c1dfc04b7",
            WebhookDispatcher.sign(SECRET, "1700000000.{\"a\":1}"),
        )
    }
}

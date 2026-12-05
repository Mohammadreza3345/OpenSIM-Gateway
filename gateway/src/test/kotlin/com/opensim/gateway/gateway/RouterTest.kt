package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import com.opensim.gateway.core.security.Scope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeClock(var current: Long = 1_000_000L) : GatewayClock {
    override fun now(): Long = current
}

private val smsPrincipal = AuthenticatedPrincipal(
    clientId = "client-1",
    clientName = "Test client",
    scopes = setOf(Scope.SMS_SEND),
    viaSession = false,
)

private val webPrincipal = smsPrincipal.copy(scopes = Scope.all(), viaSession = true)

private fun request(method: HttpMethod, path: String, key: String? = null): HttpRequestContext =
    HttpRequestContext(
        method = method,
        path = path,
        query = emptyMap(),
        headers = if (key != null) mapOf("x-api-key" to key) else emptyMap(),
        body = "",
        remoteAddress = "127.0.0.1",
    )

private fun buildRouter() = Router { request ->
    when (request.header("x-api-key")) {
        "sms" -> ApiResult.Success(smsPrincipal)
        "web" -> ApiResult.Success(webPrincipal)
        else -> ApiResult.Failure(ApiError.unauthorized())
    }
}.apply {
    get("/health", emptySet()) {
        HttpResponse.json(200, buildJsonObject { put("status", "ok") })
    }
    get("/me", setOf(Scope.SMS_SEND)) { HttpResponse.text(200, "ok") }
    post("/admin", setOf(Scope.ADMIN)) { HttpResponse.text(200, "ok") }
    get("/session", emptySet(), sessionOnly = true) { HttpResponse.text(200, "ok") }
}

class RouterTest {

    @Test
    fun anonymousRouteNeedsNoCredentials() = runBlocking {
        val response = buildRouter().dispatch(request(HttpMethod.GET, "/health"))
        assertEquals(200, response.status)
    }

    @Test
    fun protectedRouteRejectsMissingCredentials() = runBlocking {
        val response = buildRouter().dispatch(request(HttpMethod.GET, "/me"))
        assertEquals(401, response.status)
    }

    @Test
    fun protectedRouteRejectsInsufficientScope() = runBlocking {
        val response = buildRouter().dispatch(request(HttpMethod.POST, "/admin", "sms"))
        assertEquals(403, response.status)
    }

    @Test
    fun protectedRouteAcceptsValidScope() = runBlocking {
        val response = buildRouter().dispatch(request(HttpMethod.GET, "/me", "sms"))
        assertEquals(200, response.status)
    }

    @Test
    fun sessionOnlyRoutesRejectApiKeys() = runBlocking {
        val apiKeyResponse = buildRouter().dispatch(request(HttpMethod.GET, "/session", "sms"))
        assertEquals(403, apiKeyResponse.status)

        val sessionResponse = buildRouter().dispatch(request(HttpMethod.GET, "/session", "web"))
        assertEquals(200, sessionResponse.status)
    }

    @Test
    fun unknownPathIs404AndWrongMethodIs405() = runBlocking {
        assertEquals(404, buildRouter().dispatch(request(HttpMethod.GET, "/nope")).status)
        assertEquals(405, buildRouter().dispatch(request(HttpMethod.POST, "/health")).status)
    }

    @Test
    fun pathParametersAreCaptured() = runBlocking {
        val router = Router { ApiResult.Success(smsPrincipal) }
        var captured = ""
        router.get("/messages/{id}", setOf(Scope.SMS_SEND)) { request ->
            captured = request.param("id")
            HttpResponse.text(200, "ok")
        }
        val response = router.dispatch(request(HttpMethod.GET, "/messages/abc123", "sms"))
        assertEquals(200, response.status)
        assertEquals("abc123", captured)
    }

    @Test
    fun handlerExceptionsBecome500WithoutLeakingInternals() = runBlocking {
        val router = Router { ApiResult.Success(smsPrincipal) }
        router.get("/boom", setOf(Scope.SMS_SEND)) { throw IllegalStateException("secret detail") }
        val response = router.dispatch(request(HttpMethod.GET, "/boom", "sms"))
        assertEquals(500, response.status)
        val body = String((response as HttpResponse.Bytes).bytes, Charsets.UTF_8)
        assertFalse(body.contains("secret detail"))
    }
}

class RateLimitAndThrottleTest {

    @Test
    fun tokenBucketAllowsCapacityThenRefillsOverTime() {
        val clock = FakeClock()
        val limiter = RateLimiter(capacity = 2, refillPerSecond = 1.0, clock = clock)

        assertTrue(limiter.tryAcquire())
        assertTrue(limiter.tryAcquire())
        assertFalse("bucket must be empty", limiter.tryAcquire())
        assertEquals(1L, limiter.retryAfterSeconds())

        clock.current += 1_000
        assertTrue("one token refilled after a second", limiter.tryAcquire())
        assertFalse(limiter.tryAcquire())

        // Tokens never exceed capacity.
        clock.current += 60_000
        assertEquals(2, limiter.available())
    }

    @Test
    fun loginLocksAfterRepeatedFailuresAndUnlocksLater() {
        val clock = FakeClock()
        val throttle = LoginThrottle(maxAttempts = 3, baseLockSeconds = 60, clock = clock)

        assertFalse(throttle.isLocked())
        repeat(3) { throttle.recordFailure() }
        assertTrue("third failure locks the account", throttle.isLocked())
        assertEquals(60L, throttle.lockRemainingSeconds())

        clock.current += 61_000
        assertFalse(throttle.isLocked())
    }

    @Test
    fun successfulLoginClearsFailures() {
        val clock = FakeClock()
        val throttle = LoginThrottle(maxAttempts = 2, clock = clock)

        throttle.recordFailure()
        throttle.recordSuccess()
        throttle.recordFailure()
        assertFalse("counter was reset", throttle.isLocked())
    }
}

class WebhookUrlValidatorTest {

    @Test
    fun acceptsPublicHttps() {
        assertNull(UrlValidator.validate("https://example.com/hook"))
    }

    @Test
    fun rejectsPlainHttp() {
        assertNotNull(UrlValidator.validate("http://example.com/hook"))
    }

    @Test
    fun blocksLoopbackAndPrivateNetworks() {
        assertNotNull(UrlValidator.validate("https://127.0.0.1/hook"))
        assertNotNull(UrlValidator.validate("https://localhost/hook"))
        assertNotNull(UrlValidator.validate("https://192.168.1.10/hook"))
        assertNotNull(UrlValidator.validate("https://10.0.0.1/hook"))
        assertNotNull(UrlValidator.validate("https://172.16.5.4/hook"))
        assertNotNull(UrlValidator.validate("https://169.254.169.254/latest/meta-data"))
    }

    @Test
    fun allowsLoopbackOnlyWhenExplicitlyPermitted() {
        assertNull(UrlValidator.validate("http://127.0.0.1:9000/hook", allowLoopback = true))
    }

    @Test
    fun rejectsMalformedUrls() {
        assertNotNull(UrlValidator.validate("not a url"))
        assertNotNull(UrlValidator.validate("/relative/path"))
        assertNotNull(UrlValidator.validate(""))
    }

    @Test
    fun public172AddressesOutsideThePrivateRangeAreAllowed() {
        assertNull(UrlValidator.validate("https://172.32.0.1/hook"))
    }
}

class ApiKeyParsingTest {

    @Test
    fun parsesWellFormedKeys() {
        val parsed = AuthService.parseKey("osg_abc123_secretvalue")
        assertNotNull(parsed)
        assertEquals("abc123", parsed!!.first)
        assertEquals("secretvalue", parsed.second)
    }

    @Test
    fun rejectsMalformedKeys() {
        assertNull(AuthService.parseKey(""))
        assertNull(AuthService.parseKey("abc123_secret"))
        assertNull(AuthService.parseKey("osg_abc123"))
        assertNull(AuthService.parseKey("osg__secret"))
        assertNull(AuthService.parseKey("osg_abc123_"))
        assertNull(AuthService.parseKey("wrongprefix_abc123_secret"))
    }

    @Test
    fun trimsSurroundingWhitespace() {
        assertEquals("abc123", AuthService.parseKey("  osg_abc123_secret  ")?.first)
    }
}

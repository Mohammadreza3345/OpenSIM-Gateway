package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.Ids
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.database.GatewayDao
import com.opensim.gateway.core.database.WebhookAttemptEntity
import com.opensim.gateway.core.database.WebhookEntity
import com.opensim.gateway.core.models.GatewayEventType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Webhook delivery.
 *
 * Every request carries:
 *
 * - `X-OSG-Event`      the event type (`sms.received`, …)
 * - `X-OSG-Delivery`   a unique delivery id, so a receiver can de-duplicate
 * - `X-OSG-Timestamp`  unix seconds used in the signature
 * - `X-OSG-Signature`  `t=<ts>,v1=<hex hmac-sha256 of "<ts>.<body>">`
 *
 * Receivers must reject timestamps older than a few minutes (replay window) and
 * remember delivery ids. [WebhookSignature] implements the receiver side so the
 * SDKs, the docs and the tests share one implementation.
 */
class WebhookDispatcher(
    private val gatewayDao: GatewayDao,
    private val clock: GatewayClock,
    private val secretResolver: (String) -> String?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val replayWindowSeconds: Long = 300,
    private val urlValidator: (String) -> String? = { UrlValidator.validate(it) },
) {

    fun attachTo(events: EventHub) {
        events.addWebhookSink { event -> scope.launch { deliver(event) } }
    }

    suspend fun deliver(event: GatewayEvent) = withContext(Dispatchers.IO) {
        val hooks = runCatching { gatewayDao.enabledWebhooks() }.getOrDefault(emptyList())
        for (hook in hooks) {
            if (!matches(hook.events, event.type)) continue
            attempt(hook, event, attemptNumber = 1)
        }
    }

    /** Re-delivers attempts whose backoff window has elapsed. Returns attempts made. */
    suspend fun retryPending(): Int = withContext(Dispatchers.IO) {
        val now = clock.now()
        val pending = runCatching { gatewayDao.recentAttempts(200) }
            .getOrDefault(emptyList())
            .filter { attempt ->
                val retryAt = attempt.nextRetryAt
                !attempt.success && retryAt != null && retryAt <= now && attempt.attemptNumber < MAX_ATTEMPTS
            }
        var count = 0
        for (attempt in pending) {
            val hook = runCatching { gatewayDao.webhook(attempt.webhookId) }.getOrNull() ?: continue
            val event = GatewayEvent(
                id = attempt.eventId,
                type = GatewayEventType.fromWire(attempt.eventType) ?: continue,
                createdAt = attempt.attemptedAt,
                payload = emptyMap(),
            )
            attempt(hook, event, attemptNumber = attempt.attemptNumber + 1, replay = true)
            count += 1
        }
        count
    }

    suspend fun sendTest(hook: WebhookEntity): Boolean {
        val event = GatewayEvent(
            id = Ids.newId("evt"),
            type = GatewayEventType.SERVER_STARTED,
            createdAt = clock.now(),
            payload = mapOf("test" to "true"),
        )
        return attempt(hook, event, attemptNumber = 1)
    }

    suspend fun attempt(
        hook: WebhookEntity,
        event: GatewayEvent,
        attemptNumber: Int,
        replay: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val urlError = urlValidator(hook.url)
        if (urlError != null) {
            recordAttempt(hook, event, attemptNumber, success = false, responseCode = null, error = urlError, nextRetryAt = null)
            return@withContext false
        }
        val secret = secretResolver(hook.secretRef)
        if (secret.isNullOrBlank()) {
            recordAttempt(hook, event, attemptNumber, false, null, "Webhook signing secret is unavailable.", null)
            return@withContext false
        }
        val body = buildString {
            append("{\"id\":\"").append(event.id).append("\",")
            append("\"type\":\"").append(event.type.wireName).append("\",")
            append("\"created_at\":").append(event.createdAt).append(",")
            if (replay) append("\"replay\":true,")
            append("\"data\":{")
            event.payload.entries.forEachIndexed { index, (k, v) ->
                if (index > 0) append(',')
                append('"').append(escape(k)).append("\":\"").append(escape(v)).append('"')
            }
            append("}}")
        }
        val timestamp = clock.now() / 1000
        val signature = sign(secret, "$timestamp.$body")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(hook.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "OpenSIM-Gateway/1.0")
                setRequestProperty("X-OSG-Event", event.type.wireName)
                setRequestProperty("X-OSG-Delivery", event.id)
                setRequestProperty("X-OSG-Timestamp", timestamp.toString())
                setRequestProperty("X-OSG-Signature", "t=$timestamp,v1=$signature")
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val success = code in 200..299
            val nextRetry = if (success) null else clock.now() + backoffMillis(attemptNumber)
            recordAttempt(
                hook = hook,
                event = event,
                attemptNumber = attemptNumber,
                success = success,
                responseCode = code,
                error = if (success) null else "HTTP $code",
                nextRetryAt = nextRetry.takeIf { attemptNumber < MAX_ATTEMPTS },
            )
            success
        } catch (e: Exception) {
            val nextRetry = clock.now() + backoffMillis(attemptNumber)
            recordAttempt(
                hook,
                event,
                attemptNumber,
                false,
                null,
                Redactor.text(e.message ?: e.javaClass.simpleName),
                nextRetry.takeIf { attemptNumber < MAX_ATTEMPTS },
            )
            false
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Receiver-side verification helper: checks the timestamp is inside the
     * replay window and that the signature matches the raw body.
     */
    fun verify(
        secret: String,
        header: String?,
        timestamp: String?,
        body: String,
        nowSeconds: Long = clock.now() / 1000,
    ): Boolean {
        if (header.isNullOrBlank()) return false
        val parts = header.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .associate { part ->
                val index = part.indexOf('=')
                if (index <= 0) part to "" else part.substring(0, index) to part.substring(index + 1)
            }
        val stamped = parts["t"]?.toLongOrNull() ?: timestamp?.toLongOrNull() ?: return false
        val provided = parts["v1"] ?: return false
        if (kotlin.math.abs(nowSeconds - stamped) > replayWindowSeconds) return false
        val expected = sign(secret, "$stamped.$body")
        return java.security.MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.lowercase().toByteArray(Charsets.UTF_8),
        )
    }

    private suspend fun recordAttempt(
        hook: WebhookEntity,
        event: GatewayEvent,
        attemptNumber: Int,
        success: Boolean,
        responseCode: Int?,
        error: String?,
        nextRetryAt: Long?,
    ) {
        runCatching {
            gatewayDao.recordAttempt(
                WebhookAttemptEntity(
                    id = Ids.newId("wha"),
                    webhookId = hook.id,
                    eventId = event.id,
                    eventType = event.type.wireName,
                    responseCode = responseCode,
                    success = success,
                    error = error,
                    attemptedAt = clock.now(),
                    attemptNumber = attemptNumber,
                    nextRetryAt = nextRetryAt,
                ),
            )
            gatewayDao.upsertWebhook(
                hook.copy(
                    lastAttemptAt = clock.now(),
                    consecutiveFailures = if (success) 0 else hook.consecutiveFailures + 1,
                ),
            )
        }
    }

    private fun matches(filter: String, type: GatewayEventType): Boolean {
        val entries = filter.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.isEmpty() || entries.contains("*")) return true
        return entries.any { it.equals(type.wireName, ignoreCase = true) }
    }

    private fun backoffMillis(attempt: Int): Long = when (attempt) {
        1 -> 30_000
        2 -> 120_000
        3 -> 600_000
        else -> 3_600_000
    }

    companion object {
        const val MAX_ATTEMPTS = 5

        fun sign(secret: String, payload: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }

        private fun escape(value: String): String = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
    }
}

/**
 * Blocks obvious SSRF targets while still allowing ordinary public endpoints
 * and explicitly configured loopback development receivers.
 */
object UrlValidator {

    private val blockedHosts = setOf("localhost", "127.0.0.1", "::1", "0.0.0.0", "metadata.google.internal")

    fun validate(rawUrl: String, allowLoopback: Boolean = false): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
            ?: return "Webhook URL is not a valid URL."
        val scheme = uri.scheme?.lowercase() ?: return "Webhook URL must be absolute."
        if (scheme != "https" && !(allowLoopback && scheme == "http")) {
            return "Webhook URLs must use https."
        }
        val host = uri.host?.lowercase() ?: return "Webhook URL has no host."
        if (!allowLoopback && blockedHosts.contains(host)) {
            return "Webhook URL points at a blocked local address."
        }
        if (host.startsWith("10.") || host.startsWith("192.168.") || host.startsWith("169.254.")) {
            return "Webhook URL points at a private network address."
        }
        if (host.matches(Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\..*"))) {
            return "Webhook URL points at a private network address."
        }
        return null
    }
}

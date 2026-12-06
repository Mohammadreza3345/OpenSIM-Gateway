package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoWSD
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Static asset access for the bundled web panel. */
interface WebAssetLoader {
    fun open(path: String): WebAsset?
}

data class WebAsset(val bytes: ByteArray, val contentType: String)

data class ServerConfig(
    val host: String = DEFAULT_HOST,
    val port: Int = DEFAULT_PORT,
    val allowLocalNetwork: Boolean = false,
    val maxBodyBytes: Long = 256 * 1024,
    val requireApiKeyForLocalhost: Boolean = true,
    /** Owner-supplied certificate; null means plaintext loopback-only HTTP. */
    val tls: TlsMaterial? = null,
    /** App-only override that permits plaintext on the LAN. Off by default. */
    val allowInsecureLan: Boolean = false,
) {
    companion object {
        const val DEFAULT_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 8443
        const val LAN_HOST = "0.0.0.0"
    }
}

/**
 * The embedded server.
 *
 * One NanoWSD instance serves three things on the same port:
 * - the `/api/v1/` REST endpoints (routed, authenticated, scope checked);
 * - the packaged web panel (no CDN, no external hosting);
 * - `/events` WebSocket upgrade for real-time events.
 *
 * The server binds to loopback unless the owner explicitly enables local
 * network access, and it is never exposed to the public internet by itself.
 */
class EmbeddedGatewayServer(
    private val config: ServerConfig,
    private val router: Router,
    private val assets: WebAssetLoader,
    private val apiKeyResolver: (HttpRequestContext) -> AuthenticatedPrincipal?,
) : NanoWSD(config.host, config.port) {

    private val sessions = CopyOnWriteArrayList<EventSocket>()
    private val requestCounter = java.util.concurrent.atomic.AtomicLong(0)

    /** Requests served since this instance started; surfaced by the status API. */
    val requestCount: Long get() = requestCounter.get()

    val boundAddress: String get() = "${config.host}:${config.port}"
    val isRunning: Boolean get() = wasStarted()

    /** True only when the socket actually speaks TLS. */
    val secure: Boolean get() = config.tls != null

    /** SHA-256 fingerprint of the certificate in use, when TLS is enabled. */
    val tlsFingerprint: String? = config.tls?.let { material ->
        runCatching { TlsSupport.describe(material).fingerprintSha256 }.getOrNull()
    }

    init {
        setAsyncRunner(NanoHTTPD.DefaultAsyncRunner())
        val material = config.tls
        if (material != null) {
            // makeSecure() must be called before start(); it wraps the server
            // socket in TLS while leaving routing untouched.
            makeSecure(TlsSupport.serverSocketFactory(material), TlsSupport.PROTOCOLS)
        }
    }

    override fun serveHttp(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        requestCounter.incrementAndGet()
        val path = session.uri.removePrefix("/").ifEmpty { "index.html" }
        val query = session.parameters.mapValues { it.value.firstOrNull().orEmpty() }
        val method = when (session.method) {
            NanoHTTPD.Method.GET -> HttpMethod.GET
            NanoHTTPD.Method.POST -> HttpMethod.POST
            NanoHTTPD.Method.PUT -> HttpMethod.PUT
            NanoHTTPD.Method.DELETE -> HttpMethod.DELETE
            NanoHTTPD.Method.PATCH -> HttpMethod.PATCH
            NanoHTTPD.Method.OPTIONS -> HttpMethod.OPTIONS
            else -> HttpMethod.GET
        }
        val headers = session.headers.mapKeys { it.key.lowercase() }

        // Reject cross-site requests and DNS-rebinding hosts before doing any
        // work. The web panel is same-origin, so no CORS headers are ever sent:
        // a browser page on another origin simply cannot read a response.
        val rejection = HttpGuard.rejectReason(
            headers = headers,
            port = config.port,
            loopbackOnly = !config.allowLocalNetwork,
            secure = secure,
        )
        if (rejection != null) {
            return toNano(
                HttpResponse.error(
                    403,
                    ApiError(code = "origin_rejected", message = rejection, httpStatus = 403),
                ),
            )
        }

        if (method == HttpMethod.OPTIONS) {
            return newFixedLengthResponse(NanoHTTPD.Response.Status.NO_CONTENT, "text/plain", "")
        }

        val isApi = path == "api/v1" || path.startsWith("api/v1/")
        if (!isApi) {
            return serveAsset(path)
        }

        if (session.headers["content-length"]?.toLongOrNull()?.let { it > config.maxBodyBytes } == true) {
            return toNano(
                HttpResponse.error(
                    413,
                    ApiError(code = "payload_too_large", message = "Request body exceeds the limit.", httpStatus = 413),
                ),
            )
        }

        val body = try {
            val files = HashMap<String, String>()
            session.parseBody(files)
            files["postData"].orEmpty()
        } catch (e: Exception) {
            return toNano(HttpResponse.error(400, ApiError.validation("Request body could not be parsed.")))
        }

        val request = HttpRequestContext(
            method = method,
            path = "/" + path.removePrefix("api/v1").trimStart('/'),
            query = query,
            headers = headers,
            body = body,
            remoteAddress = session.remoteIpAddress ?: "unknown",
        )

        val response = try {
            runBlocking { router.dispatch(request) }
        } catch (e: Exception) {
            // The exception text can contain SQL, paths or message bodies, so it
            // is never sent to the client.
            HttpResponse.error(500, ApiError.internal())
        }
        return toNano(response)
    }

    private fun serveAsset(path: String): NanoHTTPD.Response {
        val sanitized = path.replace("..", "").replace("\\", "").trimStart('/')
        val resolved = assets.open(sanitized)
            ?: assets.open("index.html")
            ?: return newFixedLengthResponse(
                NanoHTTPD.Response.Status.NOT_FOUND,
                "text/plain",
                "The web panel assets are missing from this build.",
            )
        return newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK,
            resolved.contentType,
            ByteArrayInputStream(resolved.bytes),
            resolved.bytes.size.toLong(),
        ).apply {
            addHeader("X-Content-Type-Options", "nosniff")
            addHeader("X-Frame-Options", "DENY")
            addHeader(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'",
            )
            addHeader("Referrer-Policy", "no-referrer")
        }
    }

    private fun toNano(response: HttpResponse): NanoHTTPD.Response {
        val status = object : NanoHTTPD.Response.IStatus {
            override fun getRequestStatus(): Int = response.status
            override fun getDescription(): String = response.status.toString()
        }
        val nano = when (response) {
            is HttpResponse.Bytes -> newFixedLengthResponse(
                status,
                response.contentType,
                ByteArrayInputStream(response.bytes),
                response.bytes.size.toLong(),
            )
            is HttpResponse.Stream -> newChunkedResponse(status, response.contentType, response.stream)
        }
        response.headers.forEach { (key, value) -> nano.addHeader(key, value) }
        return nano
    }

    override fun openWebSocket(handshakeRequest: NanoHTTPD.IHTTPSession): NanoWSD.WebSocket {
        // The socket upgrade bypasses serveHttp, so the origin/rebinding guard
        // has to run here too.
        val handshakeHeaders = handshakeRequest.headers.mapKeys { it.key.lowercase() }
        val rejected = HttpGuard.rejectReason(
            headers = handshakeHeaders,
            port = config.port,
            loopbackOnly = !config.allowLocalNetwork,
            secure = secure,
        )
        if (rejected != null) {
            return object : NanoWSD.WebSocket(handshakeRequest) {
                override fun onOpen() {
                    try {
                        close(NanoWSD.WebSocketFrame.CloseCode.PolicyViolation, rejected, false)
                    } catch (_: IOException) {
                    }
                }

                override fun onClose(
                    code: NanoWSD.WebSocketFrame.CloseCode?,
                    reason: String?,
                    initiatedByRemote: Boolean,
                ) = Unit

                override fun onMessage(message: NanoWSD.WebSocketFrame) = Unit
                override fun onPong(pong: NanoWSD.WebSocketFrame) = Unit
                override fun onException(exception: IOException) = Unit
            }
        }
        val token = handshakeRequest.parameters["token"]?.firstOrNull()
            ?: handshakeRequest.headers["authorization"]?.removePrefix("Bearer ")?.trim()
        val principal = token?.let {
            apiKeyResolver(
                HttpRequestContext(
                    method = HttpMethod.GET,
                    path = "/events",
                    query = emptyMap(),
                    headers = mapOf("authorization" to "Bearer $it"),
                    body = "",
                    remoteAddress = handshakeRequest.remoteIpAddress ?: "unknown",
                ),
            )
        }
        if (principal == null) {
            return object : NanoWSD.WebSocket(handshakeRequest) {
                override fun onOpen() {
                    try {
                        close(NanoWSD.WebSocketFrame.CloseCode.PolicyViolation, "Authentication required", false)
                    } catch (_: IOException) {
                    }
                }

                override fun onClose(
                    code: NanoWSD.WebSocketFrame.CloseCode?,
                    reason: String?,
                    initiatedByRemote: Boolean,
                ) = Unit

                override fun onMessage(message: NanoWSD.WebSocketFrame) = Unit
                override fun onPong(pong: NanoWSD.WebSocketFrame) = Unit
                override fun onException(exception: IOException) = Unit
            }
        }
        return EventSocket(handshakeRequest, principal)
    }

    fun broadcast(event: GatewayEvent) {
        val payload = event.toJson().toString()
        sessions.forEach { socket ->
            // A client only receives events its scopes allow it to read.
            if (socket.accepts(event.type)) {
                runCatching { socket.send(payload) }
            }
        }
    }

    fun connectionCount(): Int = sessions.size

    private inner class EventSocket(
        handshakeRequest: NanoHTTPD.IHTTPSession,
        private val principal: AuthenticatedPrincipal,
    ) : NanoWSD.WebSocket(handshakeRequest) {

        fun accepts(type: com.opensim.gateway.core.models.GatewayEventType): Boolean =
            principal.has(requiredScopeFor(type))

        override fun onOpen() {
            sessions += this
            send(
                """
                {"type":"welcome","client":"${principal.clientId}","server_time":${System.currentTimeMillis()}}
                """.trimIndent(),
            )
        }

        override fun onClose(
            code: NanoWSD.WebSocketFrame.CloseCode?,
            reason: String?,
            initiatedByRemote: Boolean,
        ) {
            sessions -= this
        }

        override fun onMessage(message: NanoWSD.WebSocketFrame) {
            // Clients may only subscribe to a filter; the server never accepts
            // commands over the event socket.
            if (message.textPayload.contains("\"type\":\"ping\"")) {
                runCatching { send("""{"type":"pong","at":${System.currentTimeMillis()}}""") }
            }
        }

        override fun onPong(pong: NanoWSD.WebSocketFrame) = Unit
        override fun onException(exception: IOException) {
            sessions -= this
        }
    }
}

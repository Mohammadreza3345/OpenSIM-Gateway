package com.opensim.gateway.gateway

import java.net.URI

/**
 * Request-origin hardening for the embedded server.
 *
 * Two attacks matter for a gateway that is often reached at
 * `http://127.0.0.1:8443` or `http://192.168.1.20:8443`:
 *
 * - a web page in the owner's browser posting to the gateway (CSRF through a
 *   simple form or a sandboxed `null` origin);
 * - DNS rebinding, where an attacker's domain resolves to the phone's address
 *   so the browser considers the request same-origin.
 *
 * Both are rejected here by comparing the `Host` and `Origin` headers with the
 * address the server actually listens on. API clients (curl, SDKs, n8n) send no
 * `Origin` header at all and are unaffected.
 */
object HttpGuard {

    private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1", "[::1]")

    /**
     * @param headers lower-cased request headers
     * @param port the port this server is bound to
     * @param loopbackOnly true when the server only listens on loopback
     * @param secure true when the server speaks TLS, so only https origins match
     * @return a client-safe rejection reason, or null when the request may proceed
     */
    fun rejectReason(
        headers: Map<String, String>,
        port: Int,
        loopbackOnly: Boolean,
        secure: Boolean = false,
    ): String? {
        val hostHeader = headers["host"]?.trim().orEmpty()
        if (hostHeader.isEmpty()) return "A Host header is required."
        val host = hostName(hostHeader)
        if (host.isEmpty()) return "The Host header is malformed."
        if (loopbackOnly && host !in LOOPBACK) {
            return "This server only accepts requests addressed to loopback."
        }
        val origin = headers["origin"]?.trim() ?: return null
        if (origin.equals("null", ignoreCase = true)) return "Null origins are not allowed."
        val parsed = runCatching { URI(origin) }.getOrNull() ?: return "The Origin header is malformed."
        val expectedScheme = if (secure) "https" else "http"
        if (!parsed.scheme.equals(expectedScheme, ignoreCase = true)) return "This origin is not allowed."
        val originHost = parsed.host?.lowercase() ?: return "This origin is not allowed."
        val allowed = if (loopbackOnly) LOOPBACK else LOOPBACK + host
        if (originHost !in allowed) return "This origin is not allowed."
        if (parsed.port != -1 && parsed.port != port) return "This origin is not allowed."
        return null
    }

    /** Extracts the host part of a `Host` header, keeping IPv6 brackets. */
    fun hostName(hostHeader: String): String {
        val value = hostHeader.trim().lowercase()
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            return if (end > 0) value.substring(0, end + 1) else value
        }
        return value.substringBefore(':')
    }
}

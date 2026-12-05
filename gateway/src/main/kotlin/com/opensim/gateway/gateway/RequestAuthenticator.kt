package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.security.AuthenticatedPrincipal

/**
 * The single authentication entry point for the embedded HTTP server.
 *
 * Two credentials exist:
 *
 * - `Authorization: Bearer osg_<prefix>_<secret>` for API clients, checked
 *   against the stored SHA-256 digest, scope list, expiry and revocation;
 * - the `osg_session` cookie from the web panel, which requires the
 *   `X-OSG-CSRF` header on every state-changing request.
 *
 * Living in the gateway module (not in the Android app) means the same code that
 * runs on the phone is exercised by the JVM integration tests.
 */
class RequestAuthenticator(private val auth: AuthService) {

    suspend fun authenticate(request: HttpRequestContext): ApiResult<AuthenticatedPrincipal> {
        val bearer = bearerToken(request)
        if (!bearer.isNullOrBlank()) {
            return auth.authenticateApiKey(bearer)
        }
        val token = sessionToken(request)
        val principal = auth.sessionPrincipal(token)
            ?: return ApiResult.Failure(ApiError.unauthorized("Provide an API key or sign in to the web panel."))
        val stateChanging = request.method != HttpMethod.GET && request.method != HttpMethod.OPTIONS
        if (stateChanging && !auth.validateCsrf(token, request.header(CSRF_HEADER))) {
            return ApiResult.Failure(
                ApiError(
                    code = "csrf_failed",
                    message = "A valid $CSRF_HEADER header is required for state-changing requests.",
                    httpStatus = 403,
                ),
            )
        }
        return ApiResult.Success(principal)
    }

    /** API-key-only authentication, used for the WebSocket handshake. */
    suspend fun authenticateApiKey(request: HttpRequestContext): ApiResult<AuthenticatedPrincipal> {
        val bearer = bearerToken(request) ?: return ApiResult.Failure(ApiError.unauthorized())
        return auth.authenticateApiKey(bearer)
    }

    private fun bearerToken(request: HttpRequestContext): String? {
        val header = request.header("authorization") ?: return null
        if (!header.startsWith("Bearer ", ignoreCase = true)) return null
        return header.substring(7).trim().takeIf { it.isNotEmpty() }
    }

    companion object {
        const val CSRF_HEADER = "x-osg-csrf"

        fun sessionToken(request: HttpRequestContext): String? {
            val cookie = request.header("cookie") ?: return null
            return cookie.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith(SESSION_COOKIE) }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }

        const val SESSION_COOKIE = "osg_session="
    }
}

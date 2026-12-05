package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.security.Scope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A router that mirrors the production security shape (anonymous health check,
 * scoped endpoints, session-only endpoints, CSRF, JSON validation) without
 * needing a Room database. Used by the socket-level integration tests.
 */
internal fun buildTestRouter(auth: AuthService): Router {
    val authenticator = RequestAuthenticator(auth)
    val router = Router { request -> authenticator.authenticate(request) }

    router.get("/health", emptySet()) {
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("status", "ok") }))
    }

    router.get("/device/status", setOf(Scope.DEVICE_READ)) {
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("status", "running") }))
    }

    router.post("/sms/send", setOf(Scope.SMS_SEND)) { request ->
        val json = request.bodyJson()
            ?: return@post HttpResponse.error(422, ApiError.validation("A JSON body is required."))
        val to = json.string("to")
            ?: return@post HttpResponse.error(422, ApiError.validation("to is required.", "to"))
        val message = json.string("message")
            ?: return@post HttpResponse.error(422, ApiError.validation("message is required.", "message"))
        HttpResponse.json(
            202,
            successEnvelope(
                buildJsonObject {
                    put("id", "sms_test")
                    put("status", "QUEUED")
                    put("to", to)
                    put("length", message.length)
                },
            ),
        )
    }

    router.get("/admin/audit", setOf(Scope.ADMIN)) {
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("items", "[]") }))
    }

    router.get("/session/only", emptySet(), sessionOnly = true) {
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("client", "web-panel") }))
    }

    router.delete("/messages/{id}", setOf(Scope.SMS_MANAGE)) { request ->
        HttpResponse.json(
            200,
            successEnvelope(buildJsonObject { put("deleted", request.param("id")) }),
        )
    }

    router.post("/auth/login", emptySet()) { request ->
        val json = request.bodyJson()
            ?: return@post HttpResponse.error(422, ApiError.validation("A JSON body is required."))
        val password = json.string("password")
            ?: return@post HttpResponse.error(422, ApiError.validation("password is required.", "password"))
        when (val result = auth.login(password.toCharArray(), request.remoteAddress)) {
            is ApiResult.Failure -> HttpResponse.error(result.error.httpStatus, result.error)
            is ApiResult.Success -> HttpResponse.json(
                200,
                successEnvelope(
                    buildJsonObject {
                        put("csrf_token", result.value.csrfToken)
                        put("expires_at", result.value.expiresAt)
                    },
                ),
                extraHeaders = mapOf(
                    "Set-Cookie" to
                        "${RequestAuthenticator.SESSION_COOKIE}${result.value.token}; HttpOnly; SameSite=Strict; Path=/",
                ),
            )
        }
    }

    router.post("/auth/logout", emptySet(), sessionOnly = true) { request ->
        auth.logout(RequestAuthenticator.sessionToken(request))
        HttpResponse.json(200, successEnvelope(buildJsonObject { put("logged_out", true) }))
    }

    return router
}

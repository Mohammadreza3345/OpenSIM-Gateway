package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import com.opensim.gateway.core.security.Scope

/**
 * Minimal path router with declarative scope requirements.
 *
 * Authentication is resolved once per request, only when a matched route needs
 * it, so the public health endpoint stays anonymous while everything else is
 * protected by an API key or a web session.
 */
class Router(
    private val authenticator: suspend (HttpRequestContext) -> ApiResult<AuthenticatedPrincipal>,
) {

    class Route(
        val method: HttpMethod,
        val template: String,
        val scopes: Set<Scope>,
        val sessionOnly: Boolean = false,
        val handler: suspend (HttpRequestContext) -> HttpResponse,
    ) {
        val segments: List<String> = template.trim('/').split('/')

        fun match(path: String): Map<String, String>? {
            val actual = path.trim('/').split('/').filter { it.isNotEmpty() }
            val expected = segments.filter { it.isNotEmpty() }
            if (actual.size != expected.size) return null
            val params = mutableMapOf<String, String>()
            for ((index, part) in expected.withIndex()) {
                if (part.startsWith("{") && part.endsWith("}")) {
                    params[part.substring(1, part.length - 1)] = actual[index]
                } else if (!part.equals(actual[index], ignoreCase = true)) {
                    return null
                }
            }
            return params
        }
    }

    private val routes = mutableListOf<Route>()

    fun add(
        method: HttpMethod,
        template: String,
        scopes: Set<Scope> = emptySet(),
        sessionOnly: Boolean = false,
        handler: suspend (HttpRequestContext) -> HttpResponse,
    ) {
        routes += Route(method, template, scopes, sessionOnly, handler)
    }

    fun get(
        template: String,
        scopes: Set<Scope>,
        sessionOnly: Boolean = false,
        handler: suspend (HttpRequestContext) -> HttpResponse,
    ) = add(HttpMethod.GET, template, scopes, sessionOnly, handler)

    fun post(
        template: String,
        scopes: Set<Scope>,
        sessionOnly: Boolean = false,
        handler: suspend (HttpRequestContext) -> HttpResponse,
    ) = add(HttpMethod.POST, template, scopes, sessionOnly, handler)

    fun patch(
        template: String,
        scopes: Set<Scope>,
        sessionOnly: Boolean = false,
        handler: suspend (HttpRequestContext) -> HttpResponse,
    ) = add(HttpMethod.PATCH, template, scopes, sessionOnly, handler)

    fun delete(
        template: String,
        scopes: Set<Scope>,
        sessionOnly: Boolean = false,
        handler: suspend (HttpRequestContext) -> HttpResponse,
    ) = add(HttpMethod.DELETE, template, scopes, sessionOnly, handler)

    suspend fun dispatch(request: HttpRequestContext): HttpResponse {
        var pathMatched = false
        var allowedMethods = mutableSetOf<String>()
        for (route in routes) {
            val params = route.match(request.path) ?: continue
            pathMatched = true
            allowedMethods += route.method.name
            if (route.method != request.method) continue

            val contextual = request.copy(pathParams = params)
            if (route.scopes.isNotEmpty() || route.sessionOnly) {
                when (val auth = authenticator(contextual)) {
                    is ApiResult.Failure -> return HttpResponse.error(auth.error.httpStatus, auth.error)
                    is ApiResult.Success -> {
                        val principal = auth.value
                        if (route.sessionOnly && !principal.viaSession) {
                            return HttpResponse.error(403, ApiError.forbidden("web session"))
                        }
                        val missing = route.scopes.firstOrNull { !principal.has(it) }
                        if (missing != null) {
                            return HttpResponse.error(403, ApiError.forbidden(missing.wireName))
                        }
                        return try {
                            route.handler(contextual.copy(principal = principal))
                        } catch (e: Exception) {
                            // Exception text can contain SQL, paths or message bodies,
                            // so clients only get the generic error.
                            HttpResponse.error(500, ApiError.internal())
                        }
                    }
                }
            }
            return try {
                route.handler(contextual)
            } catch (e: Exception) {
                HttpResponse.error(500, ApiError.internal())
            }
        }
        if (pathMatched) {
            return HttpResponse.error(
                405,
                ApiError(
                    code = "method_not_allowed",
                    message = "Allowed methods: ${allowedMethods.sorted().joinToString(", ")}",
                    httpStatus = 405,
                ),
            )
        }
        return HttpResponse.error(404, ApiError.notFound("Endpoint"))
    }
}

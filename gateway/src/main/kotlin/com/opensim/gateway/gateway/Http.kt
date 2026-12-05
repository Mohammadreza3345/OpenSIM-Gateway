package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import kotlinx.serialization.json.JsonObject
import java.io.InputStream

enum class HttpMethod { GET, POST, PATCH, DELETE, PUT, OPTIONS }

/** Everything a route handler may look at. */
data class HttpRequestContext(
    val method: HttpMethod,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: String,
    val remoteAddress: String,
    val pathParams: Map<String, String> = emptyMap(),
    val principal: AuthenticatedPrincipal? = null,
) {
    fun bodyJson(): JsonObject? = if (body.isBlank()) null else parseJsonObject(body)
    fun header(name: String): String? = headers[name.lowercase()]
    fun queryInt(name: String, default: Int): Int = query[name]?.toIntOrNull() ?: default
    fun queryLong(name: String, default: Long): Long = query[name]?.toLongOrNull() ?: default
    fun param(name: String): String = pathParams[name].orEmpty()
}

sealed class HttpResponse {
    abstract val status: Int
    abstract val contentType: String
    abstract val headers: Map<String, String>

    data class Bytes(
        override val status: Int,
        override val contentType: String,
        val bytes: ByteArray,
        override val headers: Map<String, String> = emptyMap(),
    ) : HttpResponse()

    data class Stream(
        override val status: Int,
        override val contentType: String,
        val stream: InputStream,
        val contentLength: Long = -1,
        override val headers: Map<String, String> = emptyMap(),
    ) : HttpResponse()

    companion object {
        fun json(status: Int, payload: JsonObject, extraHeaders: Map<String, String> = emptyMap()): HttpResponse =
            Bytes(
                status = status,
                contentType = "application/json; charset=utf-8",
                bytes = JsonCodec.encodeToString(JsonObject.serializer(), payload).toByteArray(Charsets.UTF_8),
                headers = extraHeaders + mapOf(
                    "Cache-Control" to "no-store",
                    "X-Content-Type-Options" to "nosniff",
                ),
            )

        fun error(status: Int, error: ApiError): HttpResponse = json(status, errorEnvelope(error))

        fun text(status: Int, body: String, contentType: String = "text/plain; charset=utf-8"): HttpResponse =
            Bytes(status, contentType, body.toByteArray(Charsets.UTF_8))

        fun binary(status: Int, contentType: String, bytes: ByteArray, filename: String? = null): HttpResponse {
            val headers = if (filename != null) {
                mapOf("Content-Disposition" to "attachment; filename=\"$filename\"")
            } else {
                emptyMap()
            }
            return Bytes(status, contentType, bytes, headers)
        }

        val unauthorized: HttpResponse
            get() = error(401, ApiError.unauthorized())
    }
}

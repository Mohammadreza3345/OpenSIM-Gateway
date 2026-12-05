package com.opensim.gateway.core.common

/**
 * Explicit result type used across OpenSIM Gateway.
 *
 * The gateway never reports success for an operation the device did not
 * actually accept, therefore every boundary returns either a [Success] with a
 * real value or a [Failure] carrying a machine readable code.
 */
sealed interface ApiResult<out T> {

    data class Success<T>(val value: T) : ApiResult<T>

    data class Failure(val error: ApiError) : ApiResult<Nothing>

    val isSuccess: Boolean
        get() = this is Success

    fun valueOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): ApiError? = (this as? Failure)?.error
}

/**
 * @param code stable machine readable identifier, e.g. `capability_unsupported`
 * @param message short human readable description, already safe for clients
 * @param httpStatus status used by the REST layer
 */
data class ApiError(
    val code: String,
    val message: String,
    val httpStatus: Int = 400,
    val details: Map<String, String> = emptyMap(),
) {
    companion object {
        fun unsupported(what: String) = ApiError(
            code = "capability_unsupported",
            message = "$what is not supported on this device or by the current build.",
            httpStatus = 501,
        )

        fun notFound(what: String) = ApiError(
            code = "not_found",
            message = "$what was not found.",
            httpStatus = 404,
        )

        fun unauthorized(reason: String = "Authentication is required.") = ApiError(
            code = "unauthorized",
            message = reason,
            httpStatus = 401,
        )

        fun forbidden(scope: String) = ApiError(
            code = "insufficient_scope",
            message = "The presented credential lacks the required scope: $scope",
            httpStatus = 403,
        )

        fun validation(message: String, field: String? = null) = ApiError(
            code = "validation_error",
            message = message,
            httpStatus = 422,
            details = if (field != null) mapOf("field" to field) else emptyMap(),
        )

        fun rateLimited(retryAfterSeconds: Long) = ApiError(
            code = "rate_limited",
            message = "Too many requests. Retry after ${retryAfterSeconds}s.",
            httpStatus = 429,
            details = mapOf("retry_after_seconds" to retryAfterSeconds.toString()),
        )

        fun conflict(message: String) = ApiError(code = "conflict", message = message, httpStatus = 409)

        fun internal(message: String = "Unexpected internal error.") =
            ApiError(code = "internal_error", message = message, httpStatus = 500)
    }
}

inline fun <T, R> ApiResult<T>.map(transform: (T) -> R): ApiResult<R> = when (this) {
    is ApiResult.Success -> ApiResult.Success(transform(value))
    is ApiResult.Failure -> this
}

inline fun <T> ApiResult<T>.onSuccess(action: (T) -> Unit): ApiResult<T> {
    if (this is ApiResult.Success) action(value)
    return this
}

inline fun <T> ApiResult<T>.onFailure(action: (ApiError) -> Unit): ApiResult<T> {
    if (this is ApiResult.Failure) action(error)
    return this
}

inline fun <T> apiRun(block: () -> T): ApiResult<T> = try {
    ApiResult.Success(block())
} catch (e: ApiException) {
    ApiResult.Failure(e.error)
} catch (e: Exception) {
    ApiResult.Failure(ApiError.internal(e.message ?: e::class.java.simpleName))
}

/** Thrown by lower layers that already know the exact [ApiError] to surface. */
class ApiException(val error: ApiError, cause: Throwable? = null) : Exception(error.message, cause)

package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import com.opensim.gateway.core.common.ApiResult
import com.opensim.gateway.core.common.Redactor
import com.opensim.gateway.core.database.AdminAccountEntity
import com.opensim.gateway.core.database.ApiClientEntity
import com.opensim.gateway.core.database.ApiKeyEntity
import com.opensim.gateway.core.database.AuditEntity
import com.opensim.gateway.core.database.SecurityDao
import com.opensim.gateway.core.security.ApiKeyHasher
import com.opensim.gateway.core.security.AuthenticatedPrincipal
import com.opensim.gateway.core.security.PasswordHasher
import com.opensim.gateway.core.security.Scope
import java.util.concurrent.ConcurrentHashMap

/**
 * Authentication.
 *
 * Two credential types exist:
 * - API keys (`osg_<prefix>_<secret>`) for programmatic clients, stored only as
 *   SHA-256 digests, with explicit scopes and optional expiry;
 * - a web-panel session created by the single local administrator account.
 *
 * There is no default password: until the owner completes onboarding the
 * administrator account does not exist and every authenticated route fails.
 */
class AuthService(
    private val security: SecurityDao,
    private val clock: GatewayClock,
) {

    private data class Session(val token: String, val createdAt: Long, val expiresAt: Long, val csrfToken: String)

    private val sessions = ConcurrentHashMap<String, Session>()
    private val keyLimiters = ConcurrentHashMap<String, RateLimiter>()

    val loginThrottle = LoginThrottle(clock = clock)

    // ---- bootstrap -------------------------------------------------------

    suspend fun hasAdministrator(): Boolean = security.admin() != null

    suspend fun createAdministrator(password: CharArray): ApiResult<Unit> {
        if (hasAdministrator()) {
            return ApiResult.Failure(ApiError.conflict("An administrator already exists."))
        }
        if (password.size < MIN_PASSWORD_LENGTH) {
            return ApiResult.Failure(
                ApiError.validation(
                    "Password must be at least $MIN_PASSWORD_LENGTH characters.",
                    field = "password",
                ),
            )
        }
        val hash = PasswordHasher.hash(password)
        security.upsertAdmin(AdminAccountEntity(passwordHash = hash, createdAt = clock.now()))
        audit("owner", "admin.created", null, null)
        return ApiResult.Success(Unit)
    }

    suspend fun changeAdministratorPassword(current: CharArray, next: CharArray): ApiResult<Unit> {
        val account = security.admin() ?: return ApiResult.Failure(ApiError.unauthorized("No administrator exists."))
        if (!PasswordHasher.verify(current, account.passwordHash)) {
            return ApiResult.Failure(ApiError.unauthorized("Current password is incorrect."))
        }
        if (next.size < MIN_PASSWORD_LENGTH) {
            return ApiResult.Failure(
                ApiError.validation("Password must be at least $MIN_PASSWORD_LENGTH characters.", field = "new_password"),
            )
        }
        security.upsertAdmin(account.copy(passwordHash = PasswordHasher.hash(next)))
        sessions.clear()
        audit("owner", "admin.password_changed", null, null)
        return ApiResult.Success(Unit)
    }

    // ---- web session -----------------------------------------------------

    data class SessionTicket(val token: String, val csrfToken: String, val expiresAt: Long)

    suspend fun login(password: CharArray, remoteAddress: String?): ApiResult<SessionTicket> {
        if (loginThrottle.isLocked()) {
            return ApiResult.Failure(
                ApiError(
                    code = "login_locked",
                    message = "Too many failed attempts. Try again in ${loginThrottle.lockRemainingSeconds()}s.",
                    httpStatus = 429,
                ),
            )
        }
        val account = security.admin()
        if (account == null) {
            return ApiResult.Failure(
                ApiError(
                    code = "not_initialized",
                    message = "The gateway has no administrator yet. Complete onboarding in the Android app.",
                    httpStatus = 409,
                ),
            )
        }
        if (!PasswordHasher.verify(password, account.passwordHash)) {
            loginThrottle.recordFailure()
            audit("anonymous", "admin.login_failed", null, remoteAddress)
            return ApiResult.Failure(ApiError.unauthorized("Invalid password."))
        }
        loginThrottle.recordSuccess()
        val now = clock.now()
        val token = com.opensim.gateway.core.common.Ids.newSecret(32)
        val csrf = com.opensim.gateway.core.common.Ids.newSecret(16)
        val expiresAt = now + SESSION_TTL_MILLIS
        sessions[token] = Session(token, now, expiresAt, csrf)
        audit("owner", "admin.login", null, remoteAddress)
        return ApiResult.Success(SessionTicket(token, csrf, expiresAt))
    }

    fun logout(token: String?) {
        if (token != null) sessions.remove(token)
    }

    fun sessionPrincipal(token: String?): AuthenticatedPrincipal? {
        if (token == null) return null
        val session = sessions[token] ?: return null
        if (clock.now() > session.expiresAt) {
            sessions.remove(token)
            return null
        }
        return AuthenticatedPrincipal(
            clientId = "web-panel",
            clientName = "Web panel administrator",
            scopes = Scope.all(),
            viaSession = true,
        )
    }

    fun csrfTokenFor(token: String?): String? = token?.let { sessions[it]?.csrfToken }

    fun validateCsrf(token: String?, presented: String?): Boolean {
        val expected = csrfTokenFor(token) ?: return false
        return presented != null && expected == presented
    }

    // ---- API keys --------------------------------------------------------

    suspend fun authenticateApiKey(rawKey: String?): ApiResult<AuthenticatedPrincipal> {
        if (rawKey.isNullOrBlank()) return ApiResult.Failure(ApiError.unauthorized())
        val parsed = parseKey(rawKey)
            ?: return ApiResult.Failure(ApiError.unauthorized("Malformed API key."))
        val record = security.findByPrefix(parsed.first)
            ?: return ApiResult.Failure(ApiError.unauthorized("Unknown API key."))
        if (record.revokedAt != null) return ApiResult.Failure(ApiError.unauthorized("This API key was revoked."))
        val expiresAt = record.expiresAt
        if (expiresAt != null && expiresAt < clock.now()) {
            return ApiResult.Failure(ApiError.unauthorized("This API key has expired."))
        }
        if (!ApiKeyHasher.matches(parsed.second, record.secretHash)) {
            return ApiResult.Failure(ApiError.unauthorized("Invalid API key."))
        }
        val limiter = keyLimiters.getOrPut(record.id) {
            RateLimiter(capacity = 60, refillPerSecond = 1.0, clock = clock)
        }
        if (!limiter.tryAcquire()) {
            return ApiResult.Failure(ApiError.rateLimited(limiter.retryAfterSeconds()))
        }
        security.touchKey(record.id, clock.now())
        return ApiResult.Success(
            AuthenticatedPrincipal(
                clientId = record.clientId,
                clientName = record.id,
                scopes = Scope.parseAll(record.scopes),
                viaSession = false,
            ),
        )
    }

    suspend fun createApiKey(
        clientName: String,
        scopes: Set<Scope>,
        expiresAt: Long?,
    ): ApiResult<Pair<String, ApiKeyEntity>> {
        val name = clientName.trim()
        if (name.isEmpty()) {
            return ApiResult.Failure(ApiError.validation("Client name is required.", field = "name"))
        }
        if (scopes.isEmpty()) {
            return ApiResult.Failure(ApiError.validation("At least one scope is required.", field = "scopes"))
        }
        val now = clock.now()
        val client = ApiClientEntity(id = com.opensim.gateway.core.common.Ids.newId("client"), name = name, createdAt = now)
        val material = com.opensim.gateway.core.common.Ids.newApiKey()
        val record = ApiKeyEntity(
            id = com.opensim.gateway.core.common.Ids.newId("key"),
            clientId = client.id,
            prefix = material.prefix,
            secretHash = ApiKeyHasher.hash(material.secret),
            scopes = scopes.joinToString(",") { it.wireName },
            createdAt = now,
            expiresAt = expiresAt,
        )
        security.upsertClient(client)
        security.upsertKey(record)
        audit("owner", "api_key.created", "client=${client.name}; scopes=${record.scopes}", null)
        // The plaintext key is returned once and never stored.
        return ApiResult.Success(material.displayValue to record)
    }

    suspend fun revokeApiKey(id: String): ApiResult<Unit> {
        security.revokeKey(id, clock.now())
        audit("owner", "api_key.revoked", "key=${Redactor.identifier(id)}", null)
        return ApiResult.Success(Unit)
    }

    suspend fun revokeClient(clientId: String): ApiResult<Unit> {
        security.clients().filter { it.id == clientId }.forEach { client ->
            security.upsertClient(client.copy(revokedAt = clock.now()))
        }
        security.allKeys().filter { it.clientId == clientId && it.revokedAt == null }.forEach {
            security.revokeKey(it.id, clock.now())
        }
        return ApiResult.Success(Unit)
    }

    suspend fun audit(actor: String, action: String, detail: String?, remoteAddress: String?) {
        security.audit(
            AuditEntity(
                at = clock.now(),
                actor = actor,
                action = action,
                detail = detail?.let { Redactor.text(it) },
                remoteAddress = remoteAddress,
            ),
        )
    }

    companion object {
        const val MIN_PASSWORD_LENGTH = 10
        const val SESSION_TTL_MILLIS = 12 * 60 * 60 * 1000L

        /** Splits `osg_<prefix>_<secret>` into its parts. */
        fun parseKey(raw: String): Pair<String, String>? {
            val parts = raw.trim().split('_')
            if (parts.size != 3 || parts[0] != "osg") return null
            if (parts[1].isEmpty() || parts[2].isEmpty()) return null
            return parts[1] to parts[2]
        }
    }
}

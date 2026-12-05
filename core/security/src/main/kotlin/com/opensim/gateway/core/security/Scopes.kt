package com.opensim.gateway.core.security

/**
 * Permission scopes for API clients.
 *
 * Remote call control and recording export require their own independent
 * scopes, so a client that may send SMS can never dial a number or download a
 * recording by accident.
 */
enum class Scope(val wireName: String) {
    DEVICE_READ("device:read"),
    SMS_READ("sms:read"),
    SMS_SEND("sms:send"),
    SMS_MANAGE("sms:manage"),
    CALLS_READ("calls:read"),
    CALLS_CONTROL("calls:control"),
    CONTACTS_READ("contacts:read"),
    CONTACTS_WRITE("contacts:write"),
    RECORDINGS_READ("recordings:read"),
    RECORDINGS_MANAGE("recordings:manage"),
    AUTOMATIONS_MANAGE("automations:manage"),
    WEBHOOKS_MANAGE("webhooks:manage"),
    SETTINGS_MANAGE("settings:manage"),
    ADMIN("admin"),
    ;

    companion object {
        fun parseAll(raw: String?): Set<Scope> {
            if (raw.isNullOrBlank()) return emptySet()
            return raw.split(',', ' ')
                .mapNotNull { token -> entries.firstOrNull { it.wireName.equals(token.trim(), true) } }
                .toSet()
        }

        fun all(): Set<Scope> = entries.toSet()
    }
}

/** A credential presented on an incoming request, already validated. */
data class AuthenticatedPrincipal(
    val clientId: String,
    val clientName: String,
    val scopes: Set<Scope>,
    val viaSession: Boolean,
) {
    fun has(scope: Scope): Boolean = scopes.contains(Scope.ADMIN) || scopes.contains(scope)
    fun hasAny(vararg required: Scope): Boolean = required.all { has(it) }
}

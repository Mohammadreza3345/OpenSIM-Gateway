package com.opensim.gateway.core.common

/**
 * Redaction helpers.
 *
 * OpenSIM Gateway handles private communications, so every log line and every
 * audit record goes through these helpers before it is written. Message bodies
 * and message authentication codes are never persisted in logs at all.
 */
object Redactor {

    private val phoneLike = Regex("\\+?\\d{7,15}")
    private val bearerLike = Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]+")
    private val apiKeyLike = Regex("osg_[a-z0-9]{6}_[0-9a-f]{8,}")
    private val otpLike = Regex("\\b\\d{4,8}\\b")

    fun phone(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val digits = value.filter { it.isDigit() }
        if (digits.length <= 4) return "***"
        return "***" + digits.takeLast(4)
    }

    /** Masks the tail of an id such as an API key prefix. */
    fun identifier(value: String?): String {
        if (value.isNullOrBlank()) return ""
        return if (value.length <= 6) "***" else value.take(6) + "***"
    }

    /**
     * Best effort scrubbing for free-form text such as exception messages.
     * Callers must still avoid putting message bodies into logs.
     */
    fun text(value: String?): String {
        if (value.isNullOrBlank()) return ""
        var out = value
        out = bearerLike.replace(out, "Bearer ***")
        out = apiKeyLike.replace(out, "osg_***")
        out = phoneLike.replace(out) { m -> phone(m.value) }
        out = otpLike.replace(out, "****")
        return out
    }

    /** Never log a full inbound message body; this keeps only the shape. */
    fun messagePreview(body: String?): String = when {
        body.isNullOrEmpty() -> ""
        else -> "[redacted ${body.length} chars]"
    }
}

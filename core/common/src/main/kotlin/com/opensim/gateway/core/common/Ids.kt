package com.opensim.gateway.core.common

import java.security.SecureRandom

/**
 * Identifier and secret generation.
 *
 * Ids are prefixed so that logs and API responses stay readable
 * (`sms_...`, `call_...`). All randomness comes from [SecureRandom].
 */
object Ids {

    private val random = SecureRandom()
    private const val ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"

    fun newId(prefix: String): String = "${prefix}_${base32(16)}"

    /** URL-safe random secret with [bytes] bytes of entropy, hex encoded. */
    fun newSecret(bytes: Int = 32): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return buf.toHex()
    }

    fun newApiKey(): ApiKeyMaterial {
        val prefix = base32(6)
        val secret = newSecret(32)
        return ApiKeyMaterial(prefix = prefix, secret = secret, displayValue = "osg_${prefix}_$secret")
    }

    private fun base32(length: Int): String {
        val sb = StringBuilder(length)
        repeat(length) { sb.append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }
}

data class ApiKeyMaterial(val prefix: String, val secret: String, val displayValue: String)

fun ByteArray.toHex(): String {
    val out = StringBuilder(size * 2)
    for (b in this) out.append("%02x".format(b))
    return out.toString()
}

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "hex string must have even length" }
    return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

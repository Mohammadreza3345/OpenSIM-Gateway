package com.opensim.gateway.core.security

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import com.opensim.gateway.core.common.toHex
import com.opensim.gateway.core.common.hexToBytes

/**
 * Password hashing for the web panel administrator account.
 *
 * PBKDF2-HMAC-SHA256 with a per-account salt. The iteration count is stored in
 * the encoded hash so it can be raised later without invalidating accounts.
 */
object PasswordHasher {

    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 210_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    fun hash(password: CharArray): String {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val derived = derive(password, salt, ITERATIONS)
        return "pbkdf2_sha256$$ITERATIONS$${salt.toHex()}$${derived.toHex()}"
    }

    fun verify(password: CharArray, encoded: String?): Boolean {
        if (encoded.isNullOrBlank()) return false
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2_sha256") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { parts[2].hexToBytes() }.getOrNull() ?: return false
        val expected = runCatching { parts[3].hexToBytes() }.getOrNull() ?: return false
        val actual = derive(password, salt, iterations)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * API keys are stored only as SHA-256 digests; the plaintext value is shown to
 * the owner exactly once at creation time and can never be recovered.
 */
object ApiKeyHasher {

    fun hash(secret: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(secret.toByteArray())
        return digest.toHex()
    }

    fun matches(candidateSecret: String, storedHash: String?): Boolean {
        if (storedHash.isNullOrBlank()) return false
        val candidate = hash(candidateSecret).hexToBytes()
        val stored = runCatching { storedHash.hexToBytes() }.getOrNull() ?: return false
        return MessageDigest.isEqual(candidate, stored)
    }
}

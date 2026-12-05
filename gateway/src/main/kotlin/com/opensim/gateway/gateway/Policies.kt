package com.opensim.gateway.gateway

/**
 * Write policy for the settings table.
 *
 * Only keys the HTTP API is allowed to own can be written through `PATCH
 * /settings`. Everything else (queue state, opt-out list, send counters,
 * onboarding flags) is owned by a dedicated endpoint or by the app, so a
 * compromised settings token cannot switch the server onto the LAN, raise the
 * sending limits without a trace, or clear the opt-out list that protects real
 * people from unwanted messages.
 */
object SettingsPolicy {

    const val KEY_HOURLY_LIMIT = "limits.hourly"
    const val KEY_DAILY_LIMIT = "limits.daily"
    const val KEY_PORT = "server.port"
    const val KEY_ALLOW_LAN = "server.allow_lan"
    const val KEY_AUTOMATION_ENABLED = "automation.enabled"

    private val integers = mapOf(
        KEY_HOURLY_LIMIT to 1..1_000,
        KEY_DAILY_LIMIT to 1..10_000,
        KEY_PORT to 1024..65_535,
    )

    private val booleans = setOf(KEY_ALLOW_LAN, KEY_AUTOMATION_ENABLED)

    val writableKeys: Set<String> = integers.keys + booleans

    /** @return an error message when the key/value pair must not be written. */
    fun validate(key: String, value: String): String? {
        if (key !in writableKeys) return "This setting cannot be changed over the API."
        if (integers.containsKey(key)) {
            val number = value.trim().toIntOrNull() ?: return "This setting must be an integer."
            val range = integers.getValue(key)
            if (number !in range) return "This setting must be between ${range.first} and ${range.last}."
            return null
        }
        if (key in booleans) {
            return if (value.trim().equals("true", true) || value.trim().equals("false", true)) {
                null
            } else {
                "This setting must be true or false."
            }
        }
        return null
    }
}

/**
 * Emergency numbers that a remote client may never dial.
 *
 * The list is deliberately broad and prefix-aware: a wrong "not an emergency
 * number" answer places a real emergency call from someone's phone.
 */
object EmergencyNumbers {

    private val exact = setOf(
        "112", "911", "110", "115", "125", "000", "999", "102", "101", "100",
        "119", "118", "117", "116", "113", "114", "111", "108", "106", "105",
    )

    private val prefixes = listOf("08", "19")

    fun isEmergency(address: String): Boolean {
        val digits = address.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        if (digits in exact) return true
        return prefixes.any { digits.startsWith(it) && digits.length <= 5 }
    }
}

/**
 * `{{placeholder}}` rendering for message templates.
 *
 * Missing placeholders are left untouched (visible to the operator) instead of
 * silently becoming an empty string, and unknown placeholders never fail the
 * request. Rendering is pure and unit-tested.
 */
object TemplateRenderer {

    private val TOKEN = Regex("\\{\\{\\s*([A-Za-z0-9_.-]{1,40})\\s*}}")
    const val MAX_TEMPLATE_CHARS = 2_000

    fun render(template: String, variables: Map<String, String>): String {
        if (template.isEmpty() || variables.isEmpty()) return template
        return TOKEN.replace(template) { match ->
            val key = match.groupValues[1]
            variables[key] ?: variables[key.lowercase()] ?: match.value
        }
    }

    fun placeholders(template: String): Set<String> =
        TOKEN.findAll(template).map { it.groupValues[1] }.toSet()
}

/**
 * Encrypted backup envelope.
 *
 * `OSGB1` magic · PBKDF2-SHA256 salt (16 bytes) · AES-GCM IV (12 bytes) ·
 * ciphertext+tag. The passphrase never leaves the caller; a wrong passphrase or
 * a modified file fails the GCM tag and returns null instead of partial data.
 */
object BackupCodec {

    private const val MAGIC = "OSGB1"
    private const val ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    fun encrypt(plaintext: ByteArray, passphrase: CharArray): ByteArray {
        val salt = ByteArray(SALT_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val key = deriveKey(passphrase, salt)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(TAG_BITS, iv),
        )
        val ciphertext = cipher.doFinal(plaintext)
        return MAGIC.toByteArray(Charsets.US_ASCII) + salt + iv + ciphertext
    }

    fun decrypt(envelope: ByteArray, passphrase: CharArray): ByteArray? {
        val header = MAGIC.length + SALT_BYTES + IV_BYTES
        if (envelope.size <= header) return null
        val magic = String(envelope.copyOfRange(0, MAGIC.length), Charsets.US_ASCII)
        if (magic != MAGIC) return null
        val salt = envelope.copyOfRange(MAGIC.length, MAGIC.length + SALT_BYTES)
        val iv = envelope.copyOfRange(MAGIC.length + SALT_BYTES, header)
        val ciphertext = envelope.copyOfRange(header, envelope.size)
        return runCatching {
            val key = deriveKey(passphrase, salt)
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.doFinal(ciphertext)
        }.getOrNull()
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)
        return try {
            javax.crypto.SecretKeyFactory
                .getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }
}

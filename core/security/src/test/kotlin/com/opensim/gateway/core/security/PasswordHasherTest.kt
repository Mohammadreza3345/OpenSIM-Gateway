package com.opensim.gateway.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordHasherTest {

    @Test
    fun hashIsSaltedAndVerifies() {
        val password = "correct horse battery".toCharArray()
        val first = PasswordHasher.hash(password)
        val second = PasswordHasher.hash(password)

        // A unique salt per hash means two encodings of the same password differ.
        assertNotEquals(first, second)
        assertTrue(PasswordHasher.verify(password, first))
        assertTrue(PasswordHasher.verify(password, second))
    }

    @Test
    fun wrongPasswordIsRejected() {
        val encoded = PasswordHasher.hash("right-password".toCharArray())
        assertFalse(PasswordHasher.verify("wrong-password".toCharArray(), encoded))
    }

    @Test
    fun malformedEncodingsAreRejectedWithoutThrowing() {
        assertFalse(PasswordHasher.verify("x".toCharArray(), null))
        assertFalse(PasswordHasher.verify("x".toCharArray(), ""))
        assertFalse(PasswordHasher.verify("x".toCharArray(), "not-a-hash"))
        assertFalse(PasswordHasher.verify("x".toCharArray(), "pbkdf2-sha256\$210000\$onlythree\$parts"))
    }

    @Test
    fun emptyPasswordStillProducesAHash() {
        val encoded = PasswordHasher.hash(CharArray(0))
        assertTrue(PasswordHasher.verify(CharArray(0), encoded))
        assertFalse(PasswordHasher.verify("a".toCharArray(), encoded))
    }
}

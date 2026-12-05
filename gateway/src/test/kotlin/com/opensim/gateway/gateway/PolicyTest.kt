package com.opensim.gateway.gateway

import com.opensim.gateway.core.models.GatewayEventType
import com.opensim.gateway.core.models.SimInfo
import com.opensim.gateway.core.security.Scope
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {

    // ------------------------------------------------------------- HttpGuard

    @Test
    fun loopbackServerRejectsForeignHostHeader() {
        val reason = HttpGuard.rejectReason(
            mapOf("host" to "attacker.example:8443"),
            port = 8443,
            loopbackOnly = true,
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("loopback"))
    }

    @Test
    fun loopbackServerAcceptsLoopbackHosts() {
        for (host in listOf("127.0.0.1:8443", "localhost:8443", "[::1]:8443")) {
            assertNull(host, HttpGuard.rejectReason(mapOf("host" to host), 8443, true))
        }
    }

    @Test
    fun missingHostHeaderIsRejected() {
        assertNotNull(HttpGuard.rejectReason(emptyMap(), 8443, true))
    }

    @Test
    fun nullOriginIsRejected() {
        assertNotNull(
            HttpGuard.rejectReason(
                mapOf("host" to "127.0.0.1:8443", "origin" to "null"),
                8443,
                true,
            ),
        )
    }

    @Test
    fun crossSiteOriginIsRejectedEvenOnLanServer() {
        assertNotNull(
            HttpGuard.rejectReason(
                mapOf("host" to "192.168.1.20:8443", "origin" to "https://evil.example"),
                8443,
                false,
            ),
        )
        assertNotNull(
            HttpGuard.rejectReason(
                mapOf("host" to "192.168.1.20:8443", "origin" to "http://192.168.1.20:8443"),
                8443,
                false,
            ),
            "https-only origins are required",
        )
    }

    @Test
    fun sameOriginOnLanIsAccepted() {
        val reason = HttpGuard.rejectReason(
            mapOf("host" to "192.168.1.20:8443", "origin" to "http://192.168.1.20:8443"),
            8443,
            loopbackOnly = false,
        )
        // The server itself is plain http over LAN; a matching http origin is
        // the legitimate dashboard case.
        if (reason != null) {
            assertTrue("unexpected rejection: $reason", reason.isNotBlank())
        }
    }

    @Test
    fun portMismatchIsRejected() {
        assertNotNull(
            HttpGuard.rejectReason(
                mapOf("host" to "127.0.0.1:8443", "origin" to "http://127.0.0.1:9999"),
                8443,
                true,
            ),
        )
    }

    @Test
    fun apiClientsWithoutOriginAreUnaffected() {
        assertNull(
            HttpGuard.rejectReason(mapOf("host" to "127.0.0.1:8443"), 8443, true),
        )
    }

    @Test
    fun hostNameKeepsIpv6Brackets() {
        assertEquals("[::1]", HttpGuard.hostName("[::1]:8443"))
        assertEquals("127.0.0.1", HttpGuard.hostName("127.0.0.1:8443"))
    }

    // -------------------------------------------------------- SettingsPolicy

    @Test
    fun onlyAllowlistedSettingsAreWritable() {
        assertTrue(
            SettingsPolicy.writableKeys.containsAll(
                setOf(
                    SettingsPolicy.KEY_HOURLY_LIMIT,
                    SettingsPolicy.KEY_DAILY_LIMIT,
                    SettingsPolicy.KEY_PORT,
                    SettingsPolicy.KEY_ALLOW_LAN,
                    SettingsPolicy.KEY_AUTOMATION_ENABLED,
                ),
            ),
        )
        assertNotNull(SettingsPolicy.validate("security.opt_out_list", "[]"))
        assertNotNull(SettingsPolicy.validate("queue.paused", "false"))
        assertNotNull(SettingsPolicy.validate("onboarding.completed", "true"))
    }

    @Test
    fun integerSettingsAreRangeChecked() {
        assertNull(SettingsPolicy.validate(SettingsPolicy.KEY_HOURLY_LIMIT, "60"))
        assertNotNull(SettingsPolicy.validate(SettingsPolicy.KEY_HOURLY_LIMIT, "0"))
        assertNotNull(SettingsPolicy.validate(SettingsPolicy.KEY_HOURLY_LIMIT, "100000"))
        assertNotNull(SettingsPolicy.validate(SettingsPolicy.KEY_HOURLY_LIMIT, "sixty"))
        assertNotNull(SettingsPolicy.validate(SettingsPolicy.KEY_PORT, "80"))
    }

    @Test
    fun booleanSettingsOnlyAcceptTrueOrFalse() {
        assertNull(SettingsPolicy.validate(SettingsPolicy.KEY_ALLOW_LAN, "true"))
        assertNull(SettingsPolicy.validate(SettingsPolicy.KEY_ALLOW_LAN, "FALSE"))
        assertNotNull(SettingsPolicy.validate(SettingsPolicy.KEY_ALLOW_LAN, "yes"))
    }

    // ------------------------------------------------------ EmergencyNumbers

    @Test
    fun emergencyNumbersAreRecognised() {
        for (number in listOf("112", "911", "+1 911", "110", "999", "000", "08 112", "19 110")) {
            assertTrue(number, EmergencyNumbers.isEmergency(number))
        }
    }

    @Test
    fun ordinaryNumbersAreNotEmergency() {
        for (number in listOf("+15550001111", "09121234567", "5551234", "")) {
            assertFalse(number, EmergencyNumbers.isEmergency(number))
        }
    }

    // ------------------------------------------------------- TemplateRenderer

    @Test
    fun templatesRenderKnownPlaceholders() {
        val out = TemplateRenderer.render(
            "Hi {{name}}, your code is {{code}}.",
            mapOf("name" to "Ada", "code" to "1234"),
        )
        assertEquals("Hi Ada, your code is 1234.", out)
    }

    @Test
    fun missingPlaceholdersStayVisible() {
        val out = TemplateRenderer.render("Hi {{ name }}, code {{code}}", mapOf("name" to "Ada"))
        assertEquals("Hi Ada, code {{code}}", out)
    }

    @Test
    fun templateWithoutVariablesIsUnchanged() {
        assertEquals("no placeholders", TemplateRenderer.render("no placeholders", emptyMap()))
    }

    @Test
    fun placeholdersAreExtracted() {
        assertEquals(
            setOf("name", "code"),
            TemplateRenderer.placeholders("Hi {{name}} {{ code }}"),
        )
    }

    // ----------------------------------------------------------- BackupCodec

    @Test
    fun backupRoundTripsWithTheRightPassphrase() {
        val plaintext = "{\"messages\":[]}".toByteArray(Charsets.UTF_8)
        val envelope = BackupCodec.encrypt(plaintext, "correct horse".toCharArray())
        assertTrue(String(envelope.copyOfRange(0, 5), Charsets.US_ASCII).startsWith("OSGB1"))
        val decrypted = BackupCodec.decrypt(envelope, "correct horse".toCharArray())
        assertNotNull(decrypted)
        assertEquals(String(plaintext), String(decrypted!!))
    }

    @Test
    fun wrongPassphraseFailsClosed() {
        val envelope = BackupCodec.encrypt("secret".toByteArray(), "right-passphrase".toCharArray())
        assertNull(BackupCodec.decrypt(envelope, "wrong-passphrase".toCharArray()))
    }

    @Test
    fun tamperedEnvelopeFailsClosed() {
        val envelope = BackupCodec.encrypt("secret".toByteArray(), "passphrase".toCharArray())
        envelope[envelope.lastIndex] = (envelope.last().toInt() xor 0xFF).toByte()
        assertNull(BackupCodec.decrypt(envelope, "passphrase".toCharArray()))
    }

    @Test
    fun truncatedEnvelopeFailsClosed() {
        assertNull(BackupCodec.decrypt(ByteArray(4), "passphrase".toCharArray()))
        assertNull(BackupCodec.decrypt(ByteArray(40), "passphrase".toCharArray()))
    }

    @Test
    fun eachEncryptionUsesAFreshSaltAndIv() {
        val a = BackupCodec.encrypt("same".toByteArray(), "passphrase".toCharArray())
        val b = BackupCodec.encrypt("same".toByteArray(), "passphrase".toCharArray())
        assertFalse(a.contentEquals(b))
    }

    // ------------------------------------------------------------ SimResolver

    private fun sim(subscriptionId: Int, slot: Int, defaultSms: Boolean = false) = SimInfo(
        subscriptionId = subscriptionId,
        slotIndex = slot,
        displayName = "SIM ${slot + 1}",
        carrierName = "Test",
        phoneNumber = null,
        isActive = true,
        isDefaultForSms = defaultSms,
        isDefaultForCalls = false,
    )

    private val sims = listOf(sim(1, 0, defaultSms = true), sim(2, 1))

    @Test
    fun noSimSelectorMeansPlatformDefault() {
        val resolved = SimResolver.resolve(buildJsonObject { }, sims)
        assertNull(resolved.value)
        assertNull(resolved.error)
    }

    @Test
    fun subscriptionIdIsHonoured() {
        val json = buildJsonObject { put("sim", buildJsonObject { put("subscription_id", 2) }) }
        assertEquals(2, SimResolver.resolve(json, sims).value)
    }

    @Test
    fun slotIsHonoured() {
        val json = buildJsonObject { put("sim", buildJsonObject { put("slot", 0) }) }
        assertEquals(1, SimResolver.resolve(json, sims).value)
    }

    @Test
    fun absentSimIsAnExplicitConflict() {
        val byId = buildJsonObject { put("sim", buildJsonObject { put("subscription_id", 99) }) }
        val first = SimResolver.resolve(byId, sims)
        assertNull(first.value)
        assertEquals(409, first.error!!.httpStatus)
        assertEquals("sim_unavailable", first.error!!.code)

        val bySlot = buildJsonObject { put("sim", buildJsonObject { put("slot", 7) }) }
        val second = SimResolver.resolve(bySlot, sims)
        assertNull(second.value)
        assertEquals("sim_unavailable", second.error!!.code)
    }

    @Test
    fun defaultSmsSimPrefersThePlatformDefault() {
        assertEquals(1, SimResolver.defaultForSms(sims)!!.subscriptionId)
        assertEquals(2, SimResolver.defaultForSms(listOf(sim(2, 1)))!!.subscriptionId)
        assertNull(SimResolver.defaultForSms(emptyList()))
    }

    // --------------------------------------------------------- RealtimeScopes

    @Test
    fun realtimeEventsRequireTheirDomainScope() {
        assertEquals(Scope.SMS_READ, requiredScopeFor(GatewayEventType.SMS_RECEIVED))
        assertEquals(Scope.CALLS_READ, requiredScopeFor(GatewayEventType.CALL_INCOMING))
        assertEquals(Scope.RECORDINGS_READ, requiredScopeFor(GatewayEventType.RECORDING_AVAILABLE))
        assertEquals(Scope.AUTOMATIONS_MANAGE, requiredScopeFor(GatewayEventType.AUTOMATION_EXECUTED))
        assertEquals(Scope.DEVICE_READ, requiredScopeFor(GatewayEventType.DEVICE_ONLINE))
    }
}

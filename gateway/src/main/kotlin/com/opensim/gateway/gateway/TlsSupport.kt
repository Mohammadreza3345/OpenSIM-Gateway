package com.opensim.gateway.gateway

import java.io.File
import java.io.FileInputStream
import java.security.KeyStore
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * TLS material supplied by the owner.
 *
 * The gateway never ships a certificate or a private key: the owner generates a
 * PKCS#12 bundle (for example with `keytool`, see `INSTALLATION_GUIDE.md`) and
 * places it in app-private storage. The password is kept in the Android
 * Keystore through [MutableSecretStore], never next to the bundle.
 */
data class TlsMaterial(
    val keyStorePath: String,
    val password: CharArray,
    val keyStoreType: String = "PKCS12",
)

/** What the app can show about the active certificate. */
data class TlsInfo(
    val enabled: Boolean,
    val fingerprintSha256: String? = null,
    val subject: String? = null,
    val notAfter: Long? = null,
    val problem: String? = null,
)

/**
 * Loading and inspection of the owner's certificate.
 *
 * Failure is explicit: a missing file, a wrong password or an expired
 * certificate yields a [TlsInfo] with [TlsInfo.problem] and [TlsInfo.enabled]
 * false, so the app never claims to be serving HTTPS when it is not.
 */
object TlsSupport {

    /** TLS 1.2 is the floor: 1.0/1.1 are deprecated and disabled by Android. */
    val PROTOCOLS = arrayOf("TLSv1.2", "TLSv1.3")

    fun loadKeyStore(material: TlsMaterial): KeyStore {
        val file = File(material.keyStorePath)
        require(file.isFile) { "TLS key store not found at ${file.name}." }
        val store = KeyStore.getInstance(material.keyStoreType.ifBlank { "PKCS12" })
        FileInputStream(file).use { store.load(it, material.password) }
        return store
    }

    fun leafCertificate(store: KeyStore, password: CharArray): X509Certificate? {
        val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) } ?: return null
        val certificate: Certificate = store.getCertificate(alias) ?: return null
        return certificate as? X509Certificate
    }

    fun serverSocketFactory(material: TlsMaterial): javax.net.ssl.SSLServerSocketFactory {
        val store = loadKeyStore(material)
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(store, material.password)
        }
        val context = SSLContext.getInstance("TLS")
        context.init(keyManagers.keyManagers, null, null)
        return context.serverSocketFactory
    }

    /**
     * Inspects the material without starting a server. Used by diagnostics and by
     * the LAN gate so the app can say *why* HTTPS is unavailable.
     */
    fun describe(material: TlsMaterial?, now: Long = System.currentTimeMillis()): TlsInfo {
        if (material == null) {
            return TlsInfo(enabled = false, problem = "No TLS certificate is configured.")
        }
        return runCatching {
            val store = loadKeyStore(material)
            val certificate = leafCertificate(store, material.password)
                ?: return TlsInfo(enabled = false, problem = "The key store contains no private key entry.")
            val notAfter = certificate.notAfter.time
            if (notAfter <= now) {
                return TlsInfo(
                    enabled = false,
                    fingerprintSha256 = fingerprint(certificate),
                    subject = certificate.subjectX500Principal.name,
                    notAfter = notAfter,
                    problem = "The configured certificate has expired.",
                )
            }
            TlsInfo(
                enabled = true,
                fingerprintSha256 = fingerprint(certificate),
                subject = certificate.subjectX500Principal.name,
                notAfter = notAfter,
            )
        }.getOrElse { error ->
            TlsInfo(enabled = false, problem = "The TLS key store could not be read: ${error.javaClass.simpleName}.")
        }
    }

    /** SHA-256 of the DER certificate, as `AA:BB:…` upper-case hex. */
    fun fingerprint(certificate: X509Certificate): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    /**
     * Whether the requested bind may proceed.
     *
     * Plaintext HTTP is acceptable on loopback only. LAN exposure requires a
     * certificate unless the owner explicitly opts into an insecure bind in the
     * app (a setting the remote API cannot change), which is what makes the
     * default safe by construction.
     */
    fun lanRejectionReason(
        allowLan: Boolean,
        tlsReady: Boolean,
        allowInsecureLan: Boolean,
    ): String? {
        if (!allowLan) return null
        if (tlsReady) return null
        if (allowInsecureLan) return null
        return "Local-network access requires TLS. Add a PKCS#12 certificate, or explicitly " +
            "allow plaintext LAN access in the app if you accept the risk."
    }
}

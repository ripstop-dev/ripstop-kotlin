package dev.ripstop

import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import java.security.MessageDigest
import java.util.Base64

/**
 * Ed25519 verification of the exact bytes the server signed.
 *
 * Not JCA. The JVM has had Ed25519 in the standard library since Java 15, but
 * Android does not expose it below API 33, so an SDK built on JCA would
 * silently stop verifying signatures on most of the installed base, which is
 * the worst possible failure: it looks like it works.
 *
 * The signature covers the raw response body, so verification happens before
 * anything is parsed. Parsing and re-serializing would produce different bytes
 * for the same document and reject payloads that were perfectly genuine.
 */
class SignatureVerifier(
    /**
     * base64 public keys by `key_id`. Pinned rather than fetched: a key you
     * download is a key an attacker can swap, and the whole point of signing is
     * that a compromised CDN cannot tell your users to install something.
     */
    private val keys: Map<String, String>,
) {
    private val spec = EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519)

    /**
     * True only for a genuine signature by the named key. Every failure is a
     * plain false: an unknown key, malformed base64, the wrong length, a bad
     * signature. Callers then fall back to cache.
     */
    fun verify(body: ByteArray, signature: String, keyId: String): Boolean {
        val encoded = keys[keyId] ?: return false
        return try {
            val publicKeyBytes = Base64.getDecoder().decode(encoded)
            if (publicKeyBytes.size != 32) return false

            val signatureBytes = Base64.getDecoder().decode(signature)
            if (signatureBytes.size != 64) return false

            val publicKey = EdDSAPublicKey(EdDSAPublicKeySpec(publicKeyBytes, spec))
            val engine = EdDSAEngine(MessageDigest.getInstance(spec.hashAlgorithm))
            engine.initVerify(publicKey)
            engine.update(body)
            engine.verify(signatureBytes)
        } catch (_: Exception) {
            // Malformed input is an invalid signature, not an exception thrown
            // into the host application.
            false
        }
    }
}

/** Ripstop's production signing keys, by `key_id`. */
val productionKeys: Map<String, String> = emptyMap()

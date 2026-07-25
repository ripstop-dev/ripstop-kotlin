package dev.ripstop

import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPrivateKey
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPrivateKeySpec
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What the client promises when things go wrong, which is the only time
 * anybody finds out whether a config SDK was written carefully.
 *
 * These sign with a real Ed25519 key pair and a stub transport, so the
 * verification path is exercised for real. A verifier that is mocked in tests
 * is a verifier nobody has checked.
 */
class ClientTest {
    private val apiKey = "rs_pub_test"
    private val keyId = "k1"
    private val spec = EdDSANamedCurveTable.getByName(EdDSANamedCurveTable.ED_25519)

    private lateinit var privateKey: EdDSAPrivateKey
    private lateinit var publicKeyB64: String

    @BeforeTest
    fun setUp() {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        privateKey = EdDSAPrivateKey(EdDSAPrivateKeySpec(seed, spec))
        val publicKey = EdDSAPublicKey(EdDSAPublicKeySpec(privateKey.a, spec))
        publicKeyB64 = Base64.getEncoder().encodeToString(publicKey.abyte)
    }

    private fun sign(body: ByteArray): String {
        val engine = EdDSAEngine(MessageDigest.getInstance(spec.hashAlgorithm))
        engine.initSign(privateKey)
        engine.update(body)
        return Base64.getEncoder().encodeToString(engine.sign())
    }

    private fun payload(
        maintenance: Boolean = false,
        min: String = "4.0.0",
        target: String = "4.2.0",
    ) = JSONObject()
        .put("v", 1).put("app", "app_test").put("env", "production")
        .put("published_at", "2026-01-01T00:00:00Z").put("key_id", keyId)
        .put("maintenance", JSONObject().put("active", maintenance)
            .put("starts_at", JSONObject.NULL).put("ends_at", JSONObject.NULL)
            .put("message_key", "maint_default").put("show_eta", true))
        .put("update", JSONObject().put("android", JSONObject()
            .put("min", min).put("target", target)
            .put("store_url", "https://play.google.com/store/apps/details?id=x")
            .put("soft", JSONObject().put("max_snoozes", 2).put("cooldown_hours", 24))))
        .put("values", JSONObject().put("checkout_enabled", true))
        .put("messages", JSONObject().put("en", JSONObject()
            .put("force_title", "Update required").put("force_body", "Please update.")
            .put("soft_title", "Update available").put("soft_body", "Ready.")
            .put("maint_default", "Down for maintenance")))
        .toString()

    /** Serves what the test asked for, and counts calls. */
    private class Stub(
        var body: String,
        var signature: String,
        var status: Int = 200,
    ) : Ripstop.Transport {
        var calls = 0
        var lastHeaders: Map<String, String> = emptyMap()

        override fun get(url: String, headers: Map<String, String>): Ripstop.Response {
            calls++
            lastHeaders = headers
            if (status >= 400) return Ripstop.Response(status, ByteArray(0), emptyMap())
            return Ripstop.Response(
                status,
                body.toByteArray(),
                mapOf(
                    "x-ripstop-sig" to signature,
                    "x-ripstop-key-id" to "k1",
                    "etag" to "\"cfg_1\"",
                ),
            )
        }
    }

    private fun stub(raw: String, corrupt: Boolean = false): Stub {
        val signature = if (corrupt) {
            Base64.getEncoder().encodeToString(ByteArray(64) { 7 })
        } else {
            sign(raw.toByteArray())
        }
        return Stub(raw, signature)
    }

    private fun boot(
        transport: Ripstop.Transport,
        appVersion: String = "3.0.0",
        storage: RipstopStorage = InMemoryStorage(),
        keys: Map<String, String>? = null,
    ) = Ripstop.init(
        apiKey = apiKey,
        appVersion = appVersion,
        platform = "android",
        signingKeys = keys ?: mapOf(keyId to publicKeyB64),
        storage = storage,
        endpoint = "https://stub.invalid/v1/config",
        transport = transport,
    )

    @Test
    fun `a genuine payload drives the decision`() {
        val gate = boot(stub(payload()))
        assertIs<RsDecision.ForceUpdate>(gate.check())
        assertEquals(ConfigSource.FRESH, gate.source)
        assertEquals(true, gate.values["checkout_enabled"])
    }

    @Test
    fun `a forged signature is refused and the app runs`() {
        val gate = boot(stub(payload(maintenance = true), corrupt = true))
        assertEquals(RsDecision.None, gate.check(), "an unverified payload must never block an app")
        assertEquals(ConfigSource.NONE, gate.source)
    }

    @Test
    fun `a version we cannot read earns no opinion`() {
        // The caller supplies `appVersion` because this library takes no
        // Context to read it from, which puts the value in their hands, so
        // the common mistakes have to fail open rather than wall somebody.
        // A display string with the versionCode in it is the one people reach
        // for, and `versionName` is free-form enough to be anything at all.
        for (appVersion in listOf("", "4.1.0 (312)", "v3.0.0")) {
            val gate = boot(stub(payload()), appVersion = appVersion)
            assertEquals(RsDecision.None, gate.check(), appVersion)
        }
    }

    @Test
    fun `an unknown key id is refused`() {
        val gate = boot(stub(payload()), keys = mapOf("other" to publicKeyB64))
        assertEquals(RsDecision.None, gate.check())
    }

    @Test
    fun `a network failure falls back to the cached payload`() {
        val storage = InMemoryStorage()
        val good = stub(payload(maintenance = true))
        assertIs<RsDecision.Maintenance>(boot(good, storage = storage).check())

        val broken = stub(payload()).also { it.status = 500 }
        val second = boot(broken, storage = storage)
        assertIs<RsDecision.Maintenance>(
            second.check(),
            "maintenance must survive the network going away",
        )
        assertEquals(ConfigSource.CACHED, second.source)
    }

    @Test
    fun `with no cache a network failure means no rules`() {
        val broken = stub(payload()).also { it.status = 500 }
        val gate = boot(broken)
        assertEquals(RsDecision.None, gate.check())
        assertEquals(ConfigSource.NONE, gate.source)
    }

    @Test
    fun `a tampered cache is refused`() {
        val storage = InMemoryStorage()
        boot(stub(payload(maintenance = true)), storage = storage)

        // Someone edits the stored payload to lift the maintenance wall.
        val raw = JSONObject(storage.read("ripstop.config.$apiKey")!!)
        raw.put("body", payload())
        storage.write("ripstop.config.$apiKey", raw.toString())

        val broken = stub(payload()).also { it.status = 500 }
        assertEquals(
            RsDecision.None,
            boot(broken, storage = storage).check(),
            "an edited cache grants nothing",
        )
    }

    @Test
    fun `a fresh payload inside the interval is not refetched`() {
        val storage = InMemoryStorage()
        val transport = stub(payload())

        boot(transport, storage = storage)
        assertEquals(1, transport.calls)

        boot(transport, storage = storage)
        assertEquals(1, transport.calls, "still inside the fetch interval")
    }

    @Test
    fun `the conditional request carries the stored etag`() {
        val storage = InMemoryStorage()
        val transport = stub(payload())
        val gate = boot(transport, storage = storage)

        gate.refresh(force = true)
        assertEquals("\"cfg_1\"", transport.lastHeaders["if-none-match"])
    }

    @Test
    fun `snoozing suppresses the prompt and the allowance runs out`() {
        val storage = InMemoryStorage()
        val gate = boot(stub(payload()), appVersion = "4.1.0", storage = storage)

        val soft = gate.check()
        assertIs<RsDecision.SoftUpdate>(soft)
        assertTrue(soft.canSnooze)

        // Snoozing hides it until the cooldown elapses.
        assertEquals(RsDecision.None, gate.snooze())

        // Exhaust the allowance and age the stamp past the cooldown.
        storage.write(
            "ripstop.snooze.$apiKey",
            JSONObject().put("version", "4.2.0").put("count", 2)
                .put("last_at", System.currentTimeMillis() - 48 * 3_600_000L).toString(),
        )
        gate.loadSnooze()

        val again = gate.check()
        assertIs<RsDecision.SoftUpdate>(again)
        assertTrue(!again.canSnooze, "the prompt returns but can no longer be dismissed")
    }
}

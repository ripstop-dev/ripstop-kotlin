package dev.ripstop

import org.json.JSONObject

/**
 * Where the last signed payload and the snooze ledger live.
 *
 * The payload is stored *with* its signature and re-verified on read, so a
 * cached config carries exactly as much authority as a fresh one. Editing the
 * stored value gets you a failed verification and an app that behaves as if it
 * had no rules — never one that obeys a forged wall.
 */

data class CachedConfig(
    /** The raw response body. Never re-serialized. */
    val body: String,
    val signature: String,
    val keyId: String,
    val etag: String?,
    val fetchedAt: Long,
)

data class SnoozeRecord(
    /** Which target this counts against; a new target resets the allowance. */
    val version: String,
    val count: Int,
    val lastAt: Long?,
)

/**
 * Swap this out for SharedPreferences, DataStore, or nothing at all in tests.
 *
 * The SDK does not depend on Android, so it cannot provide a SharedPreferences
 * implementation itself — four lines in your app wires one up, and in exchange
 * the library stays usable from plain JVM code and from tests.
 */
interface RipstopStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

/** For tests and for apps that would rather keep nothing on disk. */
class InMemoryStorage : RipstopStorage {
    private val values = mutableMapOf<String, String>()
    override fun read(key: String): String? = synchronized(values) { values[key] }
    override fun write(key: String, value: String) { synchronized(values) { values[key] = value } }
    override fun remove(key: String) { synchronized(values) { values.remove(key) } }
}

/** Typed access over whichever storage is in use. */
internal class ConfigStore(
    private val storage: RipstopStorage,
    /** Namespaced so two Ripstop-powered apps never share a cache. */
    private val apiKey: String,
) {
    private val configKey get() = "ripstop.config.$apiKey"
    private val snoozeKey get() = "ripstop.snooze.$apiKey"

    fun readConfig(): CachedConfig? = try {
        storage.read(configKey)?.let { raw ->
            val json = JSONObject(raw)
            CachedConfig(
                body = json.getString("body"),
                signature = json.getString("sig"),
                keyId = json.getString("key_id"),
                etag = json.opt("etag") as? String,
                fetchedAt = json.optLong("fetched_at", 0),
            )
        }
    } catch (_: Exception) {
        null
    }

    fun writeConfig(config: CachedConfig) {
        storage.write(
            configKey,
            JSONObject()
                .put("body", config.body)
                .put("sig", config.signature)
                .put("key_id", config.keyId)
                .put("etag", config.etag)
                .put("fetched_at", config.fetchedAt)
                .toString(),
        )
    }

    fun readSnooze(): SnoozeRecord? = try {
        storage.read(snoozeKey)?.let { raw ->
            val json = JSONObject(raw)
            SnoozeRecord(
                version = json.getString("version"),
                count = json.optInt("count", 0),
                lastAt = if (json.isNull("last_at")) null else json.optLong("last_at"),
            )
        }
    } catch (_: Exception) {
        null
    }

    fun writeSnooze(record: SnoozeRecord) {
        storage.write(
            snoozeKey,
            JSONObject()
                .put("version", record.version)
                .put("count", record.count)
                .put("last_at", record.lastAt)
                .toString(),
        )
    }
}

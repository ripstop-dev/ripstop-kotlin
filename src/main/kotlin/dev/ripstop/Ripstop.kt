package dev.ripstop

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * The client: fetch, verify, cache, decide.
 *
 * Every rule here exists to protect the host app from us. A config service that
 * can hang your launch, crash on a malformed response, or lock users out
 * because a CDN had a bad minute is worse than no config service — so the fetch
 * is bounded, every failure path resolves to a decision, and the cache is
 * re-verified rather than trusted.
 *
 * `HttpURLConnection` rather than OkHttp: it is in Android and in the JDK, and
 * an SDK you add to protect a release should not pick your HTTP client for you.
 */
class Ripstop private constructor(
    private val apiKey: String,
    private val appVersion: String,
    val platform: String,
    private val locale: String,
    private val minFetchIntervalMillis: Long,
    private val timeoutMillis: Int,
    private val endpoint: String,
    private val verifier: SignatureVerifier,
    private val store: ConfigStore,
    private val transport: Transport,
) {
    /** What a request returned, so tests can stand in for the network. */
    data class Response(val status: Int, val body: ByteArray, val headers: Map<String, String>)

    fun interface Transport {
        fun get(url: String, headers: Map<String, String>): Response
    }

    private var config: RipstopConfig? = null
    private var snoozeState = SnoozeState()

    /** Where the config currently driving decisions came from. */
    var source: ConfigSource = ConfigSource.NONE
        private set

    /** Everything published under `values`, from the payload driving decisions. */
    val values: Map<String, Any?> get() = config?.values ?: emptyMap()

    companion object {
        private const val DEFAULT_ENDPOINT = "https://cfg.ripstop.dev/v1/config"
        private const val SIX_HOURS = 6L * 60 * 60 * 1000

        /**
         * Starts the SDK and performs the first check.
         *
         * Never throws. A missing network, a wrong key, a mangled response —
         * all of them produce a working instance whose decision is [RsDecision.None].
         *
         * Blocking, so call it off the main thread; the SDK deliberately does
         * not choose a coroutine or threading model for you.
         *
         * [appVersion] is required here, unlike in the Swift and Flutter SDKs,
         * which read the installed version themselves. Reading it on Android
         * means `PackageManager.getPackageInfo(context.packageName, 0)`, and
         * this library takes no `Context` — the same reason it ships no
         * SharedPreferences storage. Pass `BuildConfig.VERSION_NAME`: the
         * Android Gradle plugin generates it from your `versionName`, so it is
         * the same string `PackageManager` would return and it cannot drift
         * from the installed build the way a literal can.
         *
         * The version only — `4.1.0`, not `4.1.0 (312)`. `versionCode` is not
         * part of a semantic version, and these are compared as semantic
         * versions.
         */
        @JvmStatic
        @JvmOverloads
        fun init(
            apiKey: String,
            appVersion: String,
            platform: String = "android",
            locale: String = "en",
            minFetchIntervalMillis: Long = SIX_HOURS,
            timeoutMillis: Int = 5_000,
            signingKeys: Map<String, String> = productionKeys,
            storage: RipstopStorage = InMemoryStorage(),
            endpoint: String = DEFAULT_ENDPOINT,
            transport: Transport? = null,
        ): Ripstop {
            val instance = Ripstop(
                apiKey = apiKey,
                appVersion = appVersion,
                platform = platform,
                locale = locale,
                minFetchIntervalMillis = minFetchIntervalMillis,
                timeoutMillis = timeoutMillis,
                endpoint = endpoint,
                verifier = SignatureVerifier(signingKeys),
                store = ConfigStore(storage, apiKey),
                transport = transport ?: defaultTransport(timeoutMillis),
            )
            instance.refresh()
            instance.loadSnooze()
            return instance
        }

        private fun defaultTransport(timeoutMillis: Int) = Transport { url, headers ->
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            try {
                val status = connection.responseCode
                val body = if (status == 200) connection.inputStream.readBytes() else ByteArray(0)
                val collected = connection.headerFields
                    .filterKeys { it != null }
                    .mapKeys { it.key.lowercase() }
                    .mapValues { it.value.firstOrNull() ?: "" }
                Response(status, body, collected)
            } finally {
                connection.disconnect()
            }
        }
    }

    fun check(force: Boolean = false): RsDecision {
        if (force || config == null) refresh(force)
        return decide()
    }

    /** Fetch, verify, cache. Respects the fetch interval unless forced. */
    fun refresh(force: Boolean = false) {
        val cached = store.readConfig()

        if (!force && cached != null) {
            if (System.currentTimeMillis() - cached.fetchedAt < minFetchIntervalMillis) {
                adopt(cached, ConfigSource.CACHED)
                return
            }
        }

        val outcome = fetch(cached)
        if (outcome == FetchOutcome.OK) return

        // Fail open, with the last thing we know to be genuine.
        source = resolveConfigSource(outcome, cached != null)
        if (cached != null) adopt(cached, ConfigSource.CACHED) else config = null
    }

    private fun fetch(cached: CachedConfig?): FetchOutcome {
        val headers = buildMap {
            put("x-ripstop-platform", platform)
            put("x-ripstop-app-version", appVersion)
            cached?.etag?.let { put("if-none-match", it) }
        }

        return try {
            val response = transport.get("$endpoint?key=$apiKey", headers)

            // 304: what we hold is current. Re-stamp so the interval measures
            // "last confirmed", not "last changed".
            if (response.status == 304 && cached != null) {
                val restamped = cached.copy(fetchedAt = System.currentTimeMillis())
                store.writeConfig(restamped)
                adopt(restamped, ConfigSource.FRESH)
                return FetchOutcome.OK
            }

            if (response.status != 200) return FetchOutcome.HTTP_ERROR

            val signature = response.headers["x-ripstop-sig"]
            val keyId = response.headers["x-ripstop-key-id"]
            if (signature == null || keyId == null) return FetchOutcome.INVALID_SIGNATURE

            if (!verifier.verify(response.body, signature, keyId)) {
                return FetchOutcome.INVALID_SIGNATURE
            }

            val fresh = CachedConfig(
                body = String(response.body, Charsets.UTF_8),
                signature = signature,
                keyId = keyId,
                etag = response.headers["etag"],
                fetchedAt = System.currentTimeMillis(),
            )
            store.writeConfig(fresh)
            adopt(fresh, ConfigSource.FRESH)
            FetchOutcome.OK
        } catch (_: SocketTimeoutException) {
            FetchOutcome.TIMEOUT
        } catch (_: IOException) {
            FetchOutcome.HTTP_ERROR
        } catch (_: Exception) {
            FetchOutcome.HTTP_ERROR
        }
    }

    /**
     * Adopts a stored payload only if it still verifies. A cache is a file on a
     * device someone else may control, so it gets the same scrutiny the network
     * does — this is what stops "edit the cache, escape the update wall".
     */
    private fun adopt(cached: CachedConfig, newSource: ConfigSource) {
        val body = cached.body.toByteArray(Charsets.UTF_8)
        if (!verifier.verify(body, cached.signature, cached.keyId)) {
            config = null
            source = ConfigSource.NONE
            return
        }
        val parsed = RipstopConfig.parse(cached.body)
        config = parsed
        source = if (parsed == null) ConfigSource.NONE else newSource
    }

    private fun decide(): RsDecision {
        val current = config ?: return RsDecision.None
        return evaluate(
            current,
            EvaluateContext(
                platform = platform,
                appVersion = appVersion,
                locale = locale,
                snooze = snoozeState,
            ),
        )
    }

    /** Reads the snooze ledger for the current target version. */
    fun loadSnooze() {
        val target = config?.update?.get(platform)?.target
        if (target == null) {
            snoozeState = SnoozeState()
            return
        }

        val record = store.readSnooze()
        // A new target is a new ask: the allowance resets rather than carrying
        // a grudge from the release before.
        if (record == null || record.version != target) {
            snoozeState = SnoozeState()
            return
        }

        snoozeState = SnoozeState(
            count = record.count,
            hoursSinceLast = record.lastAt?.let {
                (System.currentTimeMillis() - it) / 3_600_000.0
            },
        )
    }

    /** Records a snooze of the current soft prompt and re-evaluates. */
    fun snooze(): RsDecision {
        val target = config?.update?.get(platform)?.target ?: return decide()
        val existing = store.readSnooze()
        val count = if (existing != null && existing.version == target) existing.count + 1 else 1
        store.writeSnooze(SnoozeRecord(target, count, System.currentTimeMillis()))
        loadSnooze()
        return decide()
    }
}

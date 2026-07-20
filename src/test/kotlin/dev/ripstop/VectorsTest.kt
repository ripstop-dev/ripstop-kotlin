package dev.ripstop

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The conformance suite.
 *
 * `src/test/resources/vectors.json` is vendored verbatim from
 * `@ripstop/protocol` and is the same file the TypeScript reference, Flutter,
 * Swift and web SDKs run. It is what makes "the SDKs agree" a fact rather than
 * an intention.
 *
 * Adding a vector is a feature. Changing one is an ADR.
 */
class VectorsTest {
    private val vectors: JSONObject = JSONObject(
        assertNotNull(
            javaClass.classLoader.getResourceAsStream("vectors.json"),
            "vectors.json is missing from the test resources",
        ).bufferedReader().readText(),
    )

    @Test
    fun `vectors file is the version this SDK was built against`() {
        assertEquals(1, vectors.getInt("version"))
    }

    @Test
    fun compare() {
        val cases = vectors.getJSONArray("compare")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val a = case.getString("a")
            val b = case.getString("b")
            val want = case.getInt("expect")

            assertEquals(want, compareVersions(a, b), "$a vs $b")
            // Ordering is antisymmetric; a one-way vector would hide a sign error.
            assertEquals(if (want == 0) 0 else -want, compareVersions(b, a), "$b vs $a")
        }
    }

    @Test
    fun evaluate() {
        val base = vectors.getJSONObject("base_config")
        val cases = vectors.getJSONArray("evaluate")

        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")

            // The patch replaces whole top-level keys — never a deep merge.
            val merged = JSONObject(base.toString())
            case.optJSONObject("patch")?.let { patch ->
                for (key in patch.keys()) merged.put(key, patch.get(key))
            }

            val config = assertNotNull(RipstopConfig.parse(merged.toString()), name)
            val context = case.getJSONObject("context")
            val snooze = context.optJSONObject("snooze")

            val decision = evaluate(
                config,
                EvaluateContext(
                    platform = context.getString("platform"),
                    appVersion = context.getString("appVersion"),
                    locale = context.optString("locale", "en"),
                    snooze = SnoozeState(
                        count = snooze?.optInt("count", 0) ?: 0,
                        hoursSinceLast = snooze?.let {
                            if (it.isNull("hoursSinceLast")) null else it.getDouble("hoursSinceLast")
                        },
                    ),
                ),
            )

            val want = case.getJSONObject("expect")
            assertEquals(want.getString("type"), typeName(decision), name)

            // `expect` is a subset match: a vector asserts what it cares about.
            for (field in want.keys()) {
                if (field == "type") continue
                val expected = if (want.isNull(field)) null else want.get(field)
                assertEquals(expected, field(decision, field), "$name: $field")
            }
        }
    }

    @Test
    fun `config source`() {
        val cases = vectors.getJSONArray("config_source")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val outcome = assertNotNull(FetchOutcome.fromWire(case.getString("fetch")))
            val source = resolveConfigSource(outcome, case.getBoolean("hasCache"))
            assertEquals(case.getString("expect"), source.wire)
        }
    }

    private fun typeName(d: RsDecision): String = when (d) {
        is RsDecision.Killed -> "kill"
        is RsDecision.Maintenance -> "maintenance"
        is RsDecision.ForceUpdate -> "force"
        is RsDecision.SoftUpdate -> "soft"
        RsDecision.None -> "none"
    }

    private fun field(d: RsDecision, name: String): Any? = when {
        d is RsDecision.Killed && name == "message" -> d.message
        d is RsDecision.Maintenance && name == "title" -> d.title
        d is RsDecision.Maintenance && name == "message" -> d.message
        d is RsDecision.Maintenance && name == "endsAt" -> d.endsAt
        d is RsDecision.Maintenance && name == "showEta" -> d.showEta
        d is RsDecision.Maintenance && name == "buttonLabel" -> d.buttonLabel
        d is RsDecision.Maintenance && name == "buttonUrl" -> d.buttonUrl
        d is RsDecision.ForceUpdate && name == "title" -> d.title
        d is RsDecision.ForceUpdate && name == "body" -> d.body
        d is RsDecision.ForceUpdate && name == "storeUrl" -> d.storeUrl
        d is RsDecision.SoftUpdate && name == "title" -> d.title
        d is RsDecision.SoftUpdate && name == "body" -> d.body
        d is RsDecision.SoftUpdate && name == "storeUrl" -> d.storeUrl
        d is RsDecision.SoftUpdate && name == "canSnooze" -> d.canSnooze
        else -> error("vector asserts \"$name\", which ${typeName(d)} decisions do not carry")
    }
}

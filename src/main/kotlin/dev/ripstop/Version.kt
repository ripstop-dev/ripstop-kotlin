package dev.ripstop

/**
 * Version ordering, exactly as `docs/protocol.md` defines it.
 *
 * The grammar is `[0-9]+(\.[0-9]+){0,3}` with an optional `-prerelease` and an
 * optional `+build`. Four segments because Android `versionName` is routinely
 * `4.11.0.2`; missing segments are zero, so `1.2` and `1.2.0` are the same
 * version. Build metadata is ignored entirely.
 *
 * A string outside the grammar is not an error — it parses to null, and the
 * evaluator treats an unreadable version as "no opinion" and lets the app run.
 * Failing open is the whole safety story: a typo in a version must never lock
 * a user out of their own app.
 */

private val GRAMMAR = Regex("""^(\d+(?:\.\d+){0,3})(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""")

data class ParsedVersion(val segments: List<Int>, val prerelease: List<String>)

/** Parses [input], or returns null when it is not a version at all. */
fun parseVersion(input: String): ParsedVersion? {
    val match = GRAMMAR.matchEntire(input.trim()) ?: return null
    val core = match.groupValues[1]
    val pre = match.groupValues[2]

    val segments = core.split('.').map { it.toIntOrNull() ?: return null }
    val prerelease = if (pre.isEmpty()) emptyList() else pre.split('.')
    return ParsedVersion(segments, prerelease)
}

private fun String.isNumericIdentifier(): Boolean =
    isNotEmpty() && all { it.isDigit() }

private fun comparePrerelease(a: List<String>, b: List<String>): Int {
    // A version carrying a pre-release precedes the same version without one.
    if (a.isEmpty() && b.isEmpty()) return 0
    if (a.isEmpty()) return 1
    if (b.isEmpty()) return -1

    for (i in 0 until maxOf(a.size, b.size)) {
        // A shorter prefix sorts first: 1.0.0-alpha < 1.0.0-alpha.1
        if (i >= a.size) return -1
        if (i >= b.size) return 1

        val x = a[i]
        val y = b[i]
        val xNumeric = x.isNumericIdentifier()
        val yNumeric = y.isNumericIdentifier()

        if (xNumeric && yNumeric) {
            val nx = x.toLong()
            val ny = y.toLong()
            if (nx != ny) return if (nx < ny) -1 else 1
            continue
        }
        // Numeric identifiers always sort before alphanumeric ones.
        if (xNumeric != yNumeric) return if (xNumeric) -1 else 1
        if (x != y) return if (x < y) -1 else 1
    }
    return 0
}

/** -1, 0 or 1 for two already-parsed versions. */
fun compareParsed(a: ParsedVersion, b: ParsedVersion): Int {
    for (i in 0 until 4) {
        val x = a.segments.getOrElse(i) { 0 }
        val y = b.segments.getOrElse(i) { 0 }
        if (x != y) return if (x < y) -1 else 1
    }
    return comparePrerelease(a.prerelease, b.prerelease)
}

/**
 * -1, 0 or 1. Returns null when either side is not a version; callers inside
 * the SDK parse first and fail open.
 */
fun compareVersions(a: String, b: String): Int? {
    val left = parseVersion(a) ?: return null
    val right = parseVersion(b) ?: return null
    return compareParsed(left, right)
}

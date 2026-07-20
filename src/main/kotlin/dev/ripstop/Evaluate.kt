package dev.ripstop

/**
 * The decision engine — a direct port of the reference evaluator, and it must
 * stay one. `VectorsTest` runs the same golden file the TypeScript, Dart, Swift
 * and JavaScript implementations run, so drift is a red test rather than a
 * support ticket.
 *
 * Order is law: kill → maintenance → force → soft → none, first match wins.
 * Nothing here compares the device's wall clock to a server timestamp;
 * scheduled maintenance is decided on the server and snooze cooldowns are
 * measured against the device's own snooze stamp.
 */

private const val FALLBACK_LOCALE = "en"

private fun message(config: RipstopConfig, locale: String, key: String): String =
    config.messages[locale]?.get(key) ?: config.messages[FALLBACK_LOCALE]?.get(key) ?: ""

fun evaluate(config: RipstopConfig, ctx: EvaluateContext): RsDecision {
    val version = parseVersion(ctx.appVersion)

    // 1. Kill.
    val kill = config.kill
    if (kill.active) {
        val platformMatch = kill.platforms.isEmpty() || ctx.platform in kill.platforms

        var rangeMatch = kill.versionRanges.isEmpty()
        if (!rangeMatch && version != null) {
            rangeMatch = kill.versionRanges.any { range ->
                val from = range.from?.let { parseVersion(it) }
                val to = range.to?.let { parseVersion(it) }
                if (from != null && compareParsed(version, from) < 0) return@any false
                if (to != null && compareParsed(version, to) > 0) return@any false
                true
            }
        }

        if (platformMatch && rangeMatch) {
            return RsDecision.Killed(message(config, ctx.locale, kill.messageKey))
        }
    }

    // 2. Maintenance.
    val maintenance = config.maintenance
    if (maintenance.active) {
        return RsDecision.Maintenance(
            title = message(config, ctx.locale, "maint_title"),
            message = message(config, ctx.locale, maintenance.messageKey),
            endsAt = maintenance.endsAt,
            showEta = maintenance.showEta,
            buttonLabel = message(config, ctx.locale, "maint_button"),
            buttonUrl = maintenance.buttonUrl,
        )
    }

    // 3–4. Force and soft both need a rule for this platform and a version we
    // can read. Missing either is not an error — it is "no opinion".
    val entry = config.update[ctx.platform] ?: return RsDecision.None
    if (version == null) return RsDecision.None

    val min = parseVersion(entry.min) ?: return RsDecision.None
    val target = parseVersion(entry.target) ?: return RsDecision.None

    if (compareParsed(version, min) < 0) {
        return RsDecision.ForceUpdate(
            title = message(config, ctx.locale, "force_title"),
            body = message(config, ctx.locale, "force_body"),
            storeUrl = entry.storeUrl,
        )
    }

    if (compareParsed(version, target) < 0) {
        val snooze = ctx.snooze
        val suppressed = snooze.count > 0 &&
            snooze.hoursSinceLast != null &&
            snooze.hoursSinceLast < entry.soft.cooldownHours
        if (suppressed) return RsDecision.None

        return RsDecision.SoftUpdate(
            title = message(config, ctx.locale, "soft_title"),
            body = message(config, ctx.locale, "soft_body"),
            storeUrl = entry.storeUrl,
            canSnooze = snooze.count < entry.soft.maxSnoozes,
        )
    }

    return RsDecision.None
}

/**
 * The fail-open state machine. Any failure falls back to the last cached
 * *signed* config; with no cache, behave as if there were no rules at all.
 *
 * Kill stickiness follows from this and is deliberate: a cached kill stays in
 * force until a fresh signed payload clears it, so flight mode is not an
 * escape hatch.
 */
fun resolveConfigSource(outcome: FetchOutcome, hasCache: Boolean): ConfigSource =
    if (outcome == FetchOutcome.OK) ConfigSource.FRESH
    else if (hasCache) ConfigSource.CACHED
    else ConfigSource.NONE

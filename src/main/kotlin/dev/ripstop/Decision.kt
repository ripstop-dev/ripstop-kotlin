package dev.ripstop

/**
 * What the SDK concluded about this launch.
 *
 * A sealed hierarchy so `when` over it is exhaustive: adding a case to the
 * protocol becomes a compile error in your app rather than a silent
 * fallthrough that shows nobody anything.
 */
sealed interface RsDecision {
    /** This build is dead. Not dismissible. */
    data class Killed(val message: String) : RsDecision

    /** The service is down on purpose. [endsAt] is display only. */
    data class Maintenance(
        val title: String,
        val message: String,
        val endsAt: String?,
        val showEta: Boolean,
        val buttonLabel: String,
        val buttonUrl: String?,
    ) : RsDecision

    /** Older than the oldest supported version: blocked. */
    data class ForceUpdate(
        val title: String,
        val body: String,
        val storeUrl: String,
    ) : RsDecision

    /** Between the two versions: nudged, dismissible while [canSnooze]. */
    data class SoftUpdate(
        val title: String,
        val body: String,
        val storeUrl: String,
        val canSnooze: Boolean,
    ) : RsDecision

    /** Carry on. Also what every failure resolves to when there is no cache. */
    data object None : RsDecision
}

/** How many times this prompt has been snoozed, and how long ago. */
data class SnoozeState(val count: Int = 0, val hoursSinceLast: Double? = null)

data class EvaluateContext(
    val platform: String,
    val appVersion: String,
    val locale: String = "en",
    val snooze: SnoozeState = SnoozeState(),
)

/** What a fetch attempt produced. */
enum class FetchOutcome(val wire: String) {
    OK("ok"),
    HTTP_ERROR("http_error"),
    TIMEOUT("timeout"),
    INVALID_SIGNATURE("invalid_signature");

    companion object {
        fun fromWire(value: String): FetchOutcome? = entries.firstOrNull { it.wire == value }
    }
}

/** Which config may drive a decision afterwards. */
enum class ConfigSource(val wire: String) {
    FRESH("fresh"),
    CACHED("cached"),
    NONE("none"),
}

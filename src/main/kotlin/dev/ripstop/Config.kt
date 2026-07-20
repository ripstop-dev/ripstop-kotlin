package dev.ripstop

import org.json.JSONObject

/**
 * The payload the edge serves, as Kotlin values.
 *
 * Parsed by hand rather than with a serialization library, for the same reason
 * the web SDK is: this is a library people add to protect a release, and it
 * should not drag a JSON framework into apps that already have one. `org.json`
 * ships with Android and is a test-time dependency on the JVM.
 *
 * Forgiving in exactly one direction: unknown fields are ignored, so a newer
 * control plane can add one without breaking apps already in the field.
 */

data class VersionRange(val from: String?, val to: String?)

data class KillSwitch(
    val active: Boolean,
    /** Empty means every platform. */
    val platforms: List<String>,
    /** Empty means every version. */
    val versionRanges: List<VersionRange>,
    val messageKey: String,
)

data class Maintenance(
    /** Server-evaluated at fetch time. The device never checks the schedule. */
    val active: Boolean,
    val startsAt: String?,
    val endsAt: String?,
    val messageKey: String,
    val showEta: Boolean,
    val buttonUrl: String?,
)

data class SoftPolicy(val maxSnoozes: Int, val cooldownHours: Int)

data class UpdateEntry(
    /** Below this: blocked by a wall that cannot be dismissed. */
    val min: String,
    /** Between [min] and this: nudged, dismissible under [soft]. */
    val target: String,
    val storeUrl: String,
    val soft: SoftPolicy,
)

data class RipstopConfig(
    val v: Int,
    val app: String,
    val env: String,
    val publishedAt: String,
    val keyId: String,
    val kill: KillSwitch,
    val maintenance: Maintenance,
    /** Keyed by platform: `ios`, `android`, `web`. */
    val update: Map<String, UpdateEntry>,
    /** Your own remote-config keys, in the same signed payload. */
    val values: Map<String, Any?>,
    /** `messages[locale][key]`. */
    val messages: Map<String, Map<String, String>>,
) {
    companion object {
        /** Parses a payload, or returns null if it is not one at all. */
        fun parse(raw: String): RipstopConfig? = try {
            fromJson(JSONObject(raw))
        } catch (_: Exception) {
            // Unreadable is not a crash: an invalid payload simply never drives
            // a decision, and the app runs unrestricted.
            null
        }

        internal fun fromJson(json: JSONObject): RipstopConfig {
            val killJson = json.optJSONObject("kill")
            val maintenanceJson = json.optJSONObject("maintenance")

            val update = mutableMapOf<String, UpdateEntry>()
            json.optJSONObject("update")?.let { updates ->
                for (platform in updates.keys()) {
                    val entry = updates.optJSONObject(platform) ?: continue
                    // A rule needs both versions; the protocol refuses half.
                    val min = entry.optString("min").takeIf { it.isNotEmpty() } ?: continue
                    val target = entry.optString("target").takeIf { it.isNotEmpty() } ?: continue
                    val soft = entry.optJSONObject("soft")
                    update[platform] = UpdateEntry(
                        min = min,
                        target = target,
                        storeUrl = entry.optString("store_url", ""),
                        soft = SoftPolicy(
                            maxSnoozes = soft?.optInt("max_snoozes", 3) ?: 3,
                            cooldownHours = soft?.optInt("cooldown_hours", 24) ?: 24,
                        ),
                    )
                }
            }

            val messages = mutableMapOf<String, Map<String, String>>()
            json.optJSONObject("messages")?.let { locales ->
                for (locale in locales.keys()) {
                    val strings = locales.optJSONObject(locale) ?: continue
                    messages[locale] = strings.keys().asSequence()
                        .mapNotNull { key -> (strings.opt(key) as? String)?.let { key to it } }
                        .toMap()
                }
            }

            val values = mutableMapOf<String, Any?>()
            json.optJSONObject("values")?.let { v ->
                for (key in v.keys()) values[key] = v.opt(key)
            }

            return RipstopConfig(
                v = json.optInt("v", 1),
                app = json.optString("app", ""),
                env = json.optString("env", "production"),
                publishedAt = json.optString("published_at", ""),
                keyId = json.optString("key_id", ""),
                kill = KillSwitch(
                    active = killJson?.optBoolean("active", false) ?: false,
                    platforms = killJson?.optJSONArray("platforms")
                        ?.let { array -> (0 until array.length()).mapNotNull { array.opt(it) as? String } }
                        ?: emptyList(),
                    versionRanges = killJson?.optJSONArray("version_ranges")
                        ?.let { array ->
                            (0 until array.length()).mapNotNull { index ->
                                array.optJSONObject(index)?.let {
                                    VersionRange(
                                        from = it.opt("from") as? String,
                                        to = it.opt("to") as? String,
                                    )
                                }
                            }
                        } ?: emptyList(),
                    messageKey = killJson?.optString("message_key", "kill_default") ?: "kill_default",
                ),
                maintenance = Maintenance(
                    active = maintenanceJson?.optBoolean("active", false) ?: false,
                    startsAt = maintenanceJson?.opt("starts_at") as? String,
                    endsAt = maintenanceJson?.opt("ends_at") as? String,
                    messageKey = maintenanceJson?.optString("message_key", "maint_default")
                        ?: "maint_default",
                    showEta = maintenanceJson?.optBoolean("show_eta", true) ?: true,
                    buttonUrl = maintenanceJson?.opt("button_url") as? String,
                ),
                update = update,
                values = values,
                messages = messages,
            )
        }
    }
}

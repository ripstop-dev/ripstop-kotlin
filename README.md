# Ripstop for Kotlin

**Force update, kill switch, maintenance mode and remote config for Android.**
Decided at the edge, verified on device.

[![CI](https://github.com/ripstop-dev/ripstop-kotlin/actions/workflows/ci.yaml/badge.svg)](https://github.com/ripstop-dev/ripstop-kotlin/actions/workflows/ci.yaml)
[![license](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

## Install

```kotlin
dependencies {
    implementation("dev.ripstop:ripstop:0.1.0")
}
```

## Quickstart

```kotlin
// Off the main thread — init performs the first check.
val ripstop = Ripstop.init(
    apiKey = "rs_pub_your_key",
    appVersion = BuildConfig.VERSION_NAME,
    storage = SharedPrefsStorage(context),   // four lines, below
)

when (val decision = ripstop.check()) {
    is RsDecision.ForceUpdate -> showBlockingWall(decision)
    is RsDecision.SoftUpdate  -> showDismissibleSheet(decision)
    is RsDecision.Killed      -> showWithdrawn(decision.message)
    is RsDecision.Maintenance -> showMaintenance(decision)
    RsDecision.None           -> Unit   // carry on
}
```

The `when` is exhaustive: if the protocol grows a decision, your app stops
compiling instead of silently showing nobody anything.

## Storage

The library does not depend on Android, so it cannot ship a SharedPreferences
implementation — and in exchange it stays usable from plain JVM code and from
tests. Wiring one up is four lines:

```kotlin
class SharedPrefsStorage(context: Context) : RipstopStorage {
    private val prefs = context.getSharedPreferences("ripstop", Context.MODE_PRIVATE)
    override fun read(key: String) = prefs.getString(key, null)
    override fun write(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun remove(key: String) { prefs.edit().remove(key).apply() }
}
```

## Remote config

```kotlin
val enabled = ripstop.values["checkout_enabled"] as? Boolean ?: true
```

## What it does when things break

| Situation | What happens |
| --- | --- |
| No network | The last **signed** payload drives the decision |
| No network, no cache | `RsDecision.None` — your app runs, unrestricted |
| Server returns 500, or times out | Cache, then `None` |
| Signature doesn't verify | Treated as a failure. A forged payload can never kill your app |
| Cache edited on device | Re-verified on read, so it grants nothing |
| Kill switch on, then network lost | The kill **stays**, until a fresh signed payload clears it |

## Why not JCA for Ed25519

The JVM has had Ed25519 in the standard library since Java 15, but Android does
not expose it below API 33. An SDK built on JCA would silently stop verifying
signatures on most of the installed base — the worst kind of failure, because it
looks like it works. This uses `net.i2p.crypto:eddsa` (~100 KB, pure Java).

## Conformance

Every Ripstop SDK runs the same `vectors.json` — version ordering, evaluation
order, snooze accounting, the fail-open state machine. `./gradlew test` runs it
here, alongside tests that sign with a real key pair.

Full docs: **[ripstop.dev/docs/kotlin](https://ripstop.dev/docs/kotlin)**

## License

MIT

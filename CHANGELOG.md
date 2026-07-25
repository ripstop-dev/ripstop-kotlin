# Changelog

## Unreleased

- `appVersion` stays required here, while the Swift and Flutter SDKs now detect
  it. Reading it on Android needs a `Context` this library does not take, and
  taking one would mean compiling against the Android SDK, the same trade that
  keeps `RipstopStorage` an interface. `BuildConfig.VERSION_NAME` is generated
  from your `versionName`, so the recommended call site never drifts anyway.
- **Breaking:** the kill switch is gone from the protocol. `RsDecision.Killed`
  is removed and evaluation now runs maintenance → force → soft → none. A
  legacy `kill` block in an old payload is ignored, like any unknown field.

## 0.1.0

First release.

- Force update, soft update, kill switch and maintenance mode, decided by the
  protocol's evaluation order and verified against the golden vectors.
- Remote config values in the same signed payload, so there is no extra request.
- Ed25519 verification over the exact response bytes, with pinned keys and
  `key_id` rotation. Works below Android API 33, where JCA does not.
- Signed cache, re-verified on read.
- Headless: the decision is yours to render. Compose walls are next.

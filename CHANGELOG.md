# Changelog

## 0.1.0

First release.

- Force update, soft update, kill switch and maintenance mode, decided by the
  protocol's evaluation order and verified against the golden vectors.
- Remote config values in the same signed payload — no extra request.
- Ed25519 verification over the exact response bytes, with pinned keys and
  `key_id` rotation. Works below Android API 33, where JCA does not.
- Signed cache, re-verified on read.
- Headless: the decision is yours to render. Compose walls are next.

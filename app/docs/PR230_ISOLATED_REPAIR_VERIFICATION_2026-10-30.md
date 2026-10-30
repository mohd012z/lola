# LOLA PR #230 — isolated repair verification (2026-10-30)

## Scope and preservation

- Original [PR #230](https://github.com/mohd012z/lola/pull/230): OPEN, DRAFT, UNMERGED on inspection. Do not merge, delete, rewrite, or amend it without review.
- Repair branch: `fix/pr230-chatrunner-concurrency-20261029`, based on PR #230; changes are isolated.
- GitHub [issue #231](https://github.com/mohd012z/lola/issues/231) remains open because hosted runners failed before steps on the documented 2026-10-17 runs.
- No paid API, spending limit, workflow rerun, merge, or deployment was performed during this repair.

## Implemented in this phase

1. Add a strict, dependency-free parser of `choices[0].message.content` for OpenAI-compatible **nonstreaming** responses; reject malformed JSON, unrelated `content` fields, empty responses, excessive depth, duplicate keys, and bodies larger than 1 MiB.
2. Limit HTTP response reads to 1 MiB, avoid reading and displaying upstream HTTP error bodies, and retain the original `system` message while truncating chat history to a maximum of 32 wire messages. Filter local-only `tool` and `agent` entries out of wire messages.
3. Escape every ASCII control character in serialized JSON. Reuse the strict JSON string decoder for persisted provider, workspace, and session field values.
4. Convert validated endpoint URIs to URLs without calling the deprecated `URL(String)` constructor.
5. Snapshot a runner's selected session when admitted, before waiting for the process execution lock. Resolve its provider from that selected session; don't retarget the queued request when UI selection changes.
6. Reject appends to missing/deleted chat sessions rather than creating orphan log directories.
7. Add JUnit source regressions for parsing, HTTP response selection, session switching, missing-session append, control character escaping, and persistence round trips.

## Executed verification — PASS (isolated JVM)

- Actual checked-in parser file was independently compiled with `kotlinc-jvm 1.9.0`; verified matching Git blob SHA: `f0c69bbf4cf61503f3dddc42e86796cb813f7593`.
- 14 parser fixture checks (5 valid and 9 rejected malformed payloads): PASS.
- 3 JSON string decoding checks: PASS.
- 6 local loopback HTTP checks using a representative transport excerpt: PASS (including nested content selection, HTTP 401 body sanitization, and oversized payload).
- 5 string-escaping checks: PASS.
- 4 named wire-message policy checks: PASS.
- **Total: 32 standalone checks PASS**. The transport, escaping, and wire-policy harnesses reproduce the changed methods; they are **not** the full GitHub/Gradle JUnit suite.
- No live OpenAI calls, paid tokens or Android package builds were used.

## Still UNVERIFIED / release blockers

- Real `./gradlew :app:testDebugUnitTest`, Android compile, `assembleDebug`, `apksigner`, `zipalign`, SHA-256 of a real APK, device installation, and on-device WebView/overlay smoke tests.
- The available local container has Java/Kotlin but no Android SDK, Gradle, apksigner, zipalign or adb.
- The process-level runner lock is a temporary serialization guard. MainActivity's check-then-mutate session operations are **not fully transactional** against admissions on other chat surfaces. A shared coordinator and immutable request/session snapshots at **UI dispatch time** remain P0.
- Request cancellation only covers lock waiters; running HTTP calls do not yet have reliable cancellation.
- Provider secrets remain stored in app-private files (permission restricted but not Android Keystore encrypted). File writes and multi-surface persistence are not fully transactional.
- Aigentic WebView runtime still has no embedded native GGUF inference.

## Next safe actions

1. Implement shared atomic UI-dispatch admission and session mutation gating, then run deterministic race tests.
2. Restore an eligible free runner or use an independently available Android SDK 34 environment; run Gradle JUnit and build gates without changing billing.
3. Install the verified debug APK on an authorized device and test WebView, voice, overlay, provider-disconnect behavior, and offline L0 fallback.
4. Keep PR #230 **DRAFT** and issue #231 **OPEN** until executable build evidence exists.

**Release verdict: HOLD.** Preserve existing features; repair incrementally rather than recoding the app.
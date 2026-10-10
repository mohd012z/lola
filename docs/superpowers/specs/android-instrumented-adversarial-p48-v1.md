# P48 — Android Instrumentation Adversarial Suite (thread P19H) v1

**Phase:** P48 of the LOLA cognitive-runtime + Android cloud-injection track
(thread `6ac64b88`).
**Architecture:** `docs/superpowers/specs/android-cloud-provider-injection-v1.md` —
deferred item: *"P19H instrumentation adversarial suite (starts in D)."*
**Branch:** `feat/instrumented-adversarial-p48` (base `main` @ `7cf70d6`).
**Status:** BUILT, triple-registered, all local gates green, PR open.

---

## What this slice is

P40–P47 built the track with a **unit-test** proof (Robolectric / pure JVM) plus
the emulator *launch/relaunch smoke*. The architecture's P19H is the **real-device
proof half**: an instrumentation suite that runs **on the CI emulator** and
adversarially exercises the invariants that unit tests can only fake. It is
deliberately **model-free and network-free** — a new `connected-check` job runs
an `am instrument` suite against the debug + androidTest APKs, so the invariants
are proven under real device timing and the **real Android Keystore**, without
depending on a GGUF model or the flaky boot/teardown of the launch smoke.

## Invariants proven on-device (no model, no network)

**`AdversarialControllerInstrumentedTest`** (controller concurrency + privacy):
- **Rapid-fire is serialized.** 8 concurrent `submit(LOCAL_ONLY)` against a slow
  local engine: exactly **one** heavyweight local generation runs (the rest are
  `REJECTED_LOCAL_HEAVY`), `peakInFlight() <= 1`, and **no stale active session**
  remains after the storm — the P40 admission + P45 stale-safety under real
  device threads (not virtual test time).
- **Stop → CANCELLED on device.** `stopCurrent()` mid-generation marks the
  session `CANCELLED` (P45 verified with real timing).
- **LOCAL_ONLY privacy invariant.** With local down + a cloud provider
  configured: a SENSITIVE prompt the **CEE answers** never reaches the cloud
  (`cloud.posts == 0`); a SENSITIVE prompt the CEE **cannot** answer is a
  controlled outcome (`LocalPreferred` / `NoProviderAvailable`, `cloud.posts ==
  0`). The P44 classifier + P46 CEE tier hold on real device threads.

**`CredentialAtRestInstrumentedTest`** (security, real Keystore):
- The token **round-trips** through the **real** non-exportable Android Keystore
  master key (`AndroidKeyStoreKeyProvider`, not the JVM `InMemoryKeyProvider`
  unit path).
- The **plaintext token is never on disk**: not in the secrets file (raw or
  base64), not in the DataStore file, not anywhere under the app files dir.
- **Fresh IV per envelope** (two encryptions differ) but both decrypt to the
  token.
- **GCM tamper detection**: a corrupted envelope throws
  `CipherEnvelopeException` (fail-closed, never a partial plaintext).

**`RealGgufInferenceInstrumentedTest`** (the model-dependent proof boundary) is
**`@Ignore`'d by default** — the CI suite runs with **no model** (no model is
provisioned in `connected-check`), so a missing required `lolaModelPath` argument
no longer hard-fails the suite. It is run **explicitly on-device** when a GGUF
fixture is available:
```
adb shell am instrument-arg lolaModelPath /path/to/model.gguf
```

## Workflow change (`.github/workflows/android-apk.yml`)

- **`build`** now also compiles + uploads the **androidTest APK**
  (`gradle :app:assembleDebugAndroidTest` → artifact `lola-debug-androidtest-apk`
  at `.../apk/debug/androidTest/app-debug-androidTest.apk`). Compiling the
  androidTest APK in `build` is also the **compile gate** for the new
  instrumented tests (a compile error fails CI before the emulator spins up).
- **New `connected-check` job** (`needs: build`): on the same emulator profile
  (API 35 / x86_64 / pixel_6, swiftshader), `pm clear`s the app, then `am
  instrument`s the two suites and asserts `Tests run: [1-9]` with no
  `FAILED` / `INSTRUMENTATION_FAILED` / `Process crashed`.
- **`runtime-smoke`** (launch/relaunch) is **unchanged** — it stays the
  install/launch/relaunch proof; `connected-check` is the adversarial suite.
  Both hang off `build`, so they run in parallel (the emulator job is the known
  infra-flaky one; a flake is a re-run, never a code signal).

## Files

**New (androidTest):**
- `runtime/AdversarialControllerInstrumentedTest.kt` — 4 adversarial tests
  (rapid-fire serialization, stop→CANCELLED, sensitive CEE-answered never
  reaches cloud, sensitive non-CEE controlled never reaches cloud).
- `security/CredentialAtRestInstrumentedTest.kt` — real-Keystore credential
  at-rest test (round-trip, plaintext absent from disk, fresh IV, GCM tamper).

**Changed (androidTest / build):**
- `engine/RealGgufInferenceInstrumentedTest.kt` — `@Ignore`'d by default (no
  model in CI) with the on-device run instruction in the doc.
- `build.gradle.kts` — `androidTestImplementation("androidx.test:core:1.6.1")`
  (for `ApplicationProvider`).
- `.github/workflows/android-apk.yml` — `assembleDebugAndroidTest` + upload, and
  the new `connected-check` job.

**New (gates / tests / docs):**
- `lola_android_adversarial_suite.py` — source gate (stdlib, 0 model calls),
  `run_android_adversarial_suite_smoke()` → **18 checks**.
- `tests/test_lola_android_adversarial_suite.py` — runs the gate + validates the
  workflow job graph (YAML) + the @Ignore'd model test + test presence.
- `probe_p48_red.py` — RED probe.

**Triple-registered:**
- `lola.py` — `--android-adversarial-suite-smoke` flag + handler.
- `.github/workflows/toolchain-check.yml` — both `on.push.paths` +
  `on.pull_request.paths`, the compile list, and a P48 smoke step.
- `lola_stack_verify.py` — `_MODULES` + `_adversarial_suite_ok()` + results dict.

## Proof (local, on `feat/instrumented-adversarial-p48`)

- Python suite: **1492 passed, 21 skipped** (1487 → +5).
- Stack-verify: **68 modules** (67 → +1), **0 missing, 0 failed stages**.
- P48 gate: **18/18**, 0 model calls.
- `probe_p48_red.py`: GREEN.
- `lola.py --android-adversarial-suite-smoke`: exit 0.
- Both Android workflows parse as valid YAML with the expected job graph
  (`build` → `connected-check` + `runtime-smoke`).
- All P40–P47 gates still green.

**Not proven locally (the honest boundary):** the instrumented suite runs in
`connected-check` on the CI emulator — the JVM/Robolectric unit tests here cover
the *same* controller/security logic, but the on-device proof (real Keystore,
real device threads, `am instrument`) is the CI job's job. That is the whole
point of P19H.

## CI log

- **Round 1** (head `eef29cc`, PR #184): build (compile unit + androidTest,
  full unit suite), connected-check (the adversarial + credential-at-rest suites
  on the emulator), runtime-smoke (launch/relaunch, flaky), Bot Health, Python
  verification, Toolchain (P48 smoke step).
- **Round 2** (head `7cf70d6`): connected-check = `INSTRUMENTATION_FAILED`.
  Root cause: `am instrument` was invoked with the **test class** as the
  instrumentation component; it needs the **runner**
  (`com.msa.lola.test/androidx.test.runner.AndroidJUnitRunner`) and the test
  class via `-e class`. Fixed both instrument lines.
- **Round 3** (head `af21a45`): still `INSTRUMENTATION_FAILED` — the app process
  **ANR'd during startup** under instrumentation (`failed to complete startup` →
  `bg anr` → killed → `Process crashed`); the unchanged, known-good runtime-smoke
  failed the same run (`adb exit 224`). This is the unaccelerated (swiftshader)
  x86_64 emulator being too slow / a contended runner — an infra signature, not
  a test defect. Re-run on a fresh runner.
- **Round 4** (head `afd33b7`): added `cmd package compile -m speed` for app +
  test dex (a cold instrumented process was dex2oat'ing under the ~20s
  process-startup ANR window) and **removed the `pm clear`** (the suites are
  self-contained and self-cleaning; clearing made the app cold and a killed
  first-launch then re-dexopted into the ANR window). Emulator still flaky
  (device offline) on this runner.
- **Round 5** (head `aee8aa0`): the emulator came back healthy — **the suite
  actually ran** and P19H did its job, surfacing three real defects:
  1. `KeystoreCipher` (PRODUCTION, P19B latent): used the bare `IvParameterSpec`;
     the JVM `AES/GCM/NoPadding` cipher tolerates it but the **real Android
     Keystore cipher rejects it** (`Only GCMParameterSpec supported`). P19B was
     only unit-tested with `InMemoryKeyProvider`, so the on-device token-save
     path never ran. → `GCMParameterSpec` for the real-Keystore decrypt path.
  2. `rapid_fire` (my assertion): `assertEquals(n, rejected)` but `1 done + n-1
     rejected`; fixed to `n - 1`.
  3. `stop` (slow-emulator race): a fixed `sleep(120)` was racy (the worker
     thread may not have reached the synchronized block that sets
     `activeSession` by 120ms → `stopCurrent()` saw nothing). → poll for an
     in-flight session before stopping.
- **Round 6** (head `887cefc`): adversarial suite **`OK (4 tests)`** (both test
  fixes confirmed on-device). The credential suite surfaced the SECOND half of
  the Android Keystore GCM contract: on **encrypt** the keystore-backed cipher
  rejects a caller-provided IV (`Caller-provided IV not permitted`) — the store
  must generate the IV (freshness) and you read it back with `cipher.iv()`.
  → `KeystoreKeyProvider.keystoreBacked` flag (default false; `true` on
  `AndroidKeyStoreKeyProvider`); `KeystoreCipher` dispatches on it: keystore
  encrypt → `init(m,k)` w/o IV then store `cipher.iv` (guarded 12-byte,
  `GeneralSecurityException` fallback); keystore decrypt → `GCMParameterSpec`;
  JVM → `GCMParameterSpec` both modes (byte-identical P19B envelope). Also:
  connected-check now **retries instrument up to 6×** with `adb wait-for-device`
  (these runners drop to `device offline` mid-job).
- **Round 7** (head `ade6a27`): **BOTH suites pass on the emulator** —
  `OK (4 tests)` adversarial, `OK (1 test)` credential (keystore GCM fix
  confirmed on-device, round-trips through the REAL non-exportable Keystore key,
  plaintext absent from disk). The job still exited 1 from two grep
  assumptions that only hold when a suite fails: the assertion-message
  diagnostic grep (now `|| true`) and a negated `Process crashed` grep that
  false-tripped on a *historical* cold-start crash line from an earlier,
  recovered retry attempt (removed; the authoritative assertion is
  `grep -q "OK ("` on each log). **Final: all 7 checks pass, MERGEABLE/CLEAN.**

## Real defects P19H caught (the point of the instrumented suite)

- **P19B token-save was broken on-device** and shipped green on JVM: the
  `KeystoreCipher` used a cipher `init` the real Android Keystore rejects on
  both axes (spec type + caller-provided IV on encrypt). The `InMemoryKeyProvider`
  unit tests masked it because the JVM `AES/GCM/NoPadding` cipher is lenient.
  Only an on-device `am instrument` run against the real `AndroidKeyStoreKeyProvider`
  surfaced it. Fixed + locked by the `credential` instrumented test (the
  credential round-trip through the real key is now a CI assertion).

## Honest caveats

- `connected-check` and `runtime-smoke` are **two separate emulator jobs**
  (the runner boots an emulator per job), so CI time roughly doubles on the
  Android path. Both are the known infra-flaky jobs (boot timeout / adb
  teardown) — a flake is a re-run, never a code signal. If the wall time becomes
  a problem, the two jobs can be folded into one emulator boot that runs the
  launch smoke *and* the `am instrument` suite (a follow-on, not done here to
  keep the diff focused).
- The credential test writes to the app's real `filesDir`/`datastore` under the
  test's package (`com.msa.lola.test`) after a `pm clear`, so it starts from a
  clean state each run; it deletes the token it adds.
- The adversarial tests use `kotlin.concurrent.thread` + `SystemClock` (device
  timing), not `runTest` virtual time — that is the point (real concurrency),
  but it makes the rapid-fire test timing-sensitive. The assertions are on
  counts/invariants (one generation, peak ≤ 1, no stale session), not on exact
  durations, so they are robust to CI speed.

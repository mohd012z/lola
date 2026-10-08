# P41 — Android Secure Provider Credentials (thread P19B) — v1

Phase: P41 (repo numbering; the thread's **P19B** "Secure Provider Repository" slice).
Architecture: `docs/superpowers/specs/android-cloud-provider-injection-v1.md` §3 (security model) + §5 (injection spine, config side).
Stacked on: P40 (#174, governing runtime controller) — but depends only on main modules, so it lands the moment #174 merges.
Base: main `8b9820e` (+ P40 files where shared — none: P41 touches only `security/`, `data/`, tests, gradle deps, gate module).

## Goal

The **two-store split** for cloud credentials (architecture §3.1–§3.2):
- **public config** (provider id, base URL, model, enabled) → `ProviderConfigRepository` in **DataStore** — transactional, survives relaunch.
- **the API token** → `SecretStore`, AES-GCM envelope under a single master key, persisted app-private. The token is **never** a DataStore key, never a `ProviderConfig` field, never plaintext on disk.

This is the "SecretStore + ProviderConfigRepository" rung of the injection spine
`SecretStore → ProviderConfigRepository → (P19C ProviderFactory) → controller.registerProviders`.
No UI yet (settings screen + factory are P19C); the layer is proven on its own.

## Gap proof (RED, before)

`probe_p19b_red.py` on the branch base:
```
RED — 4 gap(s):
  - security/KeystoreCipher.kt absent (no AES-GCM envelope)
  - security/SecretStore.kt absent (no credential persistence)
  - data/ProviderConfigRepository.kt absent (no non-secret config repository)
  - build.gradle.kts: DataStore dependency missing
```

## What was built

- `security/KeystoreCipher.kt` — AES/GCM/NoPadding envelope:
  `ENVELOPE_VERSION || fresh 12-byte IV || ciphertext+128-bit tag`. One master
  key behind the `KeystoreKeyProvider` seam; `InMemoryKeyProvider` (cached random
  256-bit key) makes the envelope math JVM-testable without an Android runtime;
  the device Keystore implementation is a P19C/instrumentation swap-in (same
  interface). Auth failure → `CipherEnvelopeException` (fail-closed, never a
  partial plaintext). Fresh `SecureRandom` IV per encryption (GCM IV reuse = broken).
- `security/SecretStore.kt` — per-provider token persistence: app-private file
  (`<filesDir>/lola_secrets_v1`), `LOLA-SECRETS-V1` magic, one
  `url-encoded-id base64-envelope` line per provider, tmp+rename persist,
  fail-closed on corrupt lines (skip, never crash, never wrong token).
- `data/ProviderConfigRepository.kt` — DataStore-backed `ProviderConfig(id,
  baseUrl, model, enabled)`: save/get/remove, `ids` flow, `enabledConfigs()`
  (the P19C hand-off shape). **INVARIANT: no token member, no token key.**
- Gradle: `androidx.datastore:datastore-preferences:1.1.6` (compileSdk 35 /
  AGP 8.7.3), `org.robolectric:robolectric:4.14.1` + `androidx.test:core:1.6.1`
  (test-scoped only).
- JVM tests (Android APK job): `KeystoreCipherTest` (6: round-trip, fresh-IV,
  tamper, wrong-key, envelope layout, short-envelope reject), `SecretStoreTest`
  (6: round-trip, **no plaintext on disk**, absent→null, delete, reload-from-disk,
  corrupt-store fail-closed), `ProviderConfigRepositoryTest` (4, Robolectric:
  round-trip, enabled filter, remove, **token never in DataStore** — raw file
  scan + no-field reflection).
- `lola_android_credentials.py` — source gate (16 checks, stdlib, 0 model calls)
  + `tests/test_lola_android_credentials.py` (3 tests, synthetic trees).

## Proof (exact, post-change)

- `probe_p19b_red.py`: RED (4 gaps) → **GREEN**
- full pytest suite: **1439 passed** (was 1436; +3), 21 skipped
- `python lola.py --android-credentials-smoke`: **passed=true, 16/16 checks**, model_calls=0
- `python lola.py --stack-verify`: **passed**, 61 modules / 29 stages (was 60/28;
  `lola_android_credentials` ✓, `android_credentials` ✓)
- toolchain-check.yml: parses; `lola_android_credentials.py` in BOTH path lists +
  compile list; smoke step "P41 Android secure provider credentials gate (thread
  P19B: two-store split, AES-GCM, no token in DataStore)"
- The 16 JVM Kotlin tests execute in the **Android APK** CI job (path `android/**`
  + the DataStore dep change); no new production workflow (no observer update needed).
- **CI result (head `b6e2559`): ALL GREEN** — Android APK success
  (91 unit tests: 75 pre-existing + 16 new, incl. the Robolectric DataStore test;
  APK build; emulator install/launch/relaunch smoke), Code Doctor success,
  Toolchain smoke success. PR **MERGEABLE/CLEAN**.

### CI repair log (honest record)
1. `compileDebugKotlin` red — `Preferences.keys()` / `.entries()` both fail K2
   inference in AGP 8.7.3 / Kotlin 2.0.21 ("Unresolved reference keys/entries"):
   rewrote `ids` as a for-loop over `p.asMap()` deriving the id from the key name.
2. `w.write(' ')` — `BufferedWriter` has no `Char` overload; now `w.write(" ")`.
3. `SecretStoreTest.reload_fromDisk_persists` — two `InMemoryKeyProvider`s = two
   different random keys, so reload couldn't decrypt; now shares one provider
   (mirrors the real Keystore: same alias → same key).

## Design notes (honest boundaries)

- **Key provider seam, not a fake Keystore:** on-device the master key is a
  non-exportable Android Keystore key (`lola.credential.master`, P19C swaps in
  the `AndroidKeyStore` provider + instrumentation proof). P41 proves the
  envelope math and the store mechanics on the JVM; the Keystore binding is a
  20-line provider class against the same interface, deferred to keep this
  slice's tests SDK-free.
- **DataStore test is Robolectric** — the only new test dependency; it reads the
  real `provider_config.preferences_pb` blob and asserts the token string/key
  is absent (the split invariant, not just "the type has no field").
- Token-in-memory lifetime: `SecretStore.get()` decrypts per call and returns a
  fresh String — the caller (P19C factory) holds it only for the request, per
  architecture §3.2.

## Deferred (P19C and later)

AndroidKeyStore `KeystoreKeyProvider` implementation + instrumentation proof ·
`ProviderFactory` (config+token → `OpenAiCompatibleProvider`) · settings screen
(masked token input, "test connection" probe) · `brain.ExternalProvider` adapter
over the injected provider · controller wiring (composition root calls
`registerProviders(factory(repo, secrets))`).

Merge = Fatah's call.

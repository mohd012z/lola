# P42 — Android Provider Factory + Real Injection (thread P19C) — v1

Phase: P42 (repo numbering; the thread's **P19C** "Provider factory + real injection"
slice). Architecture: `docs/superpowers/specs/android-cloud-provider-injection-v1.md`
§5 (factory + injection), §8 (brain/engine convergence), §10 (v1 vertical slice
proof). Stacks on **P41** (#175) which stacks on **P40** (#174).

## What P19C closes (the "cloud injection proper")

P40 gave the controller the `registerProviders()` seam but the set was always empty.
P41 stored the config + token. **P42 is the first phase where a *configured* cloud
provider is actually built, injected, and can answer a chat.**

```
ProviderConfigRepository (DataStore: id/baseUrl/model/enabled)
        +
SecretStore (Keystore AES-GCM: token ciphertext per id)
        │
        ▼
LolaCloudInjector  ─►  ProviderFactory  (single construction point, transport seam)
        │                     └─► OpenAiCompatibleProvider(ExternalProviderConfig)
        ▼
controller.registerProviders(providers)   →   IntelligenceRouter(local, external)
                                                (the empty list becomes real)
```

## Files (all under android/app/src)

| File | Lines | Role |
|------|-------|------|
| `main/.../cloud/ProviderFactory.kt` | 53 | Single construction point. Builds `OpenAiCompatibleProvider` from `(ProviderConfig, token)` via an **injectable `ProviderTransport`** (default `UrlConnectionTransport`). Skip policy: disabled / blank-token / non-https ⇒ `null` (fail-closed, never a dead placeholder). `build(configs, tokens)` pairs repo + secrets. |
| `main/.../cloud/ProviderProbe.kt` | 30 | `suspend test(config, token)` — "test connection": builds through the same factory, runs one tiny `generate()`, returns a typed human-readable outcome (never the token). |
| `main/.../runtime/LolaCloudInjection.kt` | 38 | `LolaCloudInjector` — the ONE place that pairs repo+secrets+factory into `controller.registerProviders`. `injectNow()` on startup + on every config change (live re-injection, no restart). |
| `main/.../security/AndroidKeyStoreKeyProvider.kt` | 50 | On-device `KeystoreKeyProvider`: non-exportable **AES-256-GCM** master key under `KeystoreCipher.KEY_ALIAS` in the `AndroidKeyStore`, generated once, cached. |
| `main/.../brain/EngineProviderAdapter.kt` | 39 | §8 convergence: wraps `engine.AIProvider` (suspend) as `brain.ExternalProvider` (sync) so the brain layer stops defaulting to `UnavailableExternalProvider`. `isReady` reflects provider health. |
| `main/.../settings/LolaProviderSettingsScreen.kt` | 116 | §5 settings screen: writes the two stores **separately** (config→DataStore, token→SecretStore), **masked** token input (toggle), "Test connection" probe, Save/Remove. |
| `main/.../chat/LolaLiveChatScreen.kt` | 108 | "Provider" entry point → settings screen (pass-through of repo/secrets/factory). |
| `main/.../MainActivity.kt` | 58 | Composition root: builds `LolaCloudInjector`, calls `injectNow` on startup + `configRepo.ids.collect { injectNow }`. **Never** builds a provider, **never** references the router. |
| `test/.../cloud/ProviderFactoryTest.kt` | 108 | JVM, fake transport: **configured provider answers a chat** (the §10 P19C proof), skip policies, build filtering, 401 → typed failure, **injected provider serves a request when local is down** (AUTO fallback through the real `IntelligenceRouter`). |
| `test/.../brain/EngineProviderAdapterTest.kt` | 55 | isReady reflects health; complete maps result; placeholder stays fail-closed. |
| `test/.../security/AndroidKeyStoreKeyProviderTest.kt` | 36 | Robolectric: envelope round-trips through the Keystore master key; `assumeTrue`-skips when the platform store is unusable under the JVM (never a false green; on-device round-trip is the §10 instrumentation slice). |

Plus: `lola_android_provider_factory.py` (source gate, 20 checks, 0 model calls),
`tests/test_lola_android_provider_factory.py` (5 tests), `probe_p42_red.py`,
triple-registration in `lola.py` / `toolchain-check.yml` / `lola_stack_verify.py`.

## Proof chain (measured, 2026-10-08)

- **Python:** full suite **1444 passed, 21 skipped** (1439 + 5). `probe_p42_red.py`
  GREEN. P40 + P41 gates still green (no regression).
- **Source gate:** 20/20 checks, `model_calls: 0`.
- **Triple-registration:** `lola.py` `--android-provider-factory-smoke` (flag + handler);
  `toolchain-check.yml` (both `on.push.paths` + `on.pull_request.paths` + compile list +
  smoke step); `lola_stack_verify.py` (`_MODULES` + `_android_provider_factory_ok` +
  stages dict) → **62 modules / 30 stages**.
- **Kotlin (JVM + Robolectric) + real-device emulator:** run in the **Android APK**
  CI job (`android/**` path). No new production workflow (no observer update needed).
- **CI result (final head `eeb7898`): all green** — Android APK (compile, 90+ JVM
  unit tests incl. the P42 transport-seam chat answer, injected-provider-serves-
  when-local-down, adapter, Robolectric Keystore round-trip, DataStore), plus the
  **emulator install/launch/relaunch smoke** — which proves the full composition
  root (real `AndroidKeyStore` + `DataStore` + `lifecycleScope` injection in
  `MainActivity`) boots on a real device with no crash/ANR. 3 compile fixes
  landed during CI (imports + `mapNotNull` + deprecated `setKeySizeRange`), each
  verified against the gate before push.

## Honest boundaries (measured / estimated / stated)

- **Measured:** transport-seam chat answer, injected-provider-serves-when-local-down
  (both execute the real `IntelligenceRouter`), skip policies, adapter mapping,
  envelope round-trip through the Keystore binding (when the JVM keystore is usable).
- **Stated (instrumentation slice, not yet run):** a *live* real-endpoint HTTPS call
  and a physical on-device Keystore round-trip on a real emulator/device. The
  AndroidKeyStore binding test skips under Robolectric when the platform store is
  stubbed — the on-device proof is the `connectedCheck`/instrumentation slice (§10).
- **Not in this phase:** P19D provider state machine (UNCONFIGURED→…→READY) + typed
  `ProviderResult` (401→AUTH_FAILED etc.) — the router still reads `health().ready`;
  the probe reports failure *kinds* as strings until P19D adds the typed state machine.
- No behavior change while no provider is configured: `enabledConfigs()` is empty ⇒
  `registerProviders(emptyList())` ⇒ fail-closed, exactly today's behavior.

# LOLA Aigentic — portable Android APK v1 (installable)

Date: 2026-10-04
Follow-up to `capability-envelope-v1.md` (PR #72, merged kernel layer).
Anam (2026-10-04): *"Proceed actual installable .apk"* — the deferred
"native APK build" phase, now scoped and built.

## Scope decision (recorded)

The kernel layers (GGUF reader/store, envelope, preferences) are pure
deterministic logic, so they were **ported to Kotlin** rather than wrapped:
the APK ships the SAME logic with the SAME constants, testable on the JVM,
validated cross-language against the same real artifacts. A WebView UI
mirrors the `lola_mobile.py` look so both runtimes present identically.
Chosen over a TWA/Capacitor wrapper because: (a) no Termux dependency,
(b) SAF file picker is a first-class Android API (TWA can't reach arbitrary
storage), (c) real Android TextToSpeech instead of the browser's.

Not in v1 (stated): on-device GGUF **inference** (needs the llama.cpp native
engine — phase 2), and the Python APK-scan features (those stay in the
Termux/Python runtime; the envelope is what the portable rung owns).

## Components

| File | Port of | Role |
|---|---|---|
| `app/app/src/main/java/com/lola/aigentic/Gguf.kt` | `lola_gguf.py` | streaming LE header parser (same layout, same limits) |
| `.../Envelope.kt` | `lola_capability_envelope.py` | android edition: same `PROTOCOL_VERSION`/`MEMORY_MODEL`/E0-E6, same rung rules |
| `.../ModelStore.kt` | `lola_gguf.ModelStore` | import/validate/store sha256, collision suffix, dup-hash refusal |
| `.../Preferences.kt` | `lola_preferences.py` | font 10-40, TTS 0.5-2.0, chat styles, template/instruction caps |
| `.../MainActivity.kt` | — (Android-only) | WebView + SAF `OpenDocument` import + `TextToSpeech` + `ConnectivityManager` live L7 |
| `app/app/src/main/assets/index.html` | `lola_mobile.py` INDEX_HTML | same dark UI: Model Store card, envelope chips, settings card |
| `app/.github/workflows/android-build.yml` | — | CI: JDK17 + SDK34 → `testDebugUnitTest` → `assembleDebug` → aapt2/zipalign verify → APK artifact |

App id: `com.lola.aigentic` · label: "LOLA Aigentic" · minSdk 24 · targetSdk 34.

## Cross-language validation (the point of the port)

One real artifact anchors both parsers: TheBloke/TinyLlama-1.1B-Chat-v1.0-GGUF
`tinyllama-1.1b-chat-v1.0.Q4_K_M.gguf` (638 MB, sha256
`9fecc3b3cd76bba89d504f29b616eedf7da85b96540e490ca5824d3f7d2776a0`).

- Committed fixture: `app/app/src/test/resources/tinyllama-1.1b-head-2mb.gguf`
  = bytes [0, 2 MB) — contains the COMPLETE header (23 KV incl. the 32k-token
  array + 201 tensor descriptors; header ends well before 2 MB).
- `GgufTest.realTinyLlamaSliceMatchesPythonParser` asserts the Kotlin parser
  produces field-for-field what the Python reader produced on the same bytes:
  version 3, tensor_count 201, kv 23, arch `llama`, ctx 2048, file_type 15
  (MOSTLY_Q4_K_M), **total_params 1,100,048,384**, first tensor
  `output.weight` (2048×32000, type 14), last `output_norm.weight`, 32000
  tokens. A divergence in either parser now FAILS the build.
- `ModelStoreTest.fullRealModelIfPresent` — when the 638 MB full model is on
  disk (it is on the build host), a full `ModelStore.importModel` run asserts
  the sha256, 201 tensors, 1,100,048,384 params, 668,788,096 bytes, and
  clean remove. Skipped (not failed) elsewhere.

## Evidence

- **JVM unit tests: 32/32 passed** (`./gradlew testDebugUnitTest`,
  Gradle 8.7 + AGP 8.5.2 + Kotlin 1.9.24, JDK 21):
  `GgufTest 8, EnvelopeTest 10, ModelStoreTest 7, PreferencesTest 7`.
- **Cross-language real-artifact test passed**: Kotlin parser on the
  committed 2 MB TinyLlama head slice == Python reader values
  (version 3, 201 tensors, 23 KV, arch llama, ctx 2048, file_type 15,
  total_params 1,100,048,384, first tensor `output.weight` 2048×32000,
  32000 tokens).
- **Full 638 MB model, Kotlin-side**: `ModelStoreTest.fullRealModelIfPresent`
  passed — `ModelStore.importModel` on the real file produced sha256
  `9fecc3b3cd76bba89d504f29b616eedf7da85b96540e490ca5824d3f7d2776a0`
  (== the download hash), 201 tensors, 1,100,048,384 params,
  668,788,096 bytes, clean remove.
- **APK built + verified** (`./gradlew assembleDebug`, 1m05s):
  `app/app/build/outputs/apk/debug/app-debug.apk`, **3.2 MB**,
  sha256 `fc41c48a17f1c43b648035d00edab512c861af26d1182038ae146a251e24fa82`.
  - aapt2 badging: `com.lola.aigentic` versionCode 1 / versionName 0.1.0,
    minSdk 24, targetSdk 34, label "LOLA Aigentic", permissions INTERNET +
    ACCESS_NETWORK_STATE only.
  - `zipalign -c 4` → OK; `apksigner verify --print-certs` → valid
    (debug cert CN=Android Debug).
  - Contents verified: classes.dex (+classes2/3.dex), assets/index.html,
    AndroidManifest.xml, ic_lola.xml, ic_launcher.xml — 426 entries.
- **CI**: `.github/workflows/android-build.yml` builds on PR (JDK17 + SDK34,
  runs the same unit tests + assembleDebug + aapt2/zipalign verify, uploads
  the APK as a downloadable artifact) — the artifact link lives on the PR.
- **On-device unverified (disclosed)**: SAF picker flow, TextToSpeech
  playback, and WebView rendering need a real Android device/emulator, which
  this build host does not have. The JVM tests cover everything that is
  device-independent (parser, store, envelope, prefs, import logic);
  MainActivity's glue (picker callback, TTS init) is thin and compiles clean.

## Weakness pass

- **Int/Long in Kotlin** — several `assertEquals(Int, Long)` sites were
  caught at review (Kotlin compares boxed types strictly); all normalized to
  explicit `L` literals so the cross-language assertions can't silently pass
  on a type mismatch.
- **SAF picker on some OEMs** — `OpenDocument` with `*/*` (not just an
  `.gguf` MIME) because many file managers don't know the GGUF MIME; the
  server-side header validation is the real gate. On-device untestable from
  this host — disclosed.
- **`file:///android_asset` + JS bridge** — same-origin local asset, no
  `shouldOverrideUrlLoading` escape (returns true for any navigation); bridge
  methods are narrow (no arbitrary file access, model ops go through
  `ModelStore`'s id validation).
- **No minify in debug** — release build should add proguard before any
  public distribution; flagged for phase 2.

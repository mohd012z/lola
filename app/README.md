# LOLA Aigentic — portable Android runtime

An **actual installable APK** for the portable rung of the single LOLA kernel
(one kernel, three runtimes — see `docs/superpowers/specs/capability-envelope-v1.md`
and PR #72). The Python/Termux `lola_mobile.py` web UI stays as the development
surface; this APK is the on-phone runtime for users who don't have Termux.

## What it is

- **Standalone Android app** (Kotlin + WebView, `com.lola.aigentic`).
- **GGUF import from Android storage** — SAF document picker (no storage
  permission needed): pick any `.gguf` from Files/Downloads/SD, and
  `ModelStore` validates the header (magic/version/metadata/tensors) and
  copies it into app storage with a sha256 sidecar.
- **Kotlin GGUF parser** — faithful port of `lola_gguf.py`, verified
  cross-language against the real TinyLlama-1.1B Q4_K_M artifact (same
  total_params, same tensor names — see `GgufTest.realTinyLlamaSliceMatchesPythonParser`).
- **Capability envelope** — same constants as the Python kernel
  (`PROTOCOL_VERSION = "lola-kernel/v1"`, `MEMORY_MODEL = "lks/v1"`,
  evidence E0-E6). L5/L6 appear only when GGUF models are imported
  (<2B → L5 `tiny_local`, ≥2B → L6 `large_local`); L7 from a **live**
  network check (`ConnectivityManager`), so the offline phone is honest.
- **Settings** — font size (10-40, rem-scaled WebView), **real Android
  TextToSpeech** (not just a flag: a working speak/test button), chat style,
  system template, standing instruction — persisted per device.

## What it is NOT (honest scope)

- No on-device inference yet: the envelope declares which rungs are *available*
  (the model is validated + stored); executing weights needs the llama.cpp
  native engine (planned phase 2 — a `tiny_local` adapter binding).
- No APK-scan features (those live in the Python analyzer stack; the APK
  runtime can later reach them over localhost if you run the Termux server).

## Build

Requires JDK 17+ and the Android SDK (platform 34, build-tools 34):

```
cd app
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug          # -> app/app/build/outputs/apk/debug/app-debug.apk
./gradlew test                   # JVM unit tests (incl. the real-artifact cross-language test)
```

Or on GitHub: the `android-build` workflow builds on push and publishes the
APK as a workflow artifact (download link lives on the PR page).

## Build without paid GitHub Actions minutes

You can build this Aigentic APK locally even when the repository's GitHub Actions
runner budget is exhausted. You need a laptop/desktop (Linux, macOS, or Windows
with Bash), JDK 17+, and the Android SDK platform **34** plus build tools
**34.0.0**. The command uses Gradle dependencies and may need internet on first
run; it does not call the OpenAI API or consume GitHub Actions minutes.

```bash
cd app
export ANDROID_HOME="$HOME/Android/Sdk"  # replace with your SDK location
bash build-local-apk.sh
```

The script runs `:app:testDebugUnitTest`, `:app:assembleDebug`, verifies the
debug APK's cryptographic signature with `apksigner`, checks its zip alignment,
and copies it to:

```text
app/out/lola-aigentic-debug.apk
app/out/lola-aigentic-debug.sha256
```

No APK is announced as verified unless **all** these gates pass. A debug APK
is appropriate for on-device testing, not public production distribution.
If you already installed LOLA under another signing key, Android may reject
`adb install -r`; do not uninstall your current app without first backing up
any app-local data you want to preserve.

### Billing boundaries

- **GitHub Actions**: The repository owner can configure spending limits in
  GitHub billing. Standard hosted runners for eligible private projects use
  the plan's included minutes first; builds can stop when quota is exhausted.
  Local builds do not consume those minutes.
- **OpenAI API**: The ChatGPT subscription is not API credit. A model request
  needs available API credit or a billable API account, and can incur charges.
  There is no client-side toggle that makes a paid API model unlimited/free.
- **Offline**: Importing GGUF weights is distinct from executing inference.
  Aigentic's Kotlin/WebView runtime does not yet provide native GGUF
  text generation; a configured local Ollama/llama.cpp server is an alternative
  without OpenAI API calls. The separate native Android LOLA module has its
  own inference implementation and build pipeline.
- Never commit, paste into an issue, or place an API key into a build workflow.
  Keep API use opt-in and inspect the provider settings before sending prompts.

## Connect OpenAI while keeping GitHub spending off

1. Open **LOLA Aigentic → ☰ → Plugins (providers)**.
2. Select **OpenAI (ChatGPT API)**. The preset provides the correct host root
   `https://api.openai.com` and model `gpt-4o-mini`.
3. Enter your **OpenAI Platform API key** locally on the device. Do not put the
   key into GitHub secrets, source code, commit messages, or this README.
4. **Save provider**. The OpenAI preset is intentionally **disabled** on first
   creation: you must tap **Enable** in Plugins to allow new API requests.
5. When you no longer want LOLA to initiate cloud requests, tap **Disable**.
   New chat/agent/mini-chat requests bound to that disabled provider fall back
   to labeled local L0 status, rather than sending to another paid provider.
   Already-running network calls can still complete.

**Billing separation:** GitHub Actions spending can remain disabled.
This does not grant OpenAI API credits: API model requests still require
available credits or paid API billing. A ChatGPT subscription alone is not
the same as OpenAI Platform API billing.

**Offline limitation:** The `app/` Aigentic APK currently cannot execute
imported GGUF weights on-device. Disabling cloud providers only gives the
limited deterministic L0 fallback, not fully offline LLM chat. Real local
inference is implemented in the separate `android/` module or can be
provided by a user-configured local model server.

## Install on the phone

```
adb install app/app/build/outputs/apk/debug/app-debug.apk
```
or copy `app-debug.apk` to the phone and open it (allow "install unknown
apps" for your file manager). Then: tap the Model Store card → pick the
`.gguf` → the envelope line gains `L5`.

## Test evidence

- `GgufTest.realTinyLlamaSliceMatchesPythonParser` — the committed 2 MB
  real-artifact fixture (complete header of TheBloke TinyLlama-1.1B Q4_K_M)
  must parse to the exact same values the Python reader produced:
  version 3, 201 tensors, 23 KV, arch llama, ctx 2048, file_type 15,
  total_params 1,100,048,384, first tensor `output.weight` (2048×32000).
- `ModelStoreTest.fullRealModelIfPresent` — when the 638 MB full model is on
  disk (`/opt/data/cache/scratch/tinyllama-full.gguf`), a full import run
  asserts sha256 `9fecc3b3…2776a0`, 201 tensors, 1,100,048,384 params,
  668,788,096 bytes. Skipped (not failed) on machines without it.
- `EnvelopeTest` — the same-kernel invariants (identical protocol/memory/
  evidence across runtimes) + every rung rule, mirroring `test_capability_envelope.py`.

## Repo layout

```
app/
  settings.gradle.kts, build.gradle.kts, gradle.properties
  gradle/wrapper/...                    (wrapper: gradle 8.7)
  app/
    build.gradle.kts
    src/main/AndroidManifest.xml
    src/main/java/com/lola/aigentic/
      Gguf.kt          (header parser, port of lola_gguf.py)
      Envelope.kt      (port of lola_capability_envelope.py — android edition)
      ModelStore.kt    (import/store/remove, port of lola_gguf.ModelStore)
      Preferences.kt   (font/TTS/template/instruction/chat-style, port of lola_preferences.py)
      MainActivity.kt  (WebView + SAF import + Android TTS + network check)
    src/main/assets/index.html          (the UI)
    src/main/res/...
    src/test/java/com/lola/aigentic/    (JVM unit tests)
    src/test/resources/tinyllama-1.1b-head-2mb.gguf  (real-artifact fixture, 2 MB)
```

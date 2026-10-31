# LOLA Aigentic — portable Android runtime

Android **source code** intended to produce an installable APK for the portable rung of LOLA
(one kernel, three runtimes — see `docs/superpowers/specs/capability-envelope-v1.md`
and PR #72). The Python/Termux `lola_mobile.py` web UI stays as the development
surface; this APK is the on-phone runtime for users who don't have Termux.

## Release state and no-GGUF default

Draft [PR #239](https://github.com/mohd012z/lola/pull/239) contains the
**provider-first, GGUF-free** chat repair. No full Android Gradle build, APK
signature/alignment, or device installation has been verified for this draft.
Keep PR #230 unchanged and PR #239 as draft until the tests execute.

For a phone-only route that requires **no laptop, paid GitHub runner or model
weights**, see [the Android build guide](docs/ANDROID_PHONE_ONLY_NO_PAID_BUILD_2026-10-31.md).
The actively maintained Code on the Go IDE supports Android-device Gradle
projects; actual compatibility with this branch remains to be demonstrated.

## What it is

- **Standalone Android app** (Kotlin + WebView, `com.lola.aigentic`).
- **Optional legacy GGUF import from Android storage** — SAF document picker (no storage
  permission needed): pick any `.gguf` from Files/Downloads/SD, and
  `ModelStore` validates the header (magic/version/metadata/tensors) and
  copies it into app storage with a sha256 sidecar.
- **Kotlin GGUF parser** — faithful port of `lola_gguf.py`, verified
  cross-language against the real TinyLlama-1.1B Q4_K_M artifact (same
  total_params, same tensor names — see `GgufTest.realTinyLlamaSliceMatchesPythonParser`).
- **Capability envelope** — shared kernel protocol and evidence labels.
  In this Aigentic Android build, L5/L6 are **not executable**: imported GGUF
  data is storage only. L7 is an **attempt-eligible** remote route only when
  the selected chat has an explicitly enabled provider **and** Android reports
  network connectivity. Endpoint success is not confirmed until a real reply.
  L0 deterministic tools work without models or network; L1–L4/L8 denote
  framework labels, not separately executed on-device language models.
- **Settings** — font size (10-40, rem-scaled WebView), **real Android
  TextToSpeech** (not just a flag: a working speak/test button), chat style,
  system template, standing instruction — persisted per device.

## What it is NOT (honest scope)

- No on-device generative inference in this Aigentic module. Importing or
  activating GGUF never unlocks L5/L6 here. A compatible user-enabled remote
  AI provider is the existing way to obtain generative responses without GGUF;
  availability, quota, network and API costs depend on that provider.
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

GitHub Actions is currently blocked before Android build steps (see issue #231).
Do not assume that a workflow badge or PR source commit represents a verified APK.

## Build without paid GitHub Actions minutes

You can build this Aigentic APK without GitHub Actions runner minutes using an
Android SDK toolchain. This may be on a computer **or directly on an Android
phone** using a compatible mobile IDE. The toolchain needs JDK 17+, platform
**34**, and an installed build-tools **34.0.0 or newer** pair containing `apksigner` and `zipalign` for the full verification script. The command uses Gradle dependencies and may need internet on first
run; it does not call the OpenAI API or consume GitHub Actions minutes.

```bash
cd app
export ANDROID_HOME="$HOME/Android/Sdk"  # replace with your SDK location
bash build-local-apk.sh
```

The script runs `:app:testDebugUnitTest`, **`:app:lintDebug`**, and `:app:assembleDebug`, verifies the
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
apps" for your file manager). For provider-first AI, skip the legacy Model Store and open **AI Providers**.
Importing GGUF is optional and does not execute on-device text generation.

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

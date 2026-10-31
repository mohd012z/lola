# LOLA: real non-GGUF LLM pilot (isolated Android project)

**What this is:** A standalone Android app with package `com.lola.litertpilot` that uses Google's **LiteRT-LM 0.18.0** Kotlin runtime to initialize a real model and generate text **on-device**. It is not connected to the production LOLA Aigentic ChatRunner yet. This separate pilot does not modify the production Gradle project or require an online LLM provider. **No APK, local inference, signature, or installation has been verified yet.**

## Why standalone?

The main Aigentic project currently uses Gradle 8.7, AGP 8.5.2 and Kotlin 1.9.24. The latest LiteRT-LM Kotlin AAR carries newer Kotlin metadata. This independent build uses Kotlin **2.4.21**, which JetBrains documents as compatible with Gradle 8.7 and AGP 8.5.2. Source compatibility does **not** establish successful packaging or hardware performance.

See official sources:
- https://developer.android.com/agents/skills/device-ai/litert/litert-lm/skill
- https://developers.google.com/edge/litert-lm/android
- https://kotlinlang.org/docs/gradle-configure-project.html

## Model and provenance

- Model: **Qwen3-0.6B LiteRT-LM**, file `Qwen3-0.6B.litertlm` (approximately 614 MB)
- License: Apache-2.0 according to the official model card
- Original: https://huggingface.co/litert-community/Qwen3-0.6B/blob/main/Qwen3-0.6B.litertlm
- Official download: https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm
- SHA-256 pinned in `PilotActivity`: `c5f39b4191926786c3e6668b62af4d6eb15248dfc7a5348252a9b406f33f2108`

The app does **not** download the file automatically. Download it through the model card with your browser if the model terms and device storage are suitable, then select that exact file using Android Files. The pilot copies it to app-private storage, computes SHA-256, rejects an unexpected file, and initializes the CPU backend on a single owner executor. There is no API key, subscription, local GGUF dependency, or network permission.

## Phone-only build using the main repository Gradle wrapper

With Code on the Go or another authorized Android SDK 34 toolchain, open the repository's outer `app/` folder. The pilot is a **separate Gradle root**, so use:

```bash
cd app
./gradlew -p experimental/litertlm-pilot assembleDebug --no-daemon --stacktrace
```

Do not run the production Aigentic Gradle tasks to compile the pilot. The output path, if Gradle succeeds, is:

```text
app/experimental/litertlm-pilot/build/outputs/apk/debug/litertlm-pilot-debug.apk
```

The basename is **provisional** until the actual Gradle output is inspected. Verify the exact artifact path, signing, alignment, checksum, and installation before sharing an APK.

## End-to-end acceptance checks

1. Run the above Gradle build and record the first compiler/packaging failure, if any. The latest Kotlin version or runtime AAR may require further adjustments.
2. Confirm Android installs the pilot alongside, not over, `com.lola.aigentic`.
3. Use the standard Android Documents picker and select `Qwen3-0.6B.litertlm`; verify the pinned SHA-256 passes.
4. Initialize CPU inference. Record time-to-first-ready, RAM usage, device temperature, and any engine errors.
5. Enter an original two-sentence prompt; verify a nonempty response generated while airplane mode is active, **after** model initialization.
6. Restart app and repeat; note whether model-copy and engine loading behave correctly.
7. Close the app mid-inference and test that restart does not corrupt app storage.

No step above has yet been executed on an Android device. Mark all runtime gates **UNVERIFIED** until actual output is captured.

## Integration gate after pilot passes

After a real device run, introduce a `LocalGenerationBackend` interface under the main Aigentic source and route `ChatRunner` to the local backend **only when that engine reports READY**. Do not automatically switch to a paid provider or execute external instructions. Keep model memory ownership single-threaded and tools restricted. Test per-session provenance and provider/local-mode consent. Keep the research-source collector separate from the inference engine: cached citations feed retrieval, not model training.

**Decision:** experiment only; no merge to `main`, PR #239 or PR #230 until compiled, executed and reviewed.

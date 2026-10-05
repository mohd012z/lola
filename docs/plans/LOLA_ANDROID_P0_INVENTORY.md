# LOLA Android B+ — P0 Integration Inventory

Status: P0 boundary freeze
Parent spec: `docs/plans/LOLA_ANDROID_NATIVE_HYBRID_SPEC.md`

## Evidence-backed inventory

### Existing Android/native assets
- `android/aura_native/`: existing native AURA host/build work. Preserve; integrate through a narrow adapter.
- `android/aura_mnn_native/`: existing MNN native adapter. Preserve; do not treat it as the text-LLM backend.
- `android/aura_mnn_native/MNN_ADAPTER_CONTRACT.md`: current contract is specifically MNN Diffusion/SD1.5-oriented. It is an image-generation path, not evidence of chat inference.

### Existing mobile/runtime assets
- `lola_mobile.py`: Android-friendly Termux/local-web runtime. It already owns local model storage, GGUF import/list/remove, profiles, capability envelopes, APK/runtime tooling and local state. It is a useful behavior/reference surface but is not the new native Android UI.
- `lola_gguf.py`: deterministic GGUF parser + `ModelStore`. It validates/imports/describes GGUF; it explicitly does not execute model inference.
- `START_LOLA_ANDROID.sh`: legacy/mobile launch path; preserve for compatibility until the native APK path is verified.

### Existing CI
- `.github/workflows/aura-mnn-native-build.yml`: native MNN-oriented CI exists.
- No evidence at P0 of a complete Android application Gradle/Compose APK pipeline in the existing `android/` tree.

## Boundary decisions

1. **LOLA remains control plane.** Android UI and engines are adapters; provider outputs never become authoritative state directly.
2. **GGUF metadata != inference.** Reuse the existing Python GGUF parser semantics where useful, but add a real Android inference backend separately.
3. **MNN Diffusion != chat LLM.** Existing MNN diffusion integration remains an AURA image capability. Do not route text chat into it unless a separately verified MNN LLM adapter is introduced.
4. **Local-first.** `LOCAL_ONLY` must work without network or provider credentials.
5. **External AI is optional.** OpenAI/compatible providers sit behind `provider-api`; network/provider failure must fall back according to routing policy.
6. **No embedded secrets.** API credentials must not be source constants, Android resources, assets, logs, or committed configuration.
7. **Models remain external to APK.** User-imported GGUF models live outside the packaged APK and are validated before load.
8. **Native shell is additive.** Existing Termux/web workflows remain untouched until native parity is proven.
9. **arm64-v8a first.** Initial native inference qualification targets modern Android arm64; other ABIs are later gates.
10. **Compilation is insufficient.** Build, install, launch, local inference, offline behavior, failover and lifecycle must be evidenced before GREEN.

## New module ownership

- `android/app`: application composition, navigation, Android lifecycle.
- `android/provider-api`: provider and routing contracts only; no vendor implementation.
- `android/engine-local-gguf`: llama.cpp/GGUF Android inference adapter.
- `android/engine-mnn`: future verified text-MNN adapter only; must not alias the existing diffusion adapter.
- `android/provider-openai`: optional external OpenAI adapter.
- `android/core-runtime`: LOLA Android orchestration, router, resource governor and bridge boundary.
- `android/data-memory`: provider-independent Android persistence/context boundary.
- feature modules: UI only; no direct vendor/provider calls.

## Required P1 proof

P1 may create only the reproducible Android shell/build boundary. P1 is GREEN only when CI can run Android unit tests and `assembleDebug`, and the produced APK artifact can be identified. Device/runtime proof remains P9.

## Required P2 contract proof

Before provider/router production code, tests must establish:
- local provider is preferred in AUTO when healthy and capable;
- LOCAL_ONLY never calls external providers;
- offline mode never calls external providers;
- external escalation requires explicit enablement;
- provider failure returns to LOLA/router and follows deterministic fallback;
- secrets are not part of provider metadata/loggable request objects.

## P0 result

Integration boundaries are frozen. No existing AURA/MNN, GGUF parser, mobile web UI, or legacy Android launcher is to be deleted or repurposed as proof of native APK capability.
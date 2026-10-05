# AURA MNN Android Native Boundary

This directory is the **canonical production generation boundary** for LOLA/AURA MNN execution on Android.

## Supported native target

The first supported Android ABI is `arm64-v8a`. Other ABIs are rejected at configure time until separately tested.

The canonical C ABI uses opaque integer handles (`int64_t`) rather than raw C++ context pointers. ABI version 1 exports:

- `aura_mnn_create(model_path, backend)`
- `aura_mnn_generate(handle, prompt, output_path, width, height, steps, seed)`
- `aura_mnn_cancel(handle)`
- `aura_mnn_destroy(handle)`
- `aura_mnn_runtime_version()`
- `aura_mnn_abi_version()`
- `aura_mnn_backend_name(handle)`

Android/JNI glue should bind only to this contract for MNN generation.

## Audited dependency pin

The audited upstream baseline is Alibaba MNN `3.6.1` at immutable commit `d407447ed56c4121a11ccbd266dc184ca1ead0c2`. `MNN_PIN.cmake` records the source identity. The build does not silently fetch a moving MNN revision.

## Current implementation status

`src/aura_mnn_cpu_adapter.cpp` is the real CPU diffusion adapter. With `AURA_MNN_ENABLE_REAL=ON`, CMake requires the exact pinned MNN source checkout, enables the required MNN diffusion build pieces, and links `aura_mnn_native` against the real `diffusion` and `MNN` targets.

`src/aura_mnn_native_stub.cpp` remains a deliberately fail-closed build stub for ABI-shape checks when the real adapter is disabled. Stub success must never be treated as inference or qualification evidence.

Phase 1 remains CPU-only. OpenCL production enablement requires separate device qualification and is not implied by MNN capability or source configuration.

## Production authority

A successful native return is transport/execution evidence only. Production MNN execution also requires AURA production admission derived from the accepted device-qualification/attestation path, and generated output must pass AURA validation and evidence handling.

CI can prove the pinned Android build and exported ABI symbols. It does **not** prove successful generation on a physical Android device. Physical-device proof remains a separate requirement before claiming production-ready device execution.

## Secondary native tree

`android/aura_native` is compatibility/introspection-only during migration. It exposes a different raw-pointer ABI and must not be linked as the production generator. Useful introspection concepts may be migrated later only after ownership and lifetime issues are corrected.

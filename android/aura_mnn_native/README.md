# AURA MNN Android Native Boundary

This directory defines the first concrete Android NDK boundary for LOLA/AURA MNN execution.

## Initial ABI
The first supported ABI is `arm64-v8a`. Other ABIs are rejected at configure time until separately tested.

## Stable C symbols
- `aura_mnn_create(model_path, backend)`
- `aura_mnn_generate(handle, prompt, output_path, width, height, steps, seed)`
- `aura_mnn_cancel(handle)`
- `aura_mnn_destroy(handle)`
- `aura_mnn_runtime_version()`

The C ABI is intentionally smaller than the MNN implementation so Android/JNI glue does not become an execution-policy layer.

## Current implementation status
`src/aura_mnn_native_stub.cpp` is deliberately fail-closed. It proves the build/symbol boundary only and returns negative error codes. It is **not** an inference engine and must not produce qualification evidence.

## Real integration gate
A later device integration must provide a compatible Android MNN build and implement the same ABI. Do not silently download or commit opaque native binaries or model weights. Record the actual MNN runtime/backend/model identity in `DeviceBenchmarkManifest`.

## Authority
Native exit success remains transport evidence only. Generated output must still pass the existing AURA `ImageArtifactValidator`, evidence, telemetry and qualification chain before production routing.

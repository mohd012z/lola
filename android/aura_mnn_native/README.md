# AURA MNN Android Native Boundary

This directory defines the Android NDK boundary for LOLA/AURA MNN execution.

## Initial ABI
The first supported ABI is `arm64-v8a`. Other ABIs are rejected at configure time until separately tested.

## Stable C symbols
- `aura_mnn_create(model_path, backend)`
- `aura_mnn_generate(handle, prompt, output_path, width, height, steps, seed)`
- `aura_mnn_cancel(handle)`
- `aura_mnn_destroy(handle)`
- `aura_mnn_runtime_version()`

The C ABI is intentionally smaller than the MNN implementation so Android/JNI glue does not become an execution-policy layer.

## Audited dependency pin
The initial audited upstream baseline is Alibaba MNN `3.6.1` at immutable commit `d407447ed56c4121a11ccbd266dc184ca1ead0c2`. `MNN_PIN.cmake` records this identity and required diffusion build capabilities. The build never silently downloads MNN.

## Current implementation status
`src/aura_mnn_native_stub.cpp` remains deliberately fail-closed. It proves the ABI/build shape only and returns negative error codes. It is **not** an inference engine and must not produce qualification evidence.

`AURA_MNN_ENABLE_REAL=ON` currently fails configuration even when the pinned checkout is supplied. This is intentional: dependency pinning must not make an unimplemented adapter look operational.

## Real integration gate
A later reviewed change must implement the stable ABI against the pinned MNN source tree, then prove CPU correctness on a physical Android device before OpenCL qualification. Do not commit opaque native binaries or model weights. Record the actual runtime/backend/resource-set identity in `DeviceBenchmarkManifestV2`.

## Authority
Native exit success remains transport evidence only. Generated output must still pass the existing AURA `ImageArtifactValidator`, evidence, telemetry and qualification chain before production routing.

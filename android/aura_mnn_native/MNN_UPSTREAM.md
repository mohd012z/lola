# MNN upstream integration baseline

LOLA/AURA must integrate against an explicit MNN source revision; never an unversioned downloaded binary.

## Verified upstream capability
Official MNN documentation provides an Android diffusion build path and text-to-image runtime. The diffusion build enables low-memory mode, diffusion, image codecs, OpenCL and transformer fusion. Current upstream diffusion documentation describes Stable Diffusion and Sana support and uses a resource directory rather than one monolithic model file.

## Required model resource identity
For Stable Diffusion, the resource directory includes at least:
- `text_encoder.mnn`
- `unet.mnn`
- `vae_decoder.mnn`
- `tokenizer.mtok`

LOLA must hash the complete required resource set and record each file identity. A single `model.mnn` hash is not sufficient evidence for diffusion.

## Android build baseline
The upstream Android diffusion build enables:
- `MNN_LOW_MEMORY=ON`
- `MNN_BUILD_DIFFUSION=ON`
- `MNN_IMGCODECS=ON`
- `MNN_OPENCL=ON`
- `MNN_SEP_BUILD=OFF`
- `MNN_SUPPORT_TRANSFORMER_FUSE=ON`

The LOLA native target remains `arm64-v8a` for the first physical benchmark.

## Backend policy
CPU is the correctness fallback. OpenCL is a benchmark candidate, not an assumption. Backend identity must be observed and written into `DeviceBenchmarkManifest`.

A reported MNN 3.6.0 OpenCL regression on Adreno 830 means LOLA must not promote a runtime solely because it is newer. The physical benchmark must compare validator-approved output and retain the exact MNN revision/device/backend identity.

## Pinning gate
Before replacing the fail-closed stub:
1. choose an exact upstream MNN release/tag or commit;
2. record that immutable revision in this repository;
3. build from source for `arm64-v8a`;
4. preserve the existing `aura_mnn_*` C ABI;
5. run CPU first as a correctness baseline;
6. run OpenCL separately when available;
7. only validator-approved artifacts become positive evidence.

No model weights or opaque MNN binaries are committed by this step.

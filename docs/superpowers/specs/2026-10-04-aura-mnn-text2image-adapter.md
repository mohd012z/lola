# AURA MNN Text-to-Image Adapter Design

## Intent
Add LOLA's first concrete image-generation execution boundary while preserving the existing authority chain. MNN starts as an UNKNOWN, benchmark-only backend. Successful native execution is not equivalent to a valid artifact or production qualification.

## Scope
First milestone supports text-to-image only:
- prompt
- width / height
- inference steps
- seed
- output path managed by the adapter/runtime

Deferred: img2img, image-to-video, text-to-video, LoRA, ControlNet, automatic model download, model marketplace, semantic quality scoring, speculative parallel generation, and production auto-promotion.

## Architecture
`Kernel_AI -> AURA -> capability probe -> explicit BENCHMARK selection -> MNNTextToImageAdapter -> MNNBridge -> temporary output -> ImageArtifactValidator -> evidence -> telemetry -> qualification`

The adapter is a translation boundary. AURA owns delegation. MNN owns inference. Existing validators own artifact validity. Qualification owns UNKNOWN/QUALIFIED/REJECTED. Adaptive selector owns production routing.

## Contracts
### MNNGenerationRequest
Immutable normalized request:
- prompt: non-empty bounded UTF-8 text
- width / height: positive bounded integers and multiples required by configured backend
- steps: bounded positive integer
- seed: explicit integer; no hidden random seed mutation inside adapter
- model_path: supplied by trusted engine configuration, not prompt/user shell text
- output_format: initially PNG or WebP if validator supports it

### MNNBridge
Interface implemented independently of AURA:
- `generate(request, output_path) -> BridgeResult`
- no qualification or episode authority
- no direct telemetry authority
- must return bounded normalized diagnostics

Implementations:
1. `SubprocessMNNBridge` for desktop/local benchmark integration.
2. Future `AndroidJniMNNBridge` with the same LOLA-facing contract.
3. `FakeMNNBridge` in tests only; never registered as a production provider.

### BridgeResult
Contains only execution facts:
- exit/success state
- elapsed execution information if bridge has it
- output path
- bounded backend/version diagnostic
It cannot claim artifact validity.

## Benchmark-only gate
The concrete MNN provider is admitted only when:
1. MNN capability probe is READY_FOR_BENCHMARK.
2. AURA selection mode is explicitly BENCHMARK while qualification is UNKNOWN.
3. The request satisfies bounded generation policy.
4. Model/runtime paths come from trusted engine configuration.

There is no implicit fallback from PRODUCTION to BENCHMARK.

## Execution flow
1. Normalize/validate generation request before native execution.
2. Create a unique temporary output target under an adapter-controlled directory.
3. Invoke bridge with bounded timeout/cancellation contract.
4. Treat bridge/process success as untrusted execution output.
5. Require output file to exist within the controlled output location.
6. Run existing ImageArtifactValidator.
7. Only validated output becomes ArtifactEvidence/SHA-256 evidence.
8. Instrumented runtime records success/failure telemetry.
9. Qualification consumes repeated measured evidence.
10. Only downstream qualification may move MNN from UNKNOWN to QUALIFIED.

## Security boundaries
- Never construct a shell command string from prompt text.
- Subprocess bridge uses argv and `shell=False`.
- Prompt is transported as an argument/file/stdin according to the concrete MNN CLI contract, never interpolated into a shell.
- Runtime/model/output paths are normalized and constrained.
- Output path traversal or bridge-returned foreign path is rejected.
- Diagnostics are bounded and must not include environment dumps, credentials, model contents, generated image bytes, or full prompt unless explicitly required for local execution; stored telemetry/evidence excludes prompt text.
- Timeout/cancellation kills or terminates the child according to platform capability and returns a deterministic failure class.
- Adapter performs no network access and no automatic downloads.

## Resource policy
The first adapter does not pretend to know peak Android RAM, thermals, battery draw, or OpenCL performance. Those remain benchmark/device evidence. Width, height, steps, timeout, and output size are bounded to prevent accidental unbounded jobs.

## Artifact authority
`process exit 0 != valid image`.
A bridge can succeed while producing a missing, malformed, truncated, wrong-format, or foreign-path artifact. Such cases are generation failures until the existing validator proves the artifact.

## CI strategy
Repository CI is not evidence that real MNN inference works unless MNN and a compatible model are actually installed in that runner. CI therefore uses a deterministic fake bridge to prove:
- request normalization
- benchmark gating
- path containment
- timeout/error propagation
- validator/evidence integration
- telemetry authority boundaries

Real MNN generation is a separate device benchmark gate and must be reported as UNKNOWN until executed on an actual compatible runtime/model/device.

## Android evolution
Android implementation should replace only the bridge:
`MNNTextToImageAdapter -> AndroidJniMNNBridge -> libMNN/native diffusion`
The AURA request, validation, evidence, telemetry, qualification, and selector layers remain unchanged.

## Failure model
- probe blocked -> do not execute
- production + UNKNOWN -> do not execute
- invalid request -> reject before bridge
- timeout/cancel -> fail deterministically
- native non-zero/error -> fail
- missing output -> fail
- output outside controlled directory -> fail
- invalid image -> fail validation
- telemetry failure -> must not rewrite a validated execution outcome
- repeated benchmark failure -> qualification may reject according to existing policy

## Acceptance criteria
1. UNKNOWN MNN can execute only under explicit BENCHMARK admission.
2. Production routing remains QUALIFIED-only.
3. Prompt cannot become shell syntax.
4. Native success cannot bypass image validation.
5. Foreign/missing/malformed outputs fail closed.
6. Validated artifact flows into existing evidence and telemetry machinery.
7. Fake bridge tests are clearly identified as contract tests, not real MNN benchmarks.
8. Android JNI can be added later without changing AURA's public generation contract.

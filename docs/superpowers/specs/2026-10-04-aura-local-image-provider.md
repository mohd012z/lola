# AURA Local Image Provider Design

## Intent
Add LOLA's first real local text-to-image execution boundary without coupling Kernel_AI, AURA-SEED, or ProviderRuntime to any specific image engine. The adapter must execute a configured local command, consume a real generated image artifact, and return its bytes as an untrusted ProviderResult for the already-merged independent validation/evidence path.

## Scope
This slice adds `media.image.generate` only. Image editing and video generation remain separate later slices. The adapter is engine-neutral: a local Stable Diffusion/ComfyUI/ONNX/other wrapper can be configured behind it later without changing LOLA cognition or runtime contracts.

## Architecture
`Kernel_AI -> ExecutionCapsule -> AuraSeed -> ProviderRuntime -> LocalImageProvider -> local engine process -> image bytes -> ArtifactValidator -> evidence -> AuraEpisodeBridge -> CognitiveEpisode`

The local engine process is an execution dependency, not an authority. It cannot mark output verified and cannot mutate AURA job state directly.

## Provider contract
`LocalImageProvider` implements the existing `ProviderAdapter` protocol and declares `media.image.generate`.

Configuration is explicit and immutable:
- `provider_id`
- executable/command template
- working directory (optional)
- output path template
- timeout seconds
- maximum process-output capture
- accepted image media types/extensions

The command template receives only bounded placeholders derived from ProviderRequest: prompt/goal, job ID, output path, and optional reference manifest path. Shell interpolation is forbidden; invocation uses an argument vector with `shell=False` semantics.

## Artifact flow
1. ProviderRuntime transitions QUEUED -> RUNNING.
2. LocalImageProvider creates a per-job temporary workspace.
3. It expands an allowlisted argument template without invoking a shell.
4. Local process executes with a finite timeout.
5. Non-zero exit, timeout, missing output, symlink output, non-regular file, or output outside the workspace fails closed.
6. Adapter reads bounded output bytes and derives media type from an allowlisted extension/signature policy.
7. Adapter returns ProviderResult only; it does not create verification evidence.
8. Existing ProviderRuntime checks provider/capability identity and transitions to VALIDATING.
9. Independent ArtifactValidator produces SHA-256 evidence; only then can the episode become VERIFIED.

## Security and resource boundary
- No `shell=True`.
- No arbitrary environment inheritance requirement; adapter supplies a minimal/explicit environment overlay.
- Per-job isolated temporary directory.
- Output must resolve inside that directory.
- Symlinks are rejected.
- Timeout is mandatory and positive.
- Process stdout/stderr are bounded before being placed in diagnostics.
- Artifact byte size is bounded before reading into memory and again by ArtifactValidator.
- The provider cannot select a remote URL in this slice.
- No automatic model download.
- No privileged execution.

## Router behavior
A lightweight local-provider registration helper will advertise the provider to AuraSeed only when its configured executable is resolvable and the adapter passes a health probe. The deterministic mock remains available for tests but is never silently substituted for a requested real provider in production. Missing local capability is BLOCKED/FAILED, not fake success.

## Validation
The existing generic ArtifactValidator remains the authority for basic evidence. This slice adds an `ImageArtifactValidator` extension that verifies an allowlisted image signature (PNG/JPEG/WebP) independently of the filename before positive evidence is emitted. Semantic quality scoring is deferred; a structurally valid image is not automatically a good image.

## Storage
Full generated artifacts remain ephemeral in this slice after ProviderResult consumption. CAS persistence is still deferred. Evidence stores content hash, size, media type, provider identity, capability, and validator identity. A later CAS slice can persist the exact bytes without changing the provider interface.

## Failure model
- executable unavailable -> provider not registered / job blocked
- timeout -> FAILED
- non-zero process exit -> FAILED
- output missing -> FAILED
- path escape or symlink -> FAILED
- unsupported/forged image signature -> validation FAILED
- oversized output -> FAILED before unbounded memory read
- provider exception -> existing ProviderRuntime normalizes to FAILED
- terminal job re-execution -> existing ProviderRuntime rejects

## Acceptance criteria
- A controlled local fixture command can generate a real PNG and traverse the full AURA runtime to a VERIFIED CognitiveEpisode.
- Shell metacharacters in a prompt remain data, not executable syntax.
- Missing/escaped/symlink/oversized/forged outputs fail closed.
- No network dependency is introduced.
- Existing deterministic provider tests remain green.
- Full LOLA regression suite remains green.

## Deferred
Image-to-image/editing, GPU/model discovery, model lifecycle/downloads, semantic image scoring, streaming previews, CAS artifact persistence, LAN providers, remote providers, and text/image-to-video.
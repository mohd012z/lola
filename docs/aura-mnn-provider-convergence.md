# AURA MNN provider convergence

MNN is benchmark-only. The MNN-specific layer executes inference and returns the existing `ProviderResult` contract. Artifact validity, SHA-256 evidence, lifecycle state, telemetry and qualification remain owned by LOLA's existing runtime layers.

Flow: `Probe -> benchmark admission -> MNNImageProvider -> MNNTextToImageAdapter -> MNNBridge -> ProviderResult -> ProviderRuntime -> ImageArtifactValidator -> ArtifactEvidence -> InstrumentedProviderRuntime -> TelemetryStore -> Qualification`.

A fake bridge proves integration contracts only. It is not evidence of real MNN inference. Production routing remains blocked until real-device/model benchmarks provide measured evidence and existing qualification policy returns QUALIFIED.

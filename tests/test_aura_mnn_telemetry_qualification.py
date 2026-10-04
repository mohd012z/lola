import base64
from pathlib import Path

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_engine_qualification import QualificationPolicy, qualify_engine
from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_instrumented_runtime import InstrumentedProviderRuntime
from lola_aura_mnn_adapter import MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_mnn_provider import MNNImageProvider, MNNProviderConfig
from lola_aura_provider_runtime import ProviderRuntime
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule
from lola_aura_telemetry import RuntimeSnapshot, TelemetryStore
from lola_aura_validation import ImageArtifactValidator

CAP = "media.image.generate"
PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")


class FakeMNNBridge:
    """Deterministic contract fixture only; not real MNN inference evidence."""
    def __init__(self, payload=PNG):
        self.payload = payload

    def generate(self, request, output_path):
        Path(output_path).write_bytes(self.payload)
        return BridgeResult(True, str(output_path), 7, "fixture")


class FixedProbe:
    def snapshot(self, path="."):
        return RuntimeSnapshot(available_ram_mb=2048, available_storage_mb=8192)


def ready_probe():
    return ProbeResult(
        "mnn-diffusion", ProbeStatus.READY_FOR_BENCHMARK, "arm64",
        True, True, 1, AcceleratorState.UNKNOWN,
    )


def build_stack(tmp_path, payload=PNG):
    aura = AuraSeed()
    aura.register(CapabilityProvider("mnn-diffusion", (CAP,), "LOCAL", 0.90, 1.0, True))
    bridge = AuraEpisodeBridge(aura)
    adapter = MNNTextToImageAdapter(FakeMNNBridge(payload), str(tmp_path / "out"))
    provider = MNNImageProvider(
        MNNProviderConfig("mnn-diffusion", "fixture-model.mnn", ready_probe(), benchmark_mode=True),
        adapter,
    )
    raw = ProviderRuntime(aura, bridge, {provider.provider_id: provider}, ImageArtifactValidator(max_payload_bytes=1024))
    store = TelemetryStore()
    instrumented = InstrumentedProviderRuntime(raw, store, probe=FixedProbe(), clock=lambda: 1.0)
    return aura, bridge, instrumented, store


def submit_and_run(bridge, runtime, trace):
    job, _ = bridge.submit(trace, trace, CAP, ExecutionCapsule(goal="benchmark fixture", quality_floor=0.9))
    return runtime.execute(job.job_id)


def test_one_validated_success_records_telemetry_but_remains_unknown(tmp_path):
    _, bridge, runtime, store = build_stack(tmp_path)
    evidence = submit_and_run(bridge, runtime, "mnn-one")
    sample = store.recent("mnn-diffusion", CAP)[-1]
    assert sample.success is True
    assert sample.artifact_bytes == evidence.byte_length
    assert sample.available_ram_mb == 2048
    assert sample.available_storage_mb == 8192
    result = qualify_engine(store, "mnn-diffusion", CAP)
    assert result.status == "UNKNOWN"
    assert result.successes == 1


def test_three_validated_successes_can_qualify_under_existing_policy(tmp_path):
    _, bridge, runtime, store = build_stack(tmp_path)
    for i in range(3):
        submit_and_run(bridge, runtime, f"mnn-ok-{i}")
    result = qualify_engine(store, "mnn-diffusion", CAP, QualificationPolicy(minimum_successes=3, minimum_success_rate=1.0))
    assert result.status == "QUALIFIED"
    assert result.qualified is True
    assert result.samples == 3
    assert result.successes == 3


def test_invalid_artifact_records_failure_and_cannot_qualify(tmp_path):
    _, bridge, runtime, store = build_stack(tmp_path, b"not-an-image")
    job, _ = bridge.submit("mnn-bad", "mnn-bad", CAP, ExecutionCapsule(goal="bad fixture", quality_floor=0.9))
    try:
        runtime.execute(job.job_id)
    except RuntimeError:
        pass
    else:
        raise AssertionError("invalid artifact unexpectedly succeeded")
    sample = store.recent("mnn-diffusion", CAP)[-1]
    assert sample.success is False
    assert sample.artifact_bytes == 0
    result = qualify_engine(store, "mnn-diffusion", CAP)
    assert result.qualified is False
    assert result.status == "UNKNOWN"
    assert result.failures == 1

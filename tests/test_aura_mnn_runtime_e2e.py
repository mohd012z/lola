import base64
import hashlib
from pathlib import Path

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_mnn_adapter import MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_mnn_provider import MNNImageProvider, MNNProviderConfig
from lola_aura_provider_runtime import ProviderRuntime
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule, JobState
from lola_aura_validation import ImageArtifactValidator
from lola_cognitive_episode import build_episode

PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")


class FakeMNNBridge:
    """Contract fixture only; this is not evidence of real MNN inference."""
    def __init__(self, payload=PNG):
        self.payload = payload

    def generate(self, request, output_path):
        Path(output_path).write_bytes(self.payload)
        return BridgeResult(True, str(output_path), 7, "fake-mnn-contract-fixture")


def ready_probe():
    return ProbeResult(
        "mnn-diffusion", ProbeStatus.READY_FOR_BENCHMARK, "arm64",
        True, True, 1, AcceleratorState.UNKNOWN,
    )


def setup_runtime(tmp_path, payload=PNG):
    aura = AuraSeed()
    provider_meta = CapabilityProvider(
        "mnn-diffusion", ("media.image.generate",), "LOCAL", 0.90, 1.0, True
    )
    aura.register(provider_meta)
    bridge = AuraEpisodeBridge(aura)
    adapter = MNNTextToImageAdapter(FakeMNNBridge(payload), str(tmp_path / "mnn-output"))
    provider = MNNImageProvider(
        MNNProviderConfig("mnn-diffusion", "fixture-model.mnn", ready_probe(), benchmark_mode=True),
        adapter,
    )
    runtime = ProviderRuntime(
        aura, bridge, {provider.provider_id: provider}, ImageArtifactValidator(max_payload_bytes=1024)
    )
    return aura, bridge, runtime


def test_mnn_provider_reaches_verified_episode_only_after_runtime_validation(tmp_path):
    aura, bridge, runtime = setup_runtime(tmp_path)
    job, _ = bridge.submit(
        "trace-mnn", "task-mnn", "media.image.generate",
        ExecutionCapsule(goal="tiny benchmark image", quality_floor=0.9),
    )
    evidence = runtime.execute(job.job_id)
    assert aura.get_job(job.job_id).state == JobState.COMPLETED
    assert evidence.content_hash == hashlib.sha256(PNG).hexdigest()
    episode = build_episode(bridge.events("trace-mnn"), "trace-mnn")
    assert episode.outcome == "VERIFIED"
    assert episode.supporting_evidence_ids == (evidence.evidence_id,)
    assert [e["topic"] for e in bridge.events("trace-mnn")][:4] == [
        "aura.job.queued", "aura.job.running", "aura.job.validating", "aura.job.completed"
    ]


def test_mnn_provider_malformed_output_fails_without_positive_evidence(tmp_path):
    aura, bridge, runtime = setup_runtime(tmp_path, b"not-an-image")
    job, _ = bridge.submit(
        "trace-mnn-bad", "task-mnn-bad", "media.image.generate",
        ExecutionCapsule(goal="bad benchmark fixture", quality_floor=0.9),
    )
    try:
        runtime.execute(job.job_id)
    except RuntimeError:
        pass
    else:
        raise AssertionError("malformed MNN output unexpectedly validated")
    assert aura.get_job(job.job_id).state == JobState.FAILED
    episode = build_episode(bridge.events("trace-mnn-bad"), "trace-mnn-bad")
    assert episode.outcome == "FAILED"
    assert episode.supporting_evidence_ids == ()

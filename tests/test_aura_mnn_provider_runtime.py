from pathlib import Path

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_mnn_adapter import MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_mnn_provider import MNNImageProvider, MNNProviderConfig
from lola_aura_provider_runtime import ProviderRuntime
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule, JobState
from lola_aura_validation import ImageArtifactValidator

PNG = b"\x89PNG\r\n\x1a\nrest"


class FakeBridge:
    def generate(self, request, output_path):
        Path(output_path).write_bytes(PNG)
        return BridgeResult(True, str(output_path), 5, "ok")


def test_mnn_flows_through_existing_runtime_validation_and_evidence(tmp_path):
    aura = AuraSeed()
    aura.register_provider(CapabilityProvider("mnn-diffusion", ("media.image.generate",), 0.8, 1.0, True))
    capsule = ExecutionCapsule(goal="cat")
    job = aura.create_job("media.image.generate", capsule)
    aura.assign_provider(job.job_id, "mnn-diffusion")
    aura.queue_job(job.job_id)
    probe = ProbeResult("mnn-diffusion", ProbeStatus.READY_FOR_BENCHMARK, "arm64", True, True, 1, AcceleratorState.UNKNOWN)
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe, True), MNNTextToImageAdapter(FakeBridge(), str(tmp_path)))
    runtime = ProviderRuntime(aura, AuraEpisodeBridge(aura), {provider.provider_id: provider}, ImageArtifactValidator())
    evidence = runtime.execute(job.job_id)
    assert evidence.valid
    assert evidence.evidence_id.startswith("artifact:sha256:")
    assert aura.get_job(job.job_id).state == JobState.COMPLETED

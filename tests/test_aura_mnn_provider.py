from pathlib import Path
import pytest

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_mnn_adapter import MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_mnn_provider import MNNImageProvider, MNNProviderConfig
from lola_aura_provider import ProviderRequest
from lola_aura_routing import ProductionAdmission

PNG = b"\x89PNG\r\n\x1a\nrest"


class FakeBridge:
    def generate(self, request, output_path):
        Path(output_path).write_bytes(PNG)
        return BridgeResult(True, str(output_path), 4, "ok")


def probe(status=ProbeStatus.READY_FOR_BENCHMARK):
    return ProbeResult("mnn-diffusion", status, "arm64", True, True, 1, AcceleratorState.UNKNOWN)


def request():
    return ProviderRequest("job-1", "media.image.generate", "cat")


def adapter(tmp_path):
    return MNNTextToImageAdapter(FakeBridge(), str(tmp_path))


def test_provider_without_benchmark_mode_requires_production_admission(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False), adapter(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_production_admission_required"):
        provider.execute(request())


def test_benchmark_mode_still_requires_admitted_probe(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(ProbeStatus.PROBE_BLOCKED), True), adapter(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_probe_not_admitted"):
        provider.execute(request())


def test_benchmark_mode_preserves_existing_provider_contract(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), True), adapter(tmp_path))
    result = provider.execute(request())
    assert result.provider_id == "mnn-diffusion"
    assert result.capability == "media.image.generate"
    assert result.payload == PNG


def test_production_mode_accepts_matching_attested_admission(tmp_path):
    admission = ProductionAdmission("mnn-diffusion", True, "attest-123")
    config = MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False, admission)
    result = MNNImageProvider(config, adapter(tmp_path)).execute(request())
    assert result.provider_id == "mnn-diffusion"
    assert result.payload == PNG


def test_production_mode_rejects_rejected_admission(tmp_path):
    admission = ProductionAdmission("mnn-diffusion", False, "attest-rejected")
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False, admission), adapter(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_production_admission_rejected"):
        provider.execute(request())


def test_production_mode_rejects_wrong_engine_admission(tmp_path):
    admission = ProductionAdmission("other-engine", True, "attest-123")
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False, admission), adapter(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_production_admission_engine_mismatch"):
        provider.execute(request())


def test_production_mode_rejects_wrong_admission_source(tmp_path):
    admission = ProductionAdmission("mnn-diffusion", True, "generic-qualification", source="generic_telemetry")
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False, admission), adapter(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_production_admission_source_invalid"):
        provider.execute(request())


def test_production_mode_still_requires_structurally_admitted_probe(tmp_path):
    admission = ProductionAdmission("mnn-diffusion", True, "attest-123")
    provider = MNNImageProvider(
        MNNProviderConfig("mnn-diffusion", "model.mnn", probe(ProbeStatus.PROBE_BLOCKED), False, admission),
        adapter(tmp_path),
    )
    with pytest.raises(RuntimeError, match="mnn_probe_not_admitted"):
        provider.execute(request())

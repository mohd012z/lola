from pathlib import Path
import pytest

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_mnn_adapter import MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_mnn_provider import MNNImageProvider, MNNProviderConfig
from lola_aura_provider import ProviderRequest

PNG = b"\x89PNG\r\n\x1a\nrest"


class FakeBridge:
    def generate(self, request, output_path):
        Path(output_path).write_bytes(PNG)
        return BridgeResult(True, str(output_path), 4, "ok")


def probe(status=ProbeStatus.READY_FOR_BENCHMARK):
    return ProbeResult("mnn-diffusion", status, "arm64", True, True, 1, AcceleratorState.UNKNOWN)


def request():
    return ProviderRequest("job-1", "media.image.generate", "cat")


def test_provider_requires_explicit_benchmark_mode(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), False), MNNTextToImageAdapter(FakeBridge(), str(tmp_path)))
    with pytest.raises(RuntimeError, match="benchmark_mode_required"):
        provider.execute(request())


def test_provider_requires_admitted_probe(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(ProbeStatus.PROBE_BLOCKED), True), MNNTextToImageAdapter(FakeBridge(), str(tmp_path)))
    with pytest.raises(RuntimeError, match="probe_not_admitted"):
        provider.execute(request())


def test_provider_returns_existing_provider_contract(tmp_path):
    provider = MNNImageProvider(MNNProviderConfig("mnn-diffusion", "model.mnn", probe(), True), MNNTextToImageAdapter(FakeBridge(), str(tmp_path)))
    result = provider.execute(request())
    assert result.provider_id == "mnn-diffusion"
    assert result.capability == "media.image.generate"
    assert result.payload == PNG

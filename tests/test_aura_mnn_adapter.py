from pathlib import Path
import pytest

from lola_aura_engine_probe import AcceleratorState, ProbeResult, ProbeStatus
from lola_aura_mnn_adapter import MNNGenerationRequest, MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult


def ready():
    return ProbeResult("mnn-diffusion", ProbeStatus.READY_FOR_BENCHMARK, "arm64", True, True, 1,
                       AcceleratorState.UNKNOWN)


class FakeBridge:
    def __init__(self, payload=b"valid", foreign=False, fail=False):
        self.payload, self.foreign, self.fail = payload, foreign, fail
    def generate(self, request, output_path):
        if self.fail:
            return BridgeResult(False, str(output_path), 5, "failed")
        target = Path(output_path)
        if self.foreign:
            target = target.parent.parent / "foreign.png"
        target.write_bytes(self.payload)
        return BridgeResult(True, str(target), 5, "ok")


def test_request_bounds():
    with pytest.raises(ValueError): MNNGenerationRequest("", "model")
    with pytest.raises(ValueError): MNNGenerationRequest("x", "model", width=65)
    with pytest.raises(ValueError): MNNGenerationRequest("x", "model", steps=0)


def test_benchmark_mode_and_probe_are_mandatory(tmp_path):
    adapter = MNNTextToImageAdapter(FakeBridge(), str(tmp_path), lambda p: True)
    req = MNNGenerationRequest("cat", "model")
    assert not adapter.generate_benchmark(req, ready(), benchmark_mode=False).success
    blocked = ProbeResult("mnn-diffusion", ProbeStatus.PROBE_BLOCKED, "arm64", False, False, None)
    assert not adapter.generate_benchmark(req, blocked, benchmark_mode=True).success


def test_native_success_still_requires_validator(tmp_path):
    req = MNNGenerationRequest("cat", "model")
    bad = MNNTextToImageAdapter(FakeBridge(b"bad"), str(tmp_path), lambda p: False)
    assert bad.generate_benchmark(req, ready(), benchmark_mode=True).diagnostic == "artifact_validation_failed"
    good = MNNTextToImageAdapter(FakeBridge(b"valid"), str(tmp_path), lambda p: Path(p).read_bytes() == b"valid")
    assert good.generate_benchmark(req, ready(), benchmark_mode=True).success


def test_foreign_output_path_fails_closed(tmp_path):
    adapter = MNNTextToImageAdapter(FakeBridge(foreign=True), str(tmp_path / "out"), lambda p: True)
    outcome = adapter.generate_benchmark(MNNGenerationRequest("cat", "model"), ready(), benchmark_mode=True)
    assert not outcome.success
    assert outcome.diagnostic == "foreign_output_path"

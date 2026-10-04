from pathlib import Path
import pytest

from lola_aura_mnn_adapter import MNNGenerationRequest, MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult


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


def test_bridge_failure_raises(tmp_path):
    adapter = MNNTextToImageAdapter(FakeBridge(fail=True), str(tmp_path))
    with pytest.raises(RuntimeError, match="mnn_bridge_failed"):
        adapter.generate_provider_result(MNNGenerationRequest("cat", "model"), provider_id="mnn", capability="media.image.generate")


def test_foreign_output_path_fails_closed(tmp_path):
    adapter = MNNTextToImageAdapter(FakeBridge(foreign=True), str(tmp_path / "out"))
    with pytest.raises(RuntimeError, match="mnn_foreign_output_path"):
        adapter.generate_provider_result(MNNGenerationRequest("cat", "model"), provider_id="mnn", capability="media.image.generate")

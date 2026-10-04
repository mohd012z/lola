from pathlib import Path

from lola_aura_mnn_adapter import MNNGenerationRequest, MNNTextToImageAdapter
from lola_aura_mnn_bridge import BridgeResult
from lola_aura_provider import ProviderRequest, ProviderResult
from lola_aura_validation import ImageArtifactValidator

PNG = b"\x89PNG\r\n\x1a\nrest"


class FakeBridge:
    def generate(self, request, output_path):
        Path(output_path).write_bytes(PNG)
        return BridgeResult(True, str(output_path), 7, "ok")


def test_mnn_adapter_emits_provider_result_and_defers_validation(tmp_path):
    adapter = MNNTextToImageAdapter(FakeBridge(), str(tmp_path))
    request = MNNGenerationRequest("cat", "model.mnn")
    result = adapter.generate_provider_result(request, provider_id="mnn-diffusion", capability="media.image.generate")
    assert isinstance(result, ProviderResult)
    assert result.provider_id == "mnn-diffusion"
    assert result.capability == "media.image.generate"
    assert result.media_type == "image/png"
    assert result.payload == PNG
    evidence = ImageArtifactValidator().validate(result)
    assert evidence.valid
    assert evidence.evidence_id.startswith("artifact:sha256:")


def test_mnn_adapter_does_not_own_artifact_validation(tmp_path):
    class BadBridge:
        def generate(self, request, output_path):
            Path(output_path).write_bytes(b"not-an-image")
            return BridgeResult(True, str(output_path), 3, "ok")
    adapter = MNNTextToImageAdapter(BadBridge(), str(tmp_path))
    result = adapter.generate_provider_result(MNNGenerationRequest("cat", "model.mnn"), provider_id="mnn-diffusion", capability="media.image.generate")
    assert result.payload == b"not-an-image"
    assert not ImageArtifactValidator().validate(result).valid

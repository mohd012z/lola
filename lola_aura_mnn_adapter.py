"""Thin MNN execution adapter. Artifact validity remains ProviderRuntime authority."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import tempfile

from lola_aura_mnn_bridge import BridgeResult, MNNBridge
from lola_aura_provider import ProviderResult


@dataclass(frozen=True)
class MNNGenerationRequest:
    prompt: str
    model_path: str
    width: int = 512
    height: int = 512
    steps: int = 20
    seed: int = 0
    output_format: str = "png"

    def __post_init__(self) -> None:
        if not self.prompt.strip() or len(self.prompt) > 4096:
            raise ValueError("prompt must contain 1..4096 characters")
        if not self.model_path:
            raise ValueError("model_path is required")
        if not (64 <= self.width <= 2048 and 64 <= self.height <= 2048):
            raise ValueError("dimensions outside bounded policy")
        if self.width % 8 or self.height % 8:
            raise ValueError("dimensions must be multiples of 8")
        if not 1 <= self.steps <= 150:
            raise ValueError("steps outside bounded policy")
        if self.output_format.lower() not in {"png", "webp"}:
            raise ValueError("unsupported output format")


class MNNTextToImageAdapter:
    """Executes MNN and returns ProviderResult; it never validates image semantics."""

    def __init__(self, bridge: MNNBridge, output_root: str) -> None:
        self.bridge = bridge
        self.output_root = Path(output_root).resolve()
        self.output_root.mkdir(parents=True, exist_ok=True)

    def generate_provider_result(self, request: MNNGenerationRequest, *, provider_id: str,
                                 capability: str) -> ProviderResult:
        suffix = "." + request.output_format.lower()
        with tempfile.NamedTemporaryFile(prefix="mnn-", suffix=suffix,
                                         dir=self.output_root, delete=False) as tmp:
            output = Path(tmp.name).resolve()
        output.unlink(missing_ok=True)
        result: BridgeResult = self.bridge.generate(request, output)
        if not result.success:
            raise RuntimeError("mnn_bridge_failed:" + result.diagnostic[:256])
        returned = Path(result.output_path).resolve()
        try:
            returned.relative_to(self.output_root)
        except ValueError as exc:
            raise RuntimeError("mnn_foreign_output_path") from exc
        if returned != output or not output.is_file() or output.is_symlink():
            raise RuntimeError("mnn_missing_or_unexpected_output")
        payload = output.read_bytes()
        media_type = {"png": "image/png", "webp": "image/webp"}[request.output_format.lower()]
        return ProviderResult(
            provider_id=str(provider_id),
            capability=str(capability),
            media_type=media_type,
            payload=payload,
            metadata={"engine": "mnn", "elapsed_ms": result.elapsed_ms, "benchmark": True},
            diagnostics={"bridge": result.diagnostic[:2048]},
        )

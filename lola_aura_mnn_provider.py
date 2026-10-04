"""AURA provider wrapper for benchmark-admitted MNN text-to-image execution."""
from __future__ import annotations

from dataclasses import dataclass

from lola_aura_engine_probe import ProbeResult, benchmark_admitted
from lola_aura_mnn_adapter import MNNGenerationRequest, MNNTextToImageAdapter
from lola_aura_provider import ProviderRequest, ProviderResult


@dataclass(frozen=True)
class MNNProviderConfig:
    provider_id: str
    model_path: str
    probe: ProbeResult
    benchmark_mode: bool = False


class MNNImageProvider:
    capabilities = ("media.image.generate",)

    def __init__(self, config: MNNProviderConfig, adapter: MNNTextToImageAdapter) -> None:
        self.config = config
        self.adapter = adapter
        self.provider_id = str(config.provider_id)

    def execute(self, request: ProviderRequest) -> ProviderResult:
        if request.capability not in self.capabilities:
            raise ValueError(f"unsupported capability: {request.capability}")
        if not self.config.benchmark_mode:
            raise RuntimeError("mnn_benchmark_mode_required")
        if not benchmark_admitted(self.config.probe):
            raise RuntimeError("mnn_probe_not_admitted")
        generation = MNNGenerationRequest(prompt=request.goal, model_path=self.config.model_path)
        return self.adapter.generate_provider_result(
            generation,
            provider_id=self.provider_id,
            capability=request.capability,
        )

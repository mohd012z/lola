"""AURA provider wrapper for explicitly admitted MNN text-to-image execution."""
from __future__ import annotations

from dataclasses import dataclass

from lola_aura_engine_probe import ProbeResult, benchmark_admitted
from lola_aura_mnn_adapter import MNNGenerationRequest, MNNTextToImageAdapter
from lola_aura_provider import ProviderRequest, ProviderResult
from lola_aura_routing import ProductionAdmission


@dataclass(frozen=True)
class MNNProviderConfig:
    provider_id: str
    model_path: str
    probe: ProbeResult
    benchmark_mode: bool = False
    production_admission: ProductionAdmission | None = None


class MNNImageProvider:
    capabilities = ("media.image.generate",)

    def __init__(self, config: MNNProviderConfig, adapter: MNNTextToImageAdapter) -> None:
        self.config = config
        self.adapter = adapter
        self.provider_id = str(config.provider_id)

    def _require_execution_admission(self) -> None:
        if not benchmark_admitted(self.config.probe):
            raise RuntimeError("mnn_probe_not_admitted")
        if self.config.benchmark_mode:
            return

        admission = self.config.production_admission
        if admission is None:
            raise RuntimeError("mnn_production_admission_required")
        if admission.engine_id != self.provider_id:
            raise RuntimeError("mnn_production_admission_engine_mismatch")
        if admission.source != "attested_device_qualification":
            raise RuntimeError("mnn_production_admission_source_invalid")
        if not admission.accepted:
            raise RuntimeError("mnn_production_admission_rejected")
        if not admission.evidence_id.strip():
            raise RuntimeError("mnn_production_admission_evidence_missing")

    def execute(self, request: ProviderRequest) -> ProviderResult:
        if request.capability not in self.capabilities:
            raise ValueError(f"unsupported capability: {request.capability}")
        self._require_execution_admission()
        generation = MNNGenerationRequest(prompt=request.goal, model_path=self.config.model_path)
        return self.adapter.generate_provider_result(
            generation,
            provider_id=self.provider_id,
            capability=request.capability,
        )

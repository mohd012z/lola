"""Benchmark-only MNN text-to-image adapter for AURA."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import tempfile
from typing import Callable

from lola_aura_engine_probe import ProbeResult, benchmark_admitted
from lola_aura_mnn_bridge import BridgeResult, MNNBridge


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


@dataclass(frozen=True)
class MNNGenerationOutcome:
    success: bool
    output_path: str = ""
    elapsed_ms: int = 0
    diagnostic: str = ""


class MNNTextToImageAdapter:
    def __init__(self, bridge: MNNBridge, output_root: str,
                 validator: Callable[[str], bool]) -> None:
        self.bridge = bridge
        self.output_root = Path(output_root).resolve()
        self.validator = validator
        self.output_root.mkdir(parents=True, exist_ok=True)

    def generate_benchmark(self, request: MNNGenerationRequest,
                           probe: ProbeResult, *, benchmark_mode: bool) -> MNNGenerationOutcome:
        if not benchmark_mode:
            return MNNGenerationOutcome(False, diagnostic="benchmark_mode_required")
        if not benchmark_admitted(probe):
            return MNNGenerationOutcome(False, diagnostic="probe_not_admitted")
        suffix = "." + request.output_format.lower()
        with tempfile.NamedTemporaryFile(prefix="mnn-", suffix=suffix,
                                         dir=self.output_root, delete=False) as tmp:
            output = Path(tmp.name).resolve()
        # Empty placeholder must not count as output.
        output.unlink(missing_ok=True)
        result: BridgeResult = self.bridge.generate(request, output)
        if not result.success:
            return MNNGenerationOutcome(False, elapsed_ms=result.elapsed_ms,
                                        diagnostic=result.diagnostic[:2048])
        returned = Path(result.output_path).resolve()
        try:
            returned.relative_to(self.output_root)
        except ValueError:
            return MNNGenerationOutcome(False, elapsed_ms=result.elapsed_ms,
                                        diagnostic="foreign_output_path")
        if returned != output or not output.is_file():
            return MNNGenerationOutcome(False, elapsed_ms=result.elapsed_ms,
                                        diagnostic="missing_or_unexpected_output")
        try:
            valid = bool(self.validator(str(output)))
        except Exception:
            valid = False
        if not valid:
            return MNNGenerationOutcome(False, elapsed_ms=result.elapsed_ms,
                                        diagnostic="artifact_validation_failed")
        return MNNGenerationOutcome(True, str(output), result.elapsed_ms, "validated")

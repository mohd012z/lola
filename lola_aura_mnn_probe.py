"""MNN-specific preflight configuration without model loading or downloading."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Tuple

from lola_aura_engine_probe import EngineProbeConfig, ProbeResult, probe_engine


@dataclass(frozen=True)
class MNNProbeConfig:
    runtime_path: str
    model_path: str
    backend_probe_command: Tuple[str, ...] = ()
    require_opencl: bool = False
    timeout_seconds: float = 3.0


def probe_mnn(config: MNNProbeConfig) -> ProbeResult:
    return probe_engine(EngineProbeConfig(
        engine_id="mnn-diffusion",
        runtime_path=config.runtime_path,
        model_path=config.model_path,
        require_runtime=True,
        require_model=True,
        require_accelerator=config.require_opencl,
        backend_probe_command=config.backend_probe_command,
        timeout_seconds=config.timeout_seconds,
    ))

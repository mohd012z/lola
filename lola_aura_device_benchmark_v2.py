"""Diffusion-aware real-device benchmark manifest v2.

V2 binds qualification evidence to the complete resource set and execution
configuration. It coexists with v1 during migration.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
from typing import Optional

from lola_aura_diffusion_resources import DiffusionResourceSet
from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters

SCHEMA_VERSION = 2


@dataclass(frozen=True)
class DiffusionExecutionConfig:
    runtime_revision: str
    backend: str
    precision: str = "unknown"
    memory_mode: str = "unknown"
    transformer_fuse: Optional[bool] = None

    def __post_init__(self) -> None:
        if not self.runtime_revision.strip():
            raise ValueError("runtime_revision is required")
        if not self.backend.strip():
            raise ValueError("backend is required")


@dataclass(frozen=True)
class DiffusionEngineIdentity:
    engine_id: str
    runtime_version: str
    resource_set: DiffusionResourceSet
    execution: DiffusionExecutionConfig

    def __post_init__(self) -> None:
        if not self.engine_id.strip() or not self.runtime_version.strip():
            raise ValueError("engine_id and runtime_version are required")


@dataclass(frozen=True)
class DeviceBenchmarkManifestV2:
    device: DeviceIdentity
    engine: DiffusionEngineIdentity
    parameters: GenerationParameters
    measurement: BenchmarkMeasurement
    schema_version: int = SCHEMA_VERSION

    def __post_init__(self) -> None:
        if self.schema_version != SCHEMA_VERSION:
            raise ValueError("unsupported benchmark schema version")
        p = self.parameters
        if p.width <= 0 or p.height <= 0 or p.steps <= 0:
            raise ValueError("generation parameters must be positive")
        m = self.measurement
        if m.elapsed_ms < 0 or m.artifact_bytes < 0:
            raise ValueError("measurements cannot be negative")
        if m.success:
            if len(m.artifact_sha256) != 64 or m.artifact_bytes <= 0:
                raise ValueError("successful benchmark requires validated artifact evidence")
            int(m.artifact_sha256, 16)

    @property
    def resource_set_sha256(self) -> str:
        return self.engine.resource_set.sha256()

    def canonical_json(self) -> str:
        return json.dumps(asdict(self), sort_keys=True, separators=(",", ":"))

    def manifest_sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()

"""Portable real-device benchmark manifest for AURA engines.

This module records benchmark facts only. It does not execute a model or grant
qualification authority.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
from pathlib import Path
from typing import Optional

SCHEMA_VERSION = 1


@dataclass(frozen=True)
class DeviceIdentity:
    platform: str
    os_version: str
    architecture: str
    device_model: str = ""


@dataclass(frozen=True)
class EngineIdentity:
    engine_id: str
    runtime_version: str
    backend: str
    model_name: str
    model_sha256: str
    model_bytes: int


@dataclass(frozen=True)
class GenerationParameters:
    width: int
    height: int
    steps: int
    seed: int


@dataclass(frozen=True)
class BenchmarkMeasurement:
    success: bool
    elapsed_ms: int
    artifact_sha256: str = ""
    artifact_bytes: int = 0
    available_ram_mb_before: Optional[int] = None
    available_ram_mb_after: Optional[int] = None
    available_storage_mb_before: Optional[int] = None
    available_storage_mb_after: Optional[int] = None
    diagnostic: str = ""


@dataclass(frozen=True)
class DeviceBenchmarkManifest:
    device: DeviceIdentity
    engine: EngineIdentity
    parameters: GenerationParameters
    measurement: BenchmarkMeasurement
    schema_version: int = SCHEMA_VERSION

    def __post_init__(self) -> None:
        if not self.engine.engine_id.strip() or not self.engine.model_sha256:
            raise ValueError("engine identity and model hash are required")
        if len(self.engine.model_sha256) != 64:
            raise ValueError("model_sha256 must be a SHA-256 hex digest")
        int(self.engine.model_sha256, 16)
        if self.engine.model_bytes <= 0:
            raise ValueError("model_bytes must be positive")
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

    def canonical_json(self) -> str:
        return json.dumps(asdict(self), sort_keys=True, separators=(",", ":"))

    def manifest_sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()


def sha256_file(path: str, chunk_bytes: int = 1024 * 1024) -> tuple[str, int]:
    """Hash a configured model/artifact file incrementally without loading it into RAM."""
    p = Path(path)
    h = hashlib.sha256()
    total = 0
    with p.open("rb") as fh:
        while True:
            chunk = fh.read(chunk_bytes)
            if not chunk:
                break
            h.update(chunk)
            total += len(chunk)
    return h.hexdigest(), total

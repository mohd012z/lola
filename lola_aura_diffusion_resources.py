"""Canonical identity for multi-file AURA diffusion resource sets."""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
from pathlib import Path
from typing import Iterable

from lola_aura_device_benchmark import sha256_file


@dataclass(frozen=True)
class DiffusionResource:
    relative_path: str
    sha256: str
    byte_length: int

    def __post_init__(self) -> None:
        path = Path(self.relative_path)
        if path.is_absolute() or ".." in path.parts or not self.relative_path:
            raise ValueError("resource path must be a safe relative path")
        if len(self.sha256) != 64:
            raise ValueError("resource sha256 must be a SHA-256 hex digest")
        int(self.sha256, 16)
        if self.byte_length <= 0:
            raise ValueError("resource byte_length must be positive")


@dataclass(frozen=True)
class DiffusionResourceSet:
    model_family: str
    resources: tuple[DiffusionResource, ...]

    def __post_init__(self) -> None:
        if not self.model_family.strip():
            raise ValueError("model_family is required")
        if not self.resources:
            raise ValueError("at least one resource is required")
        names = [r.relative_path for r in self.resources]
        if len(names) != len(set(names)):
            raise ValueError("duplicate resource paths are not allowed")

    def canonical_json(self) -> str:
        ordered = sorted(self.resources, key=lambda r: r.relative_path)
        payload = {"model_family": self.model_family, "resources": [asdict(r) for r in ordered]}
        return json.dumps(payload, sort_keys=True, separators=(",", ":"))

    def sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()

    def total_bytes(self) -> int:
        return sum(r.byte_length for r in self.resources)


def identify_resource_set(root: str, model_family: str, required_paths: Iterable[str]) -> DiffusionResourceSet:
    """Hash only explicitly declared resources; never trust directory contents implicitly."""
    base = Path(root).resolve()
    resources = []
    for relative in required_paths:
        rel = Path(relative)
        if rel.is_absolute() or ".." in rel.parts or not str(rel):
            raise ValueError("resource path must be a safe relative path")
        target = (base / rel).resolve()
        if base not in target.parents:
            raise ValueError("resource escapes configured root")
        digest, size = sha256_file(str(target))
        resources.append(DiffusionResource(rel.as_posix(), digest, size))
    return DiffusionResourceSet(model_family, tuple(resources))


MNN_SD15_REQUIRED = (
    "text_encoder.mnn",
    "unet.mnn",
    "vae_decoder.mnn",
    "tokenizer.mtok",
)

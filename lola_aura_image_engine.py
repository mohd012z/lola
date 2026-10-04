"""Engine adapter boundary for AURA local image generation.

Keeps engine-specific command construction outside LocalImageProvider so AURA can
switch local engines without changing its routing, validation, or evidence layers.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Protocol, Tuple

from lola_aura_local_image import LocalImageConfig, LocalImageProvider


class ImageEngineAdapter(Protocol):
    """Minimal contract implemented by a local text-to-image engine adapter."""

    engine_id: str

    def build_config(self) -> LocalImageConfig:
        """Return the safe LocalImageProvider configuration for this engine."""
        ...


@dataclass(frozen=True)
class CliImageEngineAdapter:
    """Generic argv-only adapter for a local image engine CLI.

    Command arguments may use {prompt}, {job_id}, and {output}; expansion remains
    inside LocalImageProvider and execution always uses shell=False.
    """

    engine_id: str
    command: Tuple[str, ...]
    output_name: str = "image.png"
    timeout_seconds: float = 60.0
    max_artifact_bytes: int = 8 * 1024 * 1024
    max_diagnostic_chars: int = 4096

    def __post_init__(self) -> None:
        if not self.engine_id.strip():
            raise ValueError("engine_id is required")
        if not self.command:
            raise ValueError("command is required")
        output = Path(self.output_name)
        if output.is_absolute() or ".." in output.parts or len(output.parts) != 1:
            raise ValueError("output_name must be a simple workspace-local filename")
        object.__setattr__(self, "command", tuple(str(item) for item in self.command))

    def build_config(self) -> LocalImageConfig:
        return LocalImageConfig(
            provider_id=f"local-image:{self.engine_id}",
            command=self.command,
            output_name=self.output_name,
            timeout_seconds=self.timeout_seconds,
            max_artifact_bytes=self.max_artifact_bytes,
            max_diagnostic_chars=self.max_diagnostic_chars,
        )

    def build_provider(self) -> LocalImageProvider:
        return LocalImageProvider(self.build_config())


def provider_from_engine(adapter: ImageEngineAdapter) -> LocalImageProvider:
    """Construct a provider without exposing engine details to AURA."""
    return LocalImageProvider(adapter.build_config())

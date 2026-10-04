"""Safe engine-neutral local text-to-image provider for AURA."""
from __future__ import annotations

from dataclasses import dataclass
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
from typing import Tuple

from lola_aura_provider import ProviderRequest, ProviderResult


@dataclass(frozen=True)
class LocalImageConfig:
    provider_id: str
    command: Tuple[str, ...]
    output_name: str = "image.png"
    timeout_seconds: float = 60.0
    max_artifact_bytes: int = 8 * 1024 * 1024
    max_diagnostic_chars: int = 4096

    def __post_init__(self) -> None:
        if not self.provider_id.strip() or not self.command:
            raise ValueError("provider_id and command are required")
        output = Path(self.output_name)
        if output.is_absolute() or ".." in output.parts or len(output.parts) != 1:
            raise ValueError("output_name must be a simple workspace-local filename")
        if self.timeout_seconds <= 0 or self.max_artifact_bytes <= 0 or self.max_diagnostic_chars <= 0:
            raise ValueError("resource limits must be positive")
        object.__setattr__(self, "command", tuple(str(x) for x in self.command))


class LocalImageProvider:
    capabilities = ("media.image.generate",)

    def __init__(self, config: LocalImageConfig) -> None:
        self.config = config
        self.provider_id = config.provider_id

    def health(self) -> bool:
        executable = self.config.command[0]
        if os.path.isabs(executable):
            return Path(executable).is_file()
        return shutil.which(executable) is not None

    def execute(self, request: ProviderRequest) -> ProviderResult:
        if request.capability not in self.capabilities:
            raise ValueError(f"unsupported capability: {request.capability}")
        if not self.health():
            raise RuntimeError("local_image_executable_unavailable")
        with tempfile.TemporaryDirectory(prefix="lola-aura-") as tmp:
            workspace = Path(tmp).resolve()
            output = workspace / self.config.output_name
            values = {"prompt": request.goal, "job_id": request.job_id, "output": str(output)}
            argv = tuple(self._expand_arg(arg, values) for arg in self.config.command)
            try:
                completed = subprocess.run(
                    argv,
                    cwd=str(workspace),
                    shell=False,
                    capture_output=True,
                    timeout=self.config.timeout_seconds,
                    check=False,
                )
            except subprocess.TimeoutExpired as exc:
                raise RuntimeError("local_image_timeout") from exc
            if completed.returncode != 0:
                raise RuntimeError(f"local_image_exit:{completed.returncode}")
            if not output.exists():
                raise RuntimeError("local_image_output_missing")
            if output.is_symlink() or not output.is_file():
                raise RuntimeError("local_image_output_not_regular")
            resolved = output.resolve()
            if resolved.parent != workspace:
                raise RuntimeError("local_image_output_escape")
            size = resolved.stat().st_size
            if size <= 0:
                raise RuntimeError("local_image_output_empty")
            if size > self.config.max_artifact_bytes:
                raise RuntimeError("local_image_output_too_large")
            payload = resolved.read_bytes()
            media = self._media_type(resolved.suffix.lower())
            limit = self.config.max_diagnostic_chars
            return ProviderResult(
                provider_id=self.provider_id,
                capability=request.capability,
                media_type=media,
                payload=payload,
                metadata={"local": True, "artifact_bytes": size},
                diagnostics={
                    "returncode": completed.returncode,
                    "stdout": completed.stdout.decode("utf-8", "replace")[-limit:],
                    "stderr": completed.stderr.decode("utf-8", "replace")[-limit:],
                },
            )

    @staticmethod
    def _expand_arg(arg: str, values: dict[str, str]) -> str:
        result = arg
        for key, value in values.items():
            result = result.replace("{" + key + "}", value)
        return result

    @staticmethod
    def _media_type(suffix: str) -> str:
        media = {".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp"}
        if suffix not in media:
            raise RuntimeError("local_image_unsupported_extension")
        return media[suffix]

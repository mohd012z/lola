"""Execution bridges for MNN text-to-image. No validation or qualification authority."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import subprocess
import time
from typing import Protocol, Sequence


@dataclass(frozen=True)
class BridgeResult:
    success: bool
    output_path: str
    elapsed_ms: int
    diagnostic: str = ""


class MNNBridge(Protocol):
    def generate(self, request: object, output_path: Path) -> BridgeResult: ...


@dataclass(frozen=True)
class SubprocessMNNBridge:
    executable: str
    fixed_args: tuple[str, ...] = ()
    timeout_seconds: float = 120.0
    max_diagnostic_chars: int = 2048

    def __post_init__(self) -> None:
        if not self.executable:
            raise ValueError("executable is required")
        if self.timeout_seconds <= 0 or self.max_diagnostic_chars <= 0:
            raise ValueError("bridge bounds must be positive")

    def generate(self, request: object, output_path: Path) -> BridgeResult:
        # Prompt is one argv value, never shell-interpolated.
        argv: Sequence[str] = (
            self.executable,
            *self.fixed_args,
            "--prompt", str(getattr(request, "prompt")),
            "--width", str(getattr(request, "width")),
            "--height", str(getattr(request, "height")),
            "--steps", str(getattr(request, "steps")),
            "--seed", str(getattr(request, "seed")),
            "--model", str(getattr(request, "model_path")),
            "--output", str(output_path),
        )
        start = time.monotonic()
        try:
            proc = subprocess.run(argv, shell=False, capture_output=True, text=True,
                                  timeout=self.timeout_seconds, check=False)
            elapsed = int((time.monotonic() - start) * 1000)
            diag = ((proc.stdout or "") + (proc.stderr or ""))[: self.max_diagnostic_chars]
            return BridgeResult(proc.returncode == 0, str(output_path), elapsed, diag)
        except subprocess.TimeoutExpired:
            elapsed = int((time.monotonic() - start) * 1000)
            return BridgeResult(False, str(output_path), elapsed, "mnn_bridge_timeout")
        except OSError as exc:
            elapsed = int((time.monotonic() - start) * 1000)
            return BridgeResult(False, str(output_path), elapsed, type(exc).__name__)

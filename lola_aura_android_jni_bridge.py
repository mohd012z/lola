"""Android JNI transport boundary for AURA MNN generation.

JNI is transport only. Validation, evidence, telemetry and qualification remain
owned by the existing AURA runtime pipeline.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import time
from typing import Protocol

from lola_aura_mnn_bridge import BridgeResult


class AndroidMNNNativeApi(Protocol):
    """Minimal interface implemented by the Android/JNI host integration."""

    def generate_image(
        self,
        *,
        prompt: str,
        model_path: str,
        output_path: str,
        width: int,
        height: int,
        steps: int,
        seed: int,
    ) -> int: ...

    def runtime_version(self) -> str: ...

    def backend_name(self) -> str: ...


@dataclass(frozen=True)
class AndroidJniMNNBridge:
    native: AndroidMNNNativeApi
    max_diagnostic_chars: int = 2048

    def __post_init__(self) -> None:
        if self.max_diagnostic_chars <= 0:
            raise ValueError("max_diagnostic_chars must be positive")

    def generate(self, request: object, output_path: Path) -> BridgeResult:
        output = Path(output_path).resolve()
        start = time.monotonic()
        try:
            code = int(self.native.generate_image(
                prompt=str(getattr(request, "prompt")),
                model_path=str(getattr(request, "model_path")),
                output_path=str(output),
                width=int(getattr(request, "width")),
                height=int(getattr(request, "height")),
                steps=int(getattr(request, "steps")),
                seed=int(getattr(request, "seed")),
            ))
            elapsed = int((time.monotonic() - start) * 1000)
            if code != 0:
                return BridgeResult(False, str(output), elapsed, f"jni_native_exit_{code}"[:self.max_diagnostic_chars])
            return BridgeResult(True, str(output), elapsed, "jni_native_exit_0")
        except Exception as exc:
            elapsed = int((time.monotonic() - start) * 1000)
            # Never persist arbitrary exception messages from the native boundary.
            diagnostic = f"jni_{type(exc).__name__}"[:self.max_diagnostic_chars]
            return BridgeResult(False, str(output), elapsed, diagnostic)

    def runtime_identity(self) -> tuple[str, str]:
        """Observed runtime/backend identity for DeviceBenchmarkManifest."""
        return str(self.native.runtime_version()), str(self.native.backend_name())

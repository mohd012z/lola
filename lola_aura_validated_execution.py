"""Authoritative validation seam between AURA JNI generation and benchmark evidence.

Native/MNN success is necessary but never sufficient. This module promotes an
artifact only after transport success plus independent file and image checks.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import struct
from typing import Callable

from lola_aura_android_jni_bridge import AndroidJniMNNBridge


@dataclass(frozen=True)
class ValidatedGenerationRequest:
    prompt: str
    model_path: str
    width: int
    height: int
    steps: int
    seed: int


def _png_dimensions(path: Path) -> tuple[int, int]:
    """Read PNG IHDR dimensions without adding a heavyweight image dependency."""
    with path.open("rb") as stream:
        header = stream.read(24)
    if len(header) != 24 or header[:8] != b"\x89PNG\r\n\x1a\n" or header[12:16] != b"IHDR":
        raise ValueError("not_png")
    width, height = struct.unpack(">II", header[16:24])
    if width <= 0 or height <= 0:
        raise ValueError("invalid_dimensions")
    return width, height


def execute_validated_generation(
    bridge: AndroidJniMNNBridge,
    request: ValidatedGenerationRequest,
    output_path: str | Path,
    *,
    image_probe: Callable[[Path], tuple[int, int]] = _png_dimensions,
) -> tuple[bool, str, int, str]:
    """Generate then independently validate the artifact before promotion.

    Return shape intentionally matches AndroidMNNBenchmarkRunner.execute_validated.
    Diagnostics are bounded vocabulary rather than native exception text.
    """
    output = Path(output_path).resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    try:
        if output.exists():
            output.unlink()
    except OSError:
        return False, "", 0, "artifact_preclean_failed"

    result = bridge.generate(request, output)
    if not result.success:
        return False, "", result.elapsed_ms, result.diagnostic
    if not output.is_file():
        return False, "", result.elapsed_ms, "artifact_missing"

    try:
        size = output.stat().st_size
    except OSError:
        return False, "", result.elapsed_ms, "artifact_stat_failed"
    if size <= 32:
        return False, "", result.elapsed_ms, "artifact_too_small"

    try:
        width, height = image_probe(output)
    except (OSError, ValueError, struct.error):
        return False, "", result.elapsed_ms, "artifact_decode_failed"
    if width != request.width or height != request.height:
        return False, "", result.elapsed_ms, "artifact_dimension_mismatch"

    return True, str(output), result.elapsed_ms, "validated_artifact"

"""Real-device benchmark orchestration for Android MNN.

This runner does not implement JNI or validation. It composes the existing
bridge/provider/runtime authorities and emits a portable benchmark manifest.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Callable

from lola_aura_android_jni_bridge import AndroidJniMNNBridge
from lola_aura_device_benchmark import (
    BenchmarkMeasurement, DeviceBenchmarkManifest, DeviceIdentity,
    EngineIdentity, GenerationParameters, sha256_file,
)


@dataclass(frozen=True)
class AndroidBenchmarkRequest:
    device: DeviceIdentity
    engine_id: str
    model_name: str
    model_path: str
    width: int
    height: int
    steps: int
    seed: int


class AndroidMNNBenchmarkRunner:
    """Build manifest from an already-authoritative validated execution."""

    def __init__(self, bridge: AndroidJniMNNBridge,
                 available_ram_mb: Callable[[], int | None],
                 available_storage_mb: Callable[[], int | None]) -> None:
        self.bridge = bridge
        self.available_ram_mb = available_ram_mb
        self.available_storage_mb = available_storage_mb

    def run(self, request: AndroidBenchmarkRequest,
            execute_validated: Callable[[], tuple[bool, str, int, str]]) -> DeviceBenchmarkManifest:
        model_hash, model_bytes = sha256_file(request.model_path)
        runtime_version, backend = self.bridge.runtime_identity()
        ram_before = self.available_ram_mb()
        storage_before = self.available_storage_mb()

        success, artifact_path, elapsed_ms, diagnostic = execute_validated()

        ram_after = self.available_ram_mb()
        storage_after = self.available_storage_mb()
        artifact_hash = ""
        artifact_bytes = 0
        if success:
            if not artifact_path:
                raise ValueError("validated success requires artifact path")
            artifact_hash, artifact_bytes = sha256_file(artifact_path)

        return DeviceBenchmarkManifest(
            device=request.device,
            engine=EngineIdentity(
                engine_id=request.engine_id,
                runtime_version=runtime_version,
                backend=backend,
                model_name=request.model_name,
                model_sha256=model_hash,
                model_bytes=model_bytes,
            ),
            parameters=GenerationParameters(request.width, request.height, request.steps, request.seed),
            measurement=BenchmarkMeasurement(
                success=success,
                elapsed_ms=elapsed_ms,
                artifact_sha256=artifact_hash,
                artifact_bytes=artifact_bytes,
                available_ram_mb_before=ram_before,
                available_ram_mb_after=ram_after,
                available_storage_mb_before=storage_before,
                available_storage_mb_after=storage_after,
                diagnostic=diagnostic[:2048],
            ),
        )

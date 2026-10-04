"""Diffusion-aware real-device benchmark orchestration for Android MNN.

The runner records facts after the existing validated execution authority has
made its decision. It does not implement JNI, inference, or validation.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable

from lola_aura_android_jni_bridge import AndroidJniMNNBridge
from lola_aura_device_benchmark import BenchmarkMeasurement, DeviceIdentity, GenerationParameters, sha256_file
from lola_aura_device_benchmark_v2 import (
    DeviceBenchmarkManifestV2, DiffusionEngineIdentity, DiffusionExecutionConfig,
)
from lola_aura_diffusion_resources import identify_resource_set


@dataclass(frozen=True)
class AndroidBenchmarkRequest:
    device: DeviceIdentity
    engine_id: str
    resource_root: str
    model_family: str
    required_resources: tuple[str, ...]
    runtime_revision: str
    precision: str
    memory_mode: str
    transformer_fuse: bool | None
    width: int
    height: int
    steps: int
    seed: int


class AndroidMNNBenchmarkRunner:
    """Build v2 manifest from an already-authoritative validated execution."""

    def __init__(self, bridge: AndroidJniMNNBridge,
                 available_ram_mb: Callable[[], int | None],
                 available_storage_mb: Callable[[], int | None]) -> None:
        self.bridge = bridge
        self.available_ram_mb = available_ram_mb
        self.available_storage_mb = available_storage_mb

    def run(self, request: AndroidBenchmarkRequest,
            execute_validated: Callable[[], tuple[bool, str, int, str]]) -> DeviceBenchmarkManifestV2:
        resources = identify_resource_set(request.resource_root, request.model_family, request.required_resources)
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

        return DeviceBenchmarkManifestV2(
            device=request.device,
            engine=DiffusionEngineIdentity(
                engine_id=request.engine_id,
                runtime_version=runtime_version,
                resource_set=resources,
                execution=DiffusionExecutionConfig(
                    runtime_revision=request.runtime_revision,
                    backend=backend,
                    precision=request.precision,
                    memory_mode=request.memory_mode,
                    transformer_fuse=request.transformer_fuse,
                ),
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

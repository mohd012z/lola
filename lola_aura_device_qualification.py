"""Fail-closed qualification policy for real-device AURA evidence."""
from __future__ import annotations

from dataclasses import dataclass

from lola_aura_device_benchmark_v2 import DeviceBenchmarkManifestV2


@dataclass(frozen=True)
class DeviceQualificationPolicy:
    required_backend: str = "CPU"
    required_width: int = 512
    required_height: int = 512
    max_elapsed_ms: int | None = None
    min_available_ram_mb_after: int | None = None


@dataclass(frozen=True)
class DeviceQualificationResult:
    qualified: bool
    reasons: tuple[str, ...]
    manifest_sha256: str
    resource_set_sha256: str


def qualify_device_manifest(
    manifest: DeviceBenchmarkManifestV2,
    policy: DeviceQualificationPolicy = DeviceQualificationPolicy(),
) -> DeviceQualificationResult:
    """Qualify only measured, validated device evidence; never infer success."""
    reasons: list[str] = []
    measurement = manifest.measurement
    execution = manifest.engine.execution
    parameters = manifest.parameters

    if not measurement.success:
        reasons.append("generation_failed")
    if measurement.diagnostic != "validated_artifact":
        reasons.append("artifact_not_independently_validated")
    if not measurement.artifact_sha256 or measurement.artifact_bytes <= 0:
        reasons.append("artifact_evidence_missing")
    if execution.backend != policy.required_backend:
        reasons.append("backend_not_qualified")
    if parameters.width != policy.required_width or parameters.height != policy.required_height:
        reasons.append("dimensions_not_qualified")
    if policy.max_elapsed_ms is not None and measurement.elapsed_ms > policy.max_elapsed_ms:
        reasons.append("latency_budget_exceeded")

    if policy.min_available_ram_mb_after is not None:
        ram_after = measurement.available_ram_mb_after
        if ram_after is None or ram_after < policy.min_available_ram_mb_after:
            reasons.append("available_ram_budget_not_met")

    return DeviceQualificationResult(
        qualified=not reasons,
        reasons=tuple(reasons),
        manifest_sha256=manifest.manifest_sha256(),
        resource_set_sha256=manifest.resource_set_sha256,
    )

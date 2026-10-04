"""Fail-closed ingestion for externally captured AURA device evidence.

A report is accepted only when its declared Manifest V2 hash and resource-set
hash match the supplied manifest. This layer does not trust report status.
"""
from __future__ import annotations

from dataclasses import dataclass
import json
from typing import Any, Mapping

from lola_aura_device_benchmark_v2 import DeviceBenchmarkManifestV2
from lola_aura_device_qualification import DeviceQualificationPolicy
from lola_aura_qualification_report import build_qualification_report


@dataclass(frozen=True)
class DeviceEvidenceIngestResult:
    accepted: bool
    reasons: tuple[str, ...]
    manifest_sha256: str
    resource_set_sha256: str
    qualification_report: dict[str, Any] | None


def ingest_device_evidence(
    manifest: DeviceBenchmarkManifestV2,
    submitted_report: Mapping[str, Any],
    policy: DeviceQualificationPolicy = DeviceQualificationPolicy(),
) -> DeviceEvidenceIngestResult:
    """Verify report/evidence binding, then recompute qualification locally."""
    reasons: list[str] = []
    manifest_sha256 = manifest.manifest_sha256()
    resource_set_sha256 = manifest.resource_set_sha256

    if submitted_report.get("manifest_sha256") != manifest_sha256:
        reasons.append("manifest_hash_mismatch")
    if submitted_report.get("resource_set_sha256") != resource_set_sha256:
        reasons.append("resource_set_hash_mismatch")

    # Never trust submitted QUALIFIED/REJECTED state. Recompute from evidence.
    recomputed = build_qualification_report(manifest, policy)
    submitted_status = submitted_report.get("status")
    if submitted_status is not None and submitted_status != recomputed["status"]:
        reasons.append("submitted_status_mismatch")

    return DeviceEvidenceIngestResult(
        accepted=not reasons,
        reasons=tuple(reasons),
        manifest_sha256=manifest_sha256,
        resource_set_sha256=resource_set_sha256,
        qualification_report=recomputed if not reasons else None,
    )


def parse_submitted_report(payload: str) -> Mapping[str, Any]:
    """Parse a JSON report and reject non-object payloads."""
    value = json.loads(payload)
    if not isinstance(value, dict):
        raise ValueError("qualification_report_must_be_object")
    return value

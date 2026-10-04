"""Deterministic attestation envelope for AURA physical-device evidence.

This is an integrity envelope, not hardware-backed identity. It binds the
qualification report to a declared capture source, build revision and nonce so
replayed or cross-build evidence can be rejected by policy.
"""
from __future__ import annotations

from dataclasses import asdict, dataclass
import hashlib
import json
from typing import Any, Mapping


@dataclass(frozen=True)
class DeviceEvidenceAttestation:
    manifest_sha256: str
    resource_set_sha256: str
    build_revision: str
    capture_source: str
    nonce: str

    def canonical_json(self) -> str:
        return json.dumps(asdict(self), sort_keys=True, separators=(",", ":"))

    def sha256(self) -> str:
        return hashlib.sha256(self.canonical_json().encode("utf-8")).hexdigest()


def attest_qualification_report(
    report: Mapping[str, Any], *, build_revision: str, capture_source: str, nonce: str
) -> DeviceEvidenceAttestation:
    manifest_hash = str(report.get("manifest_sha256", ""))
    resource_hash = str(report.get("resource_set_sha256", ""))
    if len(manifest_hash) != 64 or len(resource_hash) != 64:
        raise ValueError("qualification_hash_evidence_missing")
    if not build_revision.strip():
        raise ValueError("build_revision_missing")
    if capture_source != "physical_android_device":
        raise ValueError("unsupported_capture_source")
    if len(nonce.strip()) < 16:
        raise ValueError("attestation_nonce_too_short")
    return DeviceEvidenceAttestation(
        manifest_sha256=manifest_hash,
        resource_set_sha256=resource_hash,
        build_revision=build_revision.strip(),
        capture_source=capture_source,
        nonce=nonce.strip(),
    )


def verify_attestation(
    report: Mapping[str, Any], attestation: DeviceEvidenceAttestation, *,
    expected_build_revision: str, expected_nonce: str,
) -> tuple[bool, tuple[str, ...]]:
    reasons: list[str] = []
    if report.get("manifest_sha256") != attestation.manifest_sha256:
        reasons.append("attested_manifest_mismatch")
    if report.get("resource_set_sha256") != attestation.resource_set_sha256:
        reasons.append("attested_resource_set_mismatch")
    if attestation.capture_source != "physical_android_device":
        reasons.append("capture_source_not_physical_device")
    if attestation.build_revision != expected_build_revision:
        reasons.append("build_revision_mismatch")
    if attestation.nonce != expected_nonce:
        reasons.append("attestation_nonce_mismatch")
    return not reasons, tuple(reasons)

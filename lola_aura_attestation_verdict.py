"""Final fail-closed software verdict for AURA device qualification evidence."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping

from lola_aura_device_attestation import DeviceEvidenceAttestation, verify_attestation


@dataclass(frozen=True)
class AttestedQualificationVerdict:
    accepted: bool
    reasons: tuple[str, ...]
    manifest_sha256: str
    resource_set_sha256: str
    attestation_sha256: str


def decide_attested_qualification(
    qualification_report: Mapping[str, Any],
    attestation: DeviceEvidenceAttestation,
    *,
    expected_build_revision: str,
    expected_nonce: str,
) -> AttestedQualificationVerdict:
    """Accept only a locally qualified report with a matching attestation."""
    reasons: list[str] = []

    if qualification_report.get("qualified") is not True or qualification_report.get("status") != "QUALIFIED":
        reasons.append("qualification_not_accepted")

    attestation_ok, attestation_reasons = verify_attestation(
        qualification_report,
        attestation,
        expected_build_revision=expected_build_revision,
        expected_nonce=expected_nonce,
    )
    if not attestation_ok:
        reasons.extend(attestation_reasons)

    manifest_hash = str(qualification_report.get("manifest_sha256", ""))
    resource_hash = str(qualification_report.get("resource_set_sha256", ""))
    if len(manifest_hash) != 64:
        reasons.append("manifest_hash_missing")
    if len(resource_hash) != 64:
        reasons.append("resource_set_hash_missing")

    return AttestedQualificationVerdict(
        accepted=not reasons,
        reasons=tuple(reasons),
        manifest_sha256=manifest_hash,
        resource_set_sha256=resource_hash,
        attestation_sha256=attestation.sha256(),
    )

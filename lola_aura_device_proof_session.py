"""Challenge-bound orchestration for one AURA physical-device proof session."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Mapping

from lola_aura_attestation_verdict import AttestedQualificationVerdict, decide_attested_qualification
from lola_aura_device_attestation import DeviceEvidenceAttestation, attest_qualification_report
from lola_aura_device_challenge import DeviceQualificationChallenge, verify_device_challenge


@dataclass(frozen=True)
class DeviceProofSessionResult:
    accepted: bool
    reasons: tuple[str, ...]
    challenge_sha256: str
    verdict: AttestedQualificationVerdict | None


def finalize_device_proof_session(
    qualification_report: Mapping[str, Any],
    challenge: DeviceQualificationChallenge,
    *,
    expected_build_revision: str,
    now: int,
) -> DeviceProofSessionResult:
    """Bind one fresh challenge to one report and return a fail-closed verdict."""
    challenge_ok, challenge_reasons = verify_device_challenge(
        challenge,
        expected_build_revision=expected_build_revision,
        now=now,
    )
    if not challenge_ok:
        return DeviceProofSessionResult(False, challenge_reasons, challenge.sha256(), None)

    try:
        attestation = attest_qualification_report(
            qualification_report,
            build_revision=challenge.build_revision,
            capture_source="physical_android_device",
            nonce=challenge.nonce,
        )
    except ValueError as exc:
        return DeviceProofSessionResult(False, (str(exc),), challenge.sha256(), None)

    verdict = decide_attested_qualification(
        qualification_report,
        attestation,
        expected_build_revision=expected_build_revision,
        expected_nonce=challenge.nonce,
    )
    return DeviceProofSessionResult(
        accepted=verdict.accepted,
        reasons=verdict.reasons,
        challenge_sha256=challenge.sha256(),
        verdict=verdict,
    )

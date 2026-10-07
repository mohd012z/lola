"""Convert accepted attested device qualification into production routing authority.

Generic telemetry qualification is intentionally not accepted here. This module
only bridges the final attested qualification verdict into the neutral routing
contract consumed by AURA execution policy.
"""
from __future__ import annotations

from lola_aura_attestation_verdict import AttestedQualificationVerdict
from lola_aura_routing import ProductionAdmission


def production_admission_from_attested_verdict(
    engine_id: str,
    verdict: AttestedQualificationVerdict,
) -> ProductionAdmission:
    engine = str(engine_id).strip()
    if not engine:
        raise ValueError("engine_id is required")
    evidence_id = str(verdict.attestation_sha256).strip()
    if verdict.accepted and not evidence_id:
        raise ValueError("accepted verdict requires attestation_sha256")
    return ProductionAdmission(
        engine_id=engine,
        accepted=bool(verdict.accepted),
        evidence_id=evidence_id,
        source="attested_device_qualification",
    )

import pytest

from lola_aura_attestation_verdict import AttestedQualificationVerdict
from lola_aura_production_admission import production_admission_from_attested_verdict


def verdict(*, accepted=True, attestation_sha256="a" * 64):
    return AttestedQualificationVerdict(
        accepted=accepted,
        reasons=() if accepted else ("qualification_not_accepted",),
        manifest_sha256="b" * 64,
        resource_set_sha256="c" * 64,
        attestation_sha256=attestation_sha256,
    )


def test_accepted_attested_verdict_becomes_production_admission():
    admission = production_admission_from_attested_verdict("mnn-diffusion", verdict())
    assert admission.engine_id == "mnn-diffusion"
    assert admission.accepted is True
    assert admission.evidence_id == "a" * 64
    assert admission.source == "attested_device_qualification"


def test_rejected_attested_verdict_stays_rejected():
    admission = production_admission_from_attested_verdict("mnn-diffusion", verdict(accepted=False))
    assert admission.accepted is False
    assert admission.evidence_id == "a" * 64


def test_accepted_verdict_without_attestation_identity_fails_closed():
    with pytest.raises(ValueError, match="attestation_sha256"):
        production_admission_from_attested_verdict("mnn-diffusion", verdict(attestation_sha256=""))


def test_blank_engine_identity_fails_closed():
    with pytest.raises(ValueError, match="engine_id"):
        production_admission_from_attested_verdict(" ", verdict())

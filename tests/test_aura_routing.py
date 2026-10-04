from lola_aura_adaptive_selector import SelectionMode
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult
from lola_aura_routing import (
    ProductionAdmission,
    RoutingDecision,
    fingerprint_device_budget,
    fingerprint_engine_profile,
    fingerprint_qualification,
)

CAP = "media.image.generate"


def qualification(engine="engine-a"):
    return QualificationResult(engine, CAP, True, "QUALIFIED", (), 3, 3, 0, 1.0, 100, 200)


def test_routing_fingerprints_are_deterministic_and_input_sensitive():
    budget = DeviceBudget(2048, 4096, max_generation_ms=5000)
    profile = EngineProfile("engine-a", (CAP,), 512, 256, 10, 100, 0.9, 10)
    q = qualification()
    assert fingerprint_device_budget(budget) == fingerprint_device_budget(budget)
    assert fingerprint_engine_profile(profile) == fingerprint_engine_profile(profile)
    assert fingerprint_qualification(q) == fingerprint_qualification(q)
    assert fingerprint_device_budget(budget) != fingerprint_device_budget(DeviceBudget(1024, 4096, max_generation_ms=5000))
    assert fingerprint_engine_profile(profile) != fingerprint_engine_profile(EngineProfile("engine-a", (CAP,), 1024, 256, 10, 100, 0.9, 10))


def test_routing_decision_fingerprint_changes_with_admission_or_budget():
    base = dict(
        provider_id="engine-a",
        engine_id="engine-a",
        mode=SelectionMode.PRODUCTION,
        capsule_fingerprint="c" * 64,
        qualification_id="q" * 64,
        profile_fingerprint="p" * 64,
        device_budget_fingerprint="b" * 64,
    )
    a = RoutingDecision(admission_id="attest-1", **base)
    b = RoutingDecision(admission_id="attest-2", **base)
    c = RoutingDecision(admission_id="attest-1", **{**base, "device_budget_fingerprint": "d" * 64})
    assert a.fingerprint() != b.fingerprint()
    assert a.fingerprint() != c.fingerprint()


def test_accepted_production_admission_requires_evidence():
    try:
        ProductionAdmission("engine-a", True, "")
    except ValueError as exc:
        assert "evidence" in str(exc)
    else:
        raise AssertionError("accepted admission without evidence must fail")

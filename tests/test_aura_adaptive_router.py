import pytest

from lola_aura_adaptive_router import AdaptiveProviderRouter
from lola_aura_adaptive_selector import EngineCandidate, SelectionMode
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult
from lola_aura_routing import ProductionAdmission, RoutingContext
from lola_aura_seed import CapabilityProvider, ExecutionCapsule, JobTicket

CAP = "media.image.generate"


def candidate(engine, *, status="QUALIFIED", quality=0.9, priority=10, available=True):
    qualified = status == "QUALIFIED"
    q = QualificationResult(engine, CAP, qualified, status, (), 3 if qualified else 1, 3 if qualified else 1, 0, 1.0, 100, 100)
    p = EngineProfile(engine, (CAP,), 512, 256, 10, 100, quality, priority)
    return EngineCandidate(engine, q, p, available)


def job(capsule=None):
    capsule = capsule or ExecutionCapsule(goal="draw", quality_floor=0.8)
    return JobTicket("job-1", "ep-1", "task-1", CAP, capsule)


def providers(*items):
    return {p.provider_id: p for p in items}


def context(candidates, *, mode=SelectionMode.PRODUCTION, admissions=None, require=False):
    return RoutingContext(
        device_budget=DeviceBudget(4096, 4096),
        candidates=tuple(candidates),
        mode=mode,
        current_engine_id=None,
        production_admissions=admissions or {},
        require_production_admission=require,
    )


def test_capsule_location_gate_excludes_better_candidate():
    router = AdaptiveProviderRouter()
    local = CapabilityProvider("local", (CAP,), "LOCAL", 0.90)
    remote = CapabilityProvider("remote", (CAP,), "REMOTE", 0.99)
    capsule = ExecutionCapsule(goal="draw", quality_floor=0.8, allowed_locations=("LOCAL",), network_allowed=True)
    decision = router.select(job(capsule), providers(local, remote), context([candidate("local"), candidate("remote", priority=1)]))
    assert decision.provider_id == "local"


def test_capsule_network_gate_excludes_remote_when_network_disallowed():
    router = AdaptiveProviderRouter()
    remote = CapabilityProvider("remote", (CAP,), "REMOTE", 0.99)
    capsule = ExecutionCapsule(goal="draw", quality_floor=0.8, allowed_locations=("REMOTE",), network_allowed=False)
    with pytest.raises(LookupError):
        router.select(job(capsule), providers(remote), context([candidate("remote")]))


def test_unqualified_candidate_is_rejected_in_production():
    p = CapabilityProvider("u", (CAP,), "LOCAL", 0.9)
    with pytest.raises(LookupError):
        AdaptiveProviderRouter().select(job(), providers(p), context([candidate("u", status="UNKNOWN")]))


def test_benchmark_can_route_unknown_candidate():
    p = CapabilityProvider("u", (CAP,), "LOCAL", 0.9)
    decision = AdaptiveProviderRouter().select(
        job(), providers(p), context([candidate("u", status="UNKNOWN")], mode=SelectionMode.BENCHMARK)
    )
    assert decision.engine_id == "u"
    assert decision.mode == SelectionMode.BENCHMARK


def test_required_production_admission_must_match_and_be_accepted():
    p = CapabilityProvider("engine-a", (CAP,), "LOCAL", 0.9)
    good_candidate = candidate("engine-a")
    with pytest.raises(LookupError):
        AdaptiveProviderRouter().select(job(), providers(p), context([good_candidate], require=True))
    rejected = ProductionAdmission("engine-a", False, "reject-evidence")
    with pytest.raises(LookupError):
        AdaptiveProviderRouter().select(job(), providers(p), context([good_candidate], admissions={"engine-a": rejected}, require=True))
    accepted = ProductionAdmission("engine-a", True, "attest-123")
    decision = AdaptiveProviderRouter().select(job(), providers(p), context([good_candidate], admissions={"engine-a": accepted}, require=True))
    assert decision.admission_id == "attest-123"


def test_engine_candidate_must_map_to_registered_provider_identity():
    p = CapabilityProvider("provider-a", (CAP,), "LOCAL", 0.9)
    with pytest.raises(LookupError):
        AdaptiveProviderRouter().select(job(), providers(p), context([candidate("engine-a")]))

from lola_aura_adaptive_selector import EngineCandidate, select_adaptive_engine
from lola_aura_engine_profile import DeviceBudget
from lola_aura_engine_qualification import QualificationPolicy, qualify_engine
from lola_aura_profile_estimator import estimate_engine_profile
from lola_aura_telemetry import TelemetrySample, TelemetryStore

CAP = "media.image.generate"


def add(store, engine, times, failures=0):
    for elapsed in times:
        store.record(TelemetrySample(engine, CAP, True, elapsed, 100))
    for _ in range(failures):
        store.record(TelemetrySample(engine, CAP, False, 9999, 0, "RuntimeError"))


def test_measured_flow_selects_qualified_engine():
    store = TelemetryStore()
    add(store, "steady", [150, 160, 155, 158])
    add(store, "fast", [90, 100, 95, 98])
    policy = QualificationPolicy(minimum_successes=3, minimum_success_rate=0.8)
    candidates = []
    for engine in ("steady", "fast"):
        q = qualify_engine(store, engine, CAP, policy)
        p = estimate_engine_profile(store, engine, CAP, configured_quality=0.8, priority=10)
        candidates.append(EngineCandidate(engine, q, p))
    selected = select_adaptive_engine(candidates, CAP, DeviceBudget(4096, 4096))
    assert selected.engine_id == "fast"


def test_faster_unknown_engine_cannot_become_production_default():
    store = TelemetryStore()
    add(store, "proven", [200, 210, 205])
    add(store, "unknown-fast", [20, 25])
    q1 = qualify_engine(store, "proven", CAP)
    p1 = estimate_engine_profile(store, "proven", CAP, configured_quality=0.8)
    q2 = qualify_engine(store, "unknown-fast", CAP)
    # Estimator correctly has no profile before three successes; provide a configured
    # profile only to prove qualification still blocks production selection.
    from lola_aura_engine_profile import EngineProfile
    p2 = EngineProfile("unknown-fast", (CAP,), 0, 0, 0, 25, 0.9, 1)
    selected = select_adaptive_engine([EngineCandidate("proven", q1, p1), EngineCandidate("unknown-fast", q2, p2)], CAP, DeviceBudget(4096, 4096))
    assert selected.engine_id == "proven"

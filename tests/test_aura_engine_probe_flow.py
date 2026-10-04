from lola_aura_adaptive_selector import EngineCandidate, SelectionMode, select_adaptive_engine
from lola_aura_engine_probe import EngineProbeConfig, ProbeStatus, benchmark_admitted, probe_engine
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult

CAP = "media.image.generate"


def unknown_candidate():
    q = QualificationResult("mnn-diffusion", CAP, False, "UNKNOWN", ("insufficient_success_evidence",), 0, 0, 0, 0.0, 0, 0)
    p = EngineProfile("mnn-diffusion", (CAP,), 0, 0, 0, 0, 0.0, 100)
    return EngineCandidate("mnn-diffusion", q, p)


def test_ready_probe_allows_explicit_benchmark_but_not_production(tmp_path):
    runtime = tmp_path / "runtime"; runtime.write_text("x")
    model = tmp_path / "model"; model.write_text("x")
    probe = probe_engine(EngineProbeConfig("mnn-diffusion", str(runtime), str(model)), use_cache=False)
    assert probe.status == ProbeStatus.READY_FOR_BENCHMARK
    assert benchmark_admitted(probe)
    candidate = unknown_candidate()
    selected = select_adaptive_engine([candidate], CAP, DeviceBudget(4096, 4096), mode=SelectionMode.BENCHMARK)
    assert selected.engine_id == "mnn-diffusion"
    try:
        select_adaptive_engine([candidate], CAP, DeviceBudget(4096, 4096), mode=SelectionMode.PRODUCTION)
    except LookupError:
        pass
    else:
        raise AssertionError("UNKNOWN candidate entered production")


def test_blocked_probe_is_not_benchmark_admitted(tmp_path):
    probe = probe_engine(EngineProbeConfig("mnn-diffusion", str(tmp_path / "missing-runtime"), str(tmp_path / "missing-model")), use_cache=False)
    assert probe.status == ProbeStatus.PROBE_BLOCKED
    assert not benchmark_admitted(probe)

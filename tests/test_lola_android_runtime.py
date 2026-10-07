"""P17 Android native runtime tests (thread §25 P17 / Phase D).

The ON-DEVICE cognitive runtime: load a P16 `.lcf`, execute the P15 bytecode
under the mobile envelope (only the skill segment is held), and route honestly
per the P18 S10 ownership + the device capability vector + dynamic state
(thermal / battery / RAM). The CEE is the L0 deterministic agent (runs on every
device, 0 neural calls — 'structured knowledge + CEE performs useful cognition
WITHOUT GGUF'); GGUF is the L5/L7 neural agent (routed, not assumed).
Deterministic, stdlib-only, zero model calls.
"""
from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from lola_android_runtime import (  # noqa: E402
    CognitiveRuntime, build_power_lcf, run_android_runtime_smoke, workload_owner,
)
from lola_cognitive_vm import CognitiveVM, CognitiveVMError  # noqa: E402


def _obs():
    return {"power_loss": True, "breaker_state": "tripped", "load_present": True}


def _lcf():
    return build_power_lcf()


def test_smoke_passes():
    d = run_android_runtime_smoke()
    assert d["passed"] is True
    assert all(d["scenarios"].values())


def test_ownership_matches_p18():
    # LCF owns the classes it is built for; GGUF owns free language (S10)
    assert workload_owner("factual") == "lcf"
    assert workload_owner("procedural") == "lcf"
    assert workload_owner("technical_reasoning") == "lcf"
    assert workload_owner("transfer") == "lcf"
    assert workload_owner("free_language") == "gguf"


def test_mobile_envelope_holds_only_skill_segment():
    data = _lcf()
    rt = CognitiveRuntime(data, device_profile="mid_phone")
    # only the LBCO skill payload is decoded/held — not the whole .lcf
    assert 0 < rt.segments_loaded < rt.lcf_bytes
    assert rt.skill_bytes[:4] == b"LBCO"
    assert rt.lcf_bytes == len(data)


def test_lcf_classes_run_on_device_with_zero_neural():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone")
    for cls in ("factual", "procedural", "technical_reasoning", "transfer"):
        r = rt.run(cls, _obs())
        assert r.executed_on == "cee"
        assert r.cee_neural_calls == 0
        assert r.route_neural_involved is False
        assert r.route_level == "L0"


def test_cee_verdict_equals_p15_vm_direct():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone")
    direct = rt._vm.run(rt._skill_name, dict(_obs()))
    r = rt.run("technical_reasoning", _obs())
    assert r.outcome == direct.outcome
    assert r.action == direct.action
    assert r.diagnosis == direct.diagnosis


def test_ceded_class_routes_to_local_gguf_on_mid_phone():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone")
    r = rt.run("free_language", _obs())
    assert r.executed_on == "gguf_agent:local_tiny_gguf"
    assert r.route_neural_involved is True
    assert r.outcome is None  # the CEE did not answer a ceded class


def test_weak_phone_escalates_to_cloud():
    rt = CognitiveRuntime(_lcf(), device_profile="weak_phone")
    r = rt.run("free_language", _obs())
    assert r.executed_on == "gguf_agent:cloud_frontend"
    assert r.route_level == "L7"
    assert any(b == "L5:NO_LOCAL_GGUF" for b in r.blocked)


def test_thermal_throttling_blocks_local_gguf():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone")
    rt.set_thermal(True)
    r = rt.run("free_language", _obs())
    assert r.executed_on == "gguf_agent:cloud_frontend"
    assert any(b == "L5:THERMAL_THROTTLING" for b in r.blocked)
    # and the CEE classes are UNAFFECTED by thermal (they use no model)
    r2 = rt.run("technical_reasoning", _obs())
    assert r2.executed_on == "cee" and r2.cee_neural_calls == 0


def test_low_battery_blocks_local_gguf():
    # mid_phone can run L5, but a low, uncharged battery blocks local neural
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone",
                          battery_percent=5, charging=False)
    r = rt.run("free_language", _obs())
    assert r.executed_on != "gguf_agent:local_tiny_gguf"
    assert any("L5:LOW_BATTERY" in b for b in r.blocked)


def test_battery_when_charging_allows_local_gguf():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone",
                          battery_percent=5, charging=True)
    r = rt.run("free_language", _obs())
    # charging overrides the low-battery gate (min_battery is only for non-charging)
    assert r.executed_on == "gguf_agent:local_tiny_gguf"


def test_sandbox_instruction_budget_is_error_not_hang():
    rt = CognitiveRuntime(_lcf(), device_profile="mid_phone", max_instructions=1)
    with pytest.raises(CognitiveVMError):
        rt.run("technical_reasoning", _obs())


def test_deterministic_zero_model_calls():
    a = CognitiveRuntime(_lcf(), "mid_phone").run("factual", _obs())
    b = CognitiveRuntime(_lcf(), "mid_phone").run("factual", _obs())
    assert a == b
    assert a.cee_neural_calls == 0


def test_lcf_without_skill_segment_rejected():
    from lola_lcf_file import build_lcf
    bad = build_lcf(name="x", domain="x", segments={"g": ("LCPK", b"\x00\x01")})
    with pytest.raises(ValueError):
        CognitiveRuntime(bad, device_profile="mid_phone")


def test_dynamic_state_mutation_is_permanent_until_changed():
    rt = CognitiveRuntime(_lcf(), "mid_phone")
    assert rt.run("free_language", _obs()).executed_on == "gguf_agent:local_tiny_gguf"
    rt.set_thermal(True)
    assert rt.run("free_language", _obs()).executed_on == "gguf_agent:cloud_frontend"
    rt.set_thermal(False)
    assert rt.run("free_language", _obs()).executed_on == "gguf_agent:local_tiny_gguf"

"""P10 knowledge-compiler tests — competence compilation, run/transfer,
regression gate, and the fail-closed paths.
"""
import pytest

from lola_knowledge_compiler import (
    compile_knowledge, run_skill, transfer_skill, run_regression,
    CandidateSkill, RegressionReport,
)


def _eps():
    return [
        {"episode_id": "e1", "outcome": "SUCCESS", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "tripped", "motor_powered": False},
         "action": "reseat_breaker"},
        {"episode_id": "e2", "outcome": "SUCCESS", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "tripped", "motor_powered": False},
         "action": "reseat_breaker"},
        {"episode_id": "e3", "outcome": "SUCCESS", "origin_domains": ("meter",),
         "observations": {"power_loss": True, "breaker_state": "tripped", "motor_powered": False},
         "action": "reseat_breaker"},
        {"episode_id": "e4", "outcome": "FAILED", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "ok", "motor_powered": False},
         "action": "swap_motor"},
    ]


def test_compiles_competence_not_text():
    sk = compile_knowledge(_eps(), domain="power")
    assert sk.status == "COMPILED"
    # structure, not a summary: a topology with roles + explicit conditions
    assert any(t.role == "discriminator" for t in sk.causal_topology)
    assert ("breaker_state", "tripped") in sk.conditions
    # executable steps: check -> diagnose -> recover
    assert [s.kind for s in sk.steps] == ["check", "diagnose", "recover"]
    assert sk.recovery_action == "reseat_breaker"
    assert sk.independent_origins >= 1


def test_exceptions_recorded_exactly():
    sk = compile_knowledge(_eps(), domain="power")
    assert len(sk.exception_records) == 1
    assert sk.exception_records[0].episode_id == "e4"
    assert sk.exception_records[0].deviations == {"breaker_state": "ok"}


def test_incomplete_fails_closed_below_two_successes():
    eps = _eps()
    assert compile_knowledge(eps[:1], domain="power").status == "INCOMPLETE"
    assert compile_knowledge(eps[:1] + eps[3:], domain="power").status == "INCOMPLETE"
    # zero successes at all
    assert compile_knowledge(eps[3:], domain="power").status == "INCOMPLETE"


def test_incomplete_when_actions_disagreement():
    eps = _eps()
    eps[2]["action"] = "different_action"
    sk = compile_knowledge(eps, domain="power")
    assert sk.status == "INCOMPLETE"


def test_run_applies_when_conditions_hold():
    sk = compile_knowledge(_eps(), domain="power")
    res = run_skill(sk, {"domain": "power",
                         "observations": {"power_loss": True,
                                          "breaker_state": "tripped",
                                          "motor_powered": "UNOBSERVED"}})
    assert res.success is True
    assert res.action == "reseat_breaker"
    assert res.reason == "applied"
    assert bool(res) is True


def test_run_declines_when_condition_not_met():
    sk = compile_knowledge(_eps(), domain="power")
    res = run_skill(sk, {"domain": "power",
                         "observations": {"power_loss": True,
                                          "breaker_state": "ok"}})
    assert res.success is False
    assert res.reason == "condition_not_met"
    assert res.action is None  # no false recovery


def test_run_domain_mismatch():
    sk = compile_knowledge(_eps(), domain="power")
    res = run_skill(sk, {"domain": "hydraulics",
                         "observations": {"breaker_state": "tripped"}})
    assert res.success is False and res.reason == "domain_mismatch"


def test_run_incomplete_skill_never_applies():
    sk = compile_knowledge(_eps()[:1], domain="power")
    res = run_skill(sk, {"domain": "power",
                         "observations": {"breaker_state": "tripped"}})
    assert res.success is False and res.reason == "incomplete"


def test_transfer_to_unseen_domain_via_mapping():
    sk = compile_knowledge(_eps(), domain="power")
    mapped = {"breaker_state": "valve_state", "power_loss": "supply_low"}
    res = transfer_skill(sk, mapped, {"observations": {"supply_low": True,
                                                       "valve_state": "tripped"}})
    assert res.success is True
    assert res.mapped_from == "power"
    # the renamed diagnosis mentions the target key
    assert "valve_state=" in res.diagnosis


def test_transfer_declines_when_mapped_condition_not_met():
    sk = compile_knowledge(_eps(), domain="power")
    res = transfer_skill(sk, {"breaker_state": "valve_state"},
                         {"observations": {"valve_state": "closed"}})
    assert res.success is False and res.reason == "condition_not_met"


def test_transfer_unobserved_mapped_key_declines():
    sk = compile_knowledge(_eps(), domain="power")
    res = transfer_skill(sk, {"breaker_state": "valve_state"},
                         {"observations": {}})
    assert res.success is False and res.reason == "unobserved"


def test_regression_clean_on_origin():
    sk = compile_knowledge(_eps(), domain="power")
    reg = run_regression(sk, _eps())
    assert isinstance(reg, RegressionReport)
    assert reg.status == "NO_REGRESSION"
    assert reg.regressions == ()
    assert reg.success_checked == 3 and reg.failure_checked == 1
    assert bool(reg) is True


def test_regression_detected_when_success_not_handled():
    sk = compile_knowledge(_eps(), domain="power")
    broken = _eps()
    broken[0]["observations"]["breaker_state"] = "weird"
    reg = run_regression(sk, broken)
    assert reg.status == "REGRESSION"
    assert len(reg.regressions) == 1
    assert reg.regressions[0][0] == "e1"


def test_skill_serializable():
    sk = compile_knowledge(_eps(), domain="power")
    d = sk.to_dict()
    assert d["status"] == "COMPILED"
    assert d["recovery_action"] == "reseat_breaker"
    assert isinstance(d["causal_topology"], list)
    # frozen dataclass identity
    assert sk == sk


def test_deterministic_compile():
    assert compile_knowledge(_eps(), domain="power") == \
        compile_knowledge(list(reversed(_eps())), domain="power")

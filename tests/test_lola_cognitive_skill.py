"""P14 cognitive-skill-compiler tests — the §9 Skill Object, §35 STEP program,
deterministic fail-closed execution, §10 lifecycle, §11 fork-instead-of-
corruption, §12 networks, and §35 -> P12 bytecode.
"""
import pytest

from lola_cognitive_skill import (
    compile_cognitive_skill, run_cognitive_skill, advance_maturity, demote,
    retire, on_regression, fork_skill, to_bytecode, Maturity, SkillStatus,
    CognitiveSkillNetwork, run_cognitive_skill_smoke,
)
from lola_knowledge_compiler import compile_knowledge


def _power_candidate():
    eps = [
        {"episode_id": f"e{i}", "outcome": "SUCCESS", "origin_domains": ("sensor",),
         "observations": {"power_loss": True, "breaker_state": "tripped",
                          "load_present": True},
         "action": "reset_breaker"} for i in range(4)
    ] + [
        {"episode_id": "f0", "outcome": "FAILED", "origin_domains": ("meter",),
         "observations": {"power_loss": True, "breaker_state": "ok",
                          "load_present": True},
         "action": "replace_fuse"},
    ]
    return compile_knowledge(eps, domain="power")


# --- §9 the Skill Object -----------------------------------------------------
def test_compiles_full_skill_object_from_p10():
    sk = compile_cognitive_skill(_power_candidate())
    assert sk.skill_id and sk.name == "diagnose_power" and sk.domain == "power"
    assert sk.version == 1
    assert sk.maturity is Maturity.CANDIDATE
    assert sk.status is SkillStatus.ACTIVE
    assert ("breaker_state", "tripped") in sk.activation_conditions
    assert "breaker_state" in sk.required_inputs
    assert "reset_breaker" in sk.recovery
    # provenance traces to the training episodes + the compiler lineage
    assert "e0" in sk.provenance and any(p.startswith("compiled_by:P14") for p in sk.provenance)
    # every §9 field is present
    for f in ("operators", "decision_points", "evidence_requirements",
              "termination_conditions", "failure_conditions", "exceptions",
              "validated_transfer_level", "program"):
        assert hasattr(sk, f)


def test_serialization_is_stable():
    sk = compile_cognitive_skill(_power_candidate())
    d1, d2 = sk.to_dict(), sk.to_dict()
    assert d1 == d2
    assert d1["maturity"] == "CANDIDATE" and d1["status"] == "ACTIVE"
    assert d1["id"] == sk.skill_id


# --- §35 the STEP program ----------------------------------------------------
def test_program_has_precondition_step_stop_fail():
    sk = compile_cognitive_skill(_power_candidate())
    ops = [op for op, _ in sk.program]
    for want in ("PRECONDITION", "STEP", "STOP", "FAIL"):
        assert want in ops
    # the PRECONDITION encodes the activation condition
    assert any("breaker_state" in payload for op, payload in sk.program
               if op == "PRECONDITION")


# --- execution (fail-closed) -------------------------------------------------
def test_run_solved_stops_with_cause_and_action():
    sk = compile_cognitive_skill(_power_candidate())
    r = run_cognitive_skill(sk, {"power_loss": True, "breaker_state": "tripped",
                                 "load_present": True})
    assert r.outcome == "STOP" and r.solved
    assert r.cause and "reset_breaker" in str(r.action)
    assert r.operators_executed and r.evidence


def test_run_insufficient_evidence_fails_honestly():
    sk = compile_cognitive_skill(_power_candidate())
    r = run_cognitive_skill(sk, {"power_loss": True, "load_present": True})
    assert r.outcome == "FAIL" and not r.solved and r.cause is None


def test_run_activation_not_met_declines():
    sk = compile_cognitive_skill(_power_candidate())
    r = run_cognitive_skill(sk, {"power_loss": True, "breaker_state": "ok",
                                 "load_present": True})
    assert r.outcome == "ACTIVATION_NOT_MET" and not r.solved


def test_execution_is_deterministic():
    sk = compile_cognitive_skill(_power_candidate())
    obs = {"power_loss": True, "breaker_state": "tripped", "load_present": True}
    assert run_cognitive_skill(sk, obs) == run_cognitive_skill(sk, dict(obs))


# --- §10 lifecycle ------------------------------------------------------------
def test_maturity_ladder_is_ordered():
    order = [m.value for m in Maturity]
    for rung in ("CANDIDATE", "OBSERVED", "REPEATED", "GENERALIZED",
                 "T0", "T1", "T2", "T3", "MATURE"):
        assert rung in order
    assert order.index("CANDIDATE") < order.index("MATURE")


def test_advance_moves_forward_and_keeps_original():
    sk = compile_cognitive_skill(_power_candidate())
    nxt = advance_maturity(sk, "OBSERVED")
    assert nxt.maturity is Maturity.OBSERVED
    assert sk.maturity is Maturity.CANDIDATE


def test_advance_cannot_go_backwards():
    sk = compile_cognitive_skill(_power_candidate())
    with pytest.raises(ValueError):
        advance_maturity(sk, "CANDIDATE")
    obs = advance_maturity(sk, "OBSERVED")
    with pytest.raises(ValueError):
        advance_maturity(obs, "CANDIDATE")


def test_maturity_gains_transfer_level():
    sk = compile_cognitive_skill(_power_candidate())
    t2 = advance_maturity(advance_maturity(sk, "OBSERVED"), "T2")
    assert t2.validated_transfer_level == 2
    t3 = advance_maturity(t2, "T3")
    assert t3.validated_transfer_level == 3


def test_walk_to_mature_then_demote():
    sk = compile_cognitive_skill(_power_candidate())
    for rung in ("OBSERVED", "REPEATED", "GENERALIZED", "T0", "T1", "T2", "T3", "MATURE"):
        sk = advance_maturity(sk, rung)
    assert sk.maturity is Maturity.MATURE
    d = demote(sk, "T2")
    assert d.maturity is Maturity.T2 and d.status is SkillStatus.DEMOTED
    assert d.skill_id == sk.skill_id          # demotion is not a new skill
    with pytest.raises(ValueError):
        demote(sk, "MATURE")                  # demote must move down


def test_retire():
    sk = compile_cognitive_skill(_power_candidate())
    assert retire(sk).status is SkillStatus.RETIRED


# --- §11 fork instead of corruption ------------------------------------------
def test_fork_creates_guarded_child_restarting_maturity():
    sk = compile_cognitive_skill(_power_candidate())
    child = fork_skill(sk, guard={"config": "B"})
    assert child.parent == sk.skill_id
    assert child.version == sk.version + 1
    assert child.maturity is Maturity.CANDIDATE
    assert child.status is SkillStatus.ACTIVE
    assert ("config", "B") in child.activation_conditions
    assert any("fork_of:" in p for p in child.provenance)


def test_fork_guard_blocks_activation_while_parent_fires():
    sk = compile_cognitive_skill(_power_candidate())
    obs = {"power_loss": True, "breaker_state": "tripped", "load_present": True}
    child = fork_skill(sk, guard={"config": "B"})
    # without the guard, the child declines (its activation needs config=B)
    assert run_cognitive_skill(child, obs).outcome == "ACTIVATION_NOT_MET"
    # with the guard, it fires
    r = run_cognitive_skill(child, dict(obs, config="B"))
    assert r.outcome == "STOP" and r.solved
    # the parent still fires (not corrupted by the fork)
    assert run_cognitive_skill(sk, obs).solved


def test_on_regression_decision():
    sk = compile_cognitive_skill(_power_candidate())
    assert on_regression(sk, failing_config="B") == "FORK"
    assert on_regression(sk) == "REPAIR"


# --- §12 networks -------------------------------------------------------------
def test_network_composes_subskills():
    sk = compile_cognitive_skill(_power_candidate())
    net = CognitiveSkillNetwork(sk, subskills=(sk,))
    assert net.root.skill_id == sk.skill_id
    assert len(net.subskills) == 1
    # names() dedupes the root from its subskills
    assert net.names() == [sk.name]
    assert set(net.to_dict()) == {"root", "subskills"}


def test_network_with_distinct_subskill():
    sk = compile_cognitive_skill(_power_candidate())
    child = fork_skill(sk, guard={"config": "B"})
    net = CognitiveSkillNetwork(sk, subskills=(child,))
    assert net.names() == [sk.name, child.name]


# --- §35 -> P12 bytecode ------------------------------------------------------
def test_bytecode_compiles_to_p12_format():
    sk = compile_cognitive_skill(_power_candidate())
    prog = to_bytecode(sk)
    assert prog.to_bytes()[:4] == b"LBCO"
    assert any("reset_breaker" in instr for instr in prog.program)
    assert any(instr.startswith("CHECK breaker_state") for instr in prog.program)
    assert to_bytecode(sk) == prog


# --- smoke --------------------------------------------------------------------
def test_smoke_all_green():
    sm = run_cognitive_skill_smoke()
    assert sm["passed"] is True
    assert all(v is True for v in sm["scenarios"].values())
    assert sm["neural_calls"] == 0 and sm["network_calls"] == 0

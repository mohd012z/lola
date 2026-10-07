"""P15 cognitive-VM tests — section 36 instruction set + section 37 order
(semantic correctness proven before any runtime optimization): the byte-level
VM must reproduce P14's verified verdicts on all 20 decisive problems.
"""
import pytest

from lola_cognitive_vm import (
    CognitiveVM, CognitiveVMError, decode_program, disassemble,
    assemble_causal, run_cognitive_vm_smoke, VMResult,
)
from lola_cognitive_skill import compile_cognitive_skill, to_bytecode, run_cognitive_skill
from lola_knowledge_compiler import compile_knowledge, _rename
from lola_decisive_experiment import training_episodes, test_problems, _apply_value_map


def _candidate(domain):
    sub = [e for e in training_episodes() if e.get("domain") == domain]
    return compile_knowledge(sub, domain=domain)


def _renamed_cooling():
    sk = _rename(_candidate("cooling"),
                 {"valve_state": "valve_position", "flow": "flow_low"})
    return _apply_value_map(sk, {"closed": "shut", "none": "absent"})


def _bytes_for(domain):
    return to_bytecode(compile_cognitive_skill(_candidate(domain))).to_bytes()


def _all_programs():
    return {
        "power": _bytes_for("power"),
        "network": _bytes_for("network"),
        "cooling": _bytes_for("cooling"),
        "valve_ctrl": to_bytecode(
            compile_cognitive_skill(_renamed_cooling())).to_bytes(),
    }


# --- §37: semantic equivalence (THE first duty) -------------------------------
def test_vm_reproduces_p14_reference_on_all_20_problems():
    programs = _all_programs()
    by_domain = {"power": _candidate("power"), "network": _candidate("network"),
                 "cooling": _candidate("cooling"), "valve_ctrl": _renamed_cooling()}
    vm = CognitiveVM(programs, entry="power")
    for p in test_problems():
        got = vm.run(p.domain, dict(p.observations))
        ref = run_cognitive_skill(compile_cognitive_skill(by_domain[p.domain]),
                                  dict(p.observations))
        assert got.outcome == ref.outcome, p.problem_id
        assert got.action == ref.action, p.problem_id
        if p.expect == "applied":
            assert got.solved and got.action == p.truth_action


def test_vm_outcomes_are_the_proven_trichotomy_plus_unknown():
    vm = CognitiveVM(_all_programs(), entry="power")
    outcomes = {vm.run(p.domain, dict(p.observations)).outcome
                for p in test_problems()}
    assert outcomes <= {"STOP", "FAIL", "ACTIVATION_NOT_MET", "UNKNOWN"}
    assert "STOP" in outcomes and "FAIL" in outcomes


# --- strict byte decoder --------------------------------------------------------
def test_decode_rejects_bad_magic_version_truncation_trailing():
    code = _bytes_for("power")
    for bad in (b"XXXX" + code[4:], code[:4] + bytes([9]) + code[5:],
                code[:-1], code + b"\x01", code[:2]):
        with pytest.raises(CognitiveVMError):
            decode_program(bad)


def test_decode_rejects_v2_op_in_v1_program():
    code = bytearray(_bytes_for("power"))
    code[-1:-1] = bytes([0x0B])  # BRANCH_UNKNOWN (v2) before HALT
    with pytest.raises(CognitiveVMError):
        decode_program(bytes(code))


def test_disassemble_is_inverse_of_encode():
    prog = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("FETCH_CAUSES", "a", "b"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "k", "v"),
        ("EMIT_GAP", "x"),
        ("RETURN",),
    ])
    ops = disassemble(prog)
    assert ops[0] == ("LOAD_GOAL", ("g",))
    assert ops[1] == ("FETCH_CAUSES", ("a", "b"))
    assert ("MATCH_STATE", ("k", "v")) in ops
    assert ops[-1] == ("HALT", ())


# --- §36 causal tournament ------------------------------------------------------
def _tournament1():
    return assemble_causal([
        ("LOAD_GOAL", "diagnose power loss"),
        ("FETCH_CAUSES", "breaker_tripped", "fuse_blown"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "tripped"),
        ("ASSERT_EVIDENCE", "breaker_state"),
        ("DIAGNOSE", "power: breaker tripped"),
        ("RECOVER", "reset_breaker"),
        ("RETURN",),
    ])


def test_tournament_verifies_matching_hypothesis():
    vm = CognitiveVM(programs={"main": _tournament1()})
    r = vm.run("main", {"power_loss": True, "breaker_state": "tripped"})
    assert r.outcome == "STOP" and r.action == "reset_breaker"
    assert r.diagnosis == "power: breaker tripped"
    assert r.goal == "diagnose power loss"
    assert r.instructions >= 5
    assert r.evidence and any("checked:breaker_state" in e for e in r.evidence)


def test_tournament_falsifies_and_says_unknown_honestly():
    vm = CognitiveVM(programs={"main": _tournament1()})
    # mismatch -> falsified -> queue empty -> UNKNOWN (not an invention)
    r = vm.run("main", {"power_loss": True, "breaker_state": "ok"})
    assert r.outcome == "UNKNOWN" and not r.solved
    assert r.falsified == (("breaker_tripped", "mismatch:breaker_state=ok!=tripped"),)
    # unobserved -> falsified (honest) -> UNKNOWN
    r2 = vm.run("main", {"power_loss": True})
    assert r2.outcome == "UNKNOWN"
    assert r2.falsified[0][1] == "unobserved:breaker_state"


def test_two_branch_tournament_falsify_then_verify():
    prog = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("FETCH_CAUSES", "breaker_tripped", "fuse_blown"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "tripped"),
        ("DIAGNOSE", "power: breaker tripped"),
        ("RECOVER", "reset_breaker"),
        ("RETURN",),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "breaker_state", "ok"),
        ("MATCH_STATE", "fuse_state", "blown"),
        ("DIAGNOSE", "power: fuse blown"),
        ("RECOVER", "replace_fuse"),
        ("RETURN",),
    ])
    vm = CognitiveVM(programs={"main": prog})
    a = vm.run("main", {"breaker_state": "tripped"})
    assert a.outcome == "STOP" and a.action == "reset_breaker"
    b = vm.run("main", {"breaker_state": "ok", "fuse_state": "blown"})
    assert b.outcome == "STOP" and b.action == "replace_fuse"
    assert b.falsified[0][0] == "breaker_tripped"
    c = vm.run("main", {"breaker_state": "closed", "fuse_state": "ok"})
    assert c.outcome == "UNKNOWN" and len(c.falsified) == 2


def test_explicit_falsify_and_emit_gap_branch_unknown():
    prog = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("FETCH_CAUSES", "h1"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("MATCH_STATE", "k", "v"),
        ("FALSIFY",),
        ("BRANCH_UNKNOWN",),
    ])
    r = CognitiveVM(programs={"main": prog}).run("main", {"k": "v"})
    assert r.outcome == "UNKNOWN"
    prog2 = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("EMIT_GAP", "need fuse state sensor"),
        ("BRANCH_UNKNOWN",),
    ])
    r2 = CognitiveVM(programs={"main": prog2}).run("main", {})
    assert r2.outcome == "UNKNOWN" and "need fuse state sensor" in r2.gaps


# --- CALL_SKILL composition ------------------------------------------------------
def test_call_skill_composes_nested_v1_skill():
    sub = _bytes_for("power")
    main = assemble_causal([
        ("LOAD_GOAL", "power"),
        ("FETCH_CAUSES", "power_skill"),
        ("MARK",),
        ("CREATE_HYPOTHESIS",),
        ("CALL_SKILL", "power"),
        ("RETURN",),
    ])
    vm = CognitiveVM(programs={"main": main, "power": sub})
    r = vm.run("main", {"power_loss": True, "breaker_state": "tripped",
                        "load_present": True})
    assert r.outcome == "STOP" and r.action == "reset_breaker"
    assert r.nested_calls == 1
    # nested skill declined -> hypothesis falsified with skill_ reason -> UNKNOWN
    r2 = vm.run("main", {"power_loss": True, "breaker_state": "ok",
                         "load_present": True})
    assert r2.outcome == "UNKNOWN"
    assert r2.falsified[0][1].startswith("skill_power:")
    # nested skill unobserved (FAIL) also falsifies
    r3 = vm.run("main", {"power_loss": True, "load_present": True})
    assert r3.outcome == "UNKNOWN" and r3.falsified[0][1].startswith("skill_power:")


def test_call_skill_unknown_program_is_an_error():
    prog = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("CALL_SKILL", "nope"),
        ("RETURN",),
    ])
    vm = CognitiveVM(programs={"main": prog})
    with pytest.raises(CognitiveVMError):
        vm.run("main", {})


# --- sandbox (section 37: correctness first) ------------------------------------
def test_self_calling_program_is_bounded():
    selfref = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("CALL_SKILL", "loop"),
        ("RETURN",),
    ])
    vm = CognitiveVM(programs={"loop": selfref}, entry="loop")
    with pytest.raises(CognitiveVMError):
        vm.run("loop", {})


def test_instruction_budget_is_enforced():
    prog = assemble_causal([
        ("LOAD_GOAL", "g"),
        ("EMIT_GAP", "x"),
        ("RETURN",),
    ])
    with pytest.raises(CognitiveVMError):
        CognitiveVM(programs={"main": prog}, max_instructions=2).run("main", {})


def test_unknown_program_name_is_an_error():
    vm = CognitiveVM({"power": _bytes_for("power")}, entry="power")
    with pytest.raises(CognitiveVMError):
        vm.run("nope", {})
    with pytest.raises(CognitiveVMError):
        CognitiveVM({})  # no entry


# --- determinism -----------------------------------------------------------------
def test_execution_is_deterministic():
    prog = _tournament1()
    vm = CognitiveVM(programs={"main": prog})
    a, b = vm.run("main", {"breaker_state": "tripped"}), \
        vm.run("main", {"breaker_state": "tripped"})
    assert (a.outcome, a.instructions, a.evidence, a.falsified) == \
           (b.outcome, b.instructions, b.evidence, b.falsified)


def test_result_is_serializable():
    vm = CognitiveVM(programs={"main": _tournament1()})
    r = vm.run("main", {"breaker_state": "tripped"})
    import json
    json.dumps({"outcome": r.outcome, "evidence": list(r.evidence),
                "falsified": [list(f) for f in r.falsified]})


# --- smoke ------------------------------------------------------------------------
def test_smoke_all_green():
    sm = run_cognitive_vm_smoke()
    assert sm["passed"] is True
    assert all(sm["scenarios"].values())
    assert sm["neural_calls"] == 0 and sm["network_calls"] == 0

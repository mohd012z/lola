"""P14 — cognitive skill compiler (thread section 25 'P14', sections 9-12, 34, 35).

P14 compiles the competence P10 extracts from episodes into the full
**CognitiveSkill** object — *executable competence*, not text (section 34).
It builds ON the proven stack and never re-implements it:

* **P10 `CandidateSkill`** — the source competence (conditions, exceptions,
  diagnosis, recovery, provenance). P14 does not re-derive it.
* **P12 cognitive bytecode** — the compiled skill's operator program compiles
  to the P12 `LBCO` bytecode program (section 35: 'This can later compile to
  cognitive bytecode').

Section 9 — the Skill Object. A skill is:

    id, activation_conditions, required_inputs, preconditions, operators[],
    decision_points[], evidence_requirements[], termination_conditions,
    failure_conditions, recovery[], exceptions[], validated_transfer_level,
    maturity, version, provenance

Section 10 — the lifecycle: CANDIDATE -> OBSERVED -> REPEATED -> GENERALIZED
-> T0 -> T1 -> T2 -> T3 -> MATURE, and on regression: DEMOTE -> REPAIR / FORK
/ RETIRE. Skills are not immutable; the maturity is data.

Section 11 — **fork instead of corruption**: when a skill regresses under a
configuration, do not rewrite it globally — fork a guarded child
(v3-A / v3-B) that restarts maturity under its condition. This prevents
catastrophic overgeneralization.

Section 12 — **skill networks**: compose independently reusable subskills
instead of one giant diagnose-everything skill.

Section 35 — the STEP program: PRECONDITION / STEP... / STOP / FAIL — an
inspectable, executable causal procedure.

Execution is deterministic and fail-closed: a scenario either (a) activates
and stops with a verified cause (STOP), (b) lacks the evidence to decide
(FAIL — the honest answer, preferred over a confident invention), or (c) is
evaluated but the activation gate does not hold (ACTIVATION_NOT_MET —
declined). No model, no network.
"""
from __future__ import annotations
from dataclasses import dataclass, field, replace
from enum import Enum
from typing import Any, Mapping

from lola_knowledge_compiler import CandidateSkill
from lola_mobile_opt import compile_skill_bytecode, BytecodeProgram

# --- lifecycle (section 10) --------------------------------------------------
class Maturity(Enum):
    CANDIDATE = "CANDIDATE"
    OBSERVED = "OBSERVED"
    REPEATED = "REPEATED"
    GENERALIZED = "GENERALIZED"
    T0 = "T0"
    T1 = "T1"
    T2 = "T2"
    T3 = "T3"
    MATURE = "MATURE"


class SkillStatus(Enum):
    ACTIVE = "ACTIVE"
    DEMOTED = "DEMOTED"
    RETIRED = "RETIRED"


# --- the CognitiveSkill object (section 9) -----------------------------------
@dataclass(frozen=True)
class CognitiveSkill:
    skill_id: str
    name: str
    domain: str
    status: SkillStatus
    maturity: Maturity
    version: int
    validated_transfer_level: int          # 0 = unproven, 1 = renamed, 2 = topology, 3 = cross-domain
    activation_conditions: tuple[tuple[str, Any], ...]   # must ALL hold to activate
    required_inputs: tuple[str, ...]                  # must ALL be observed to decide
    preconditions: tuple[tuple[str, Any], ...]        # (key, expected) gate (== activation here)
    operators: tuple[tuple[str, str], ...]            # inspectable operator plan
    decision_points: tuple[str, ...]                  # the discriminating checks
    evidence_requirements: tuple[str, ...]            # evidence the proof needs
    termination_conditions: tuple[str, ...]           # STOP when ...
    failure_conditions: tuple[str, ...]               # FAIL when ...
    recovery: tuple[str, ...]                          # the actions that worked
    exceptions: tuple[Mapping, ...]                    # P10 exception records (as dicts)
    diagnosis: str
    provenance: tuple[str, ...]                        # source episodes + compiler lineage
    program: tuple[tuple[str, str], ...] = field(default=tuple())  # §35 STEP program
    parent: str | None = None                # §11: the skill this was forked from

    def to_dict(self) -> dict:
        return {
            "id": self.skill_id, "name": self.name, "domain": self.domain,
            "status": self.status.value, "maturity": self.maturity.value,
            "version": self.version, "parent": self.parent,
            "validated_transfer_level": self.validated_transfer_level,
            "activation_conditions": [list(c) for c in self.activation_conditions],
            "required_inputs": list(self.required_inputs),
            "preconditions": [list(c) for c in self.preconditions],
            "operators": [list(o) for o in self.operators],
            "decision_points": list(self.decision_points),
            "evidence_requirements": list(self.evidence_requirements),
            "termination_conditions": list(self.termination_conditions),
            "failure_conditions": list(self.failure_conditions),
            "recovery": list(self.recovery),
            "exceptions": [dict(e) for e in self.exceptions],
            "diagnosis": self.diagnosis,
            "provenance": list(self.provenance),
            "program": [list(p) for p in self.program],
        }


# --- execution result ---------------------------------------------------------
@dataclass(frozen=True)
class CognitiveRunResult:
    outcome: str                 # STOP | FAIL | ACTIVATION_NOT_MET
    solved: bool
    cause: str | None
    action: str | None
    evidence: tuple[str, ...]
    operators_executed: tuple[str, ...]

    def __bool__(self) -> bool:
        return self.solved


# --- the compiler (P10 -> §9 object) ------------------------------------------
def compile_cognitive_skill(candidate: CandidateSkill, *,
                            guard: Mapping[str, Any] | None = None,
                            version: int = 1,
                            maturity: Maturity = Maturity.CANDIDATE,
                            skill_id: str | None = None,
                            parent: str | None = None) -> CognitiveSkill:
    """Compile P10's CandidateSkill into the full §9 CognitiveSkill.

    `guard` (a fork condition, §11) is added to the activation conditions so
    the child only fires under its own configuration.
    """
    base_id = candidate.domain + "_" + (candidate.recovery_action or "diagnose")
    sid = skill_id or (f"{base_id}_v{version}" if not guard
                       else f"{base_id}_{_guard_label(guard)}_v{version}")
    activation = tuple(candidate.conditions)
    if guard:
        activation = activation + tuple(sorted(guard.items()))
    required = tuple(sorted(k for k, _ in candidate.conditions))
    decision = tuple(sorted(k for k, _ in candidate.conditions))
    evidence_req = required + ("diagnosis_statement",)
    # §35 operator plan (inspectable), then the STEP program
    operators = (
        ("precondition_gate", f"{len(activation)} conditions"),
        ("compare_expected_observed", ";".join(f"{k}=?" for k in required)),
        ("locate_first_divergence", "activation order"),
        ("diagnose", candidate.diagnosis or "pattern confirmed"),
        ("recover", ";".join(candidate.recovery_action and [candidate.recovery_action]) or "none"),
    )
    prog: list[tuple[str, str]] = []
    for k, v in activation:
        prog.append(("PRECONDITION", f"{k} = {v}"))
    for k in required:
        prog.append(("STEP", f"observe {k}"))
    if candidate.status == "COMPILED" and candidate.conditions:
        prog.append(("STEP", f"diagnose: {candidate.diagnosis}"))
        if candidate.recovery_action:
            prog.append(("STEP", f"recover: {candidate.recovery_action}"))
        prog.append(("STOP", "verified causal divergence"))
    else:
        prog.append(("STOP", "verified causal divergence"))
    prog.append(("FAIL", "insufficient evidence"))

    exceptions = tuple(e.to_dict() for e in candidate.exception_records)
    provenance = tuple(candidate.episode_ids) + (f"compiled_by:P14/v{version}",)
    if parent:
        provenance = provenance + (f"fork_of:{parent}",)

    return CognitiveSkill(
        skill_id=sid, name=f"diagnose_{candidate.domain}", domain=candidate.domain,
        status=SkillStatus.ACTIVE, maturity=maturity, version=version,
        parent=parent,
        validated_transfer_level=0,
        activation_conditions=activation, required_inputs=required,
        preconditions=activation, operators=operators, decision_points=decision,
        evidence_requirements=evidence_req,
        termination_conditions=("all preconditions hold and diagnosis verified",),
        failure_conditions=("a required input is unobserved",),
        recovery=(candidate.recovery_action,) if candidate.recovery_action else (),
        exceptions=exceptions, diagnosis=candidate.diagnosis,
        provenance=provenance, program=tuple(prog),
    )


def _guard_label(guard: Mapping[str, Any]) -> str:
    return "_".join(f"{k}={v}" for k, v in sorted(guard.items()))


# --- execution (deterministic, fail-closed) -----------------------------------
def run_cognitive_skill(skill: CognitiveSkill, observations: Mapping) -> CognitiveRunResult:
    """Run a skill on raw observations.

    * a required input missing  -> FAIL (insufficient evidence — honest)
    * all present, gate fails    -> ACTIVATION_NOT_MET (declined)
    * all present, gate holds    -> STOP (solved: cause + recovery)
    """
    obs = dict(observations)
    missing = [k for k in skill.required_inputs if k not in obs]
    if missing:
        return CognitiveRunResult("FAIL", False, None, None,
                                  evidence=tuple(f"unobserved:{k}" for k in missing),
                                  operators_executed=("precondition_gate",))
    for k, expected in skill.activation_conditions:
        if obs.get(k) != expected:
            return CognitiveRunResult(
                "ACTIVATION_NOT_MET", False, None, None,
                evidence=tuple(f"checked:{k}={obs.get(k)}!={expected}"),
                operators_executed=("precondition_gate", "compare_expected_observed",
                                    "locate_first_divergence"))
    # activated: execute the full plan
    evidence = tuple(f"checked:{k}={obs[k]}" for k, _ in skill.activation_conditions)
    return CognitiveRunResult(
        "STOP", True, skill.diagnosis or None,
        skill.recovery[0] if skill.recovery else None,
        evidence=evidence + ("diagnosis_statement",),
        operators_executed=tuple(op for op, _ in skill.operators))


# --- lifecycle (section 10) ---------------------------------------------------
def advance_maturity(skill: CognitiveSkill, target: "Maturity | str") -> CognitiveSkill:
    """Advance along the §10 ladder (must move forward). Returns a new skill."""
    t = target if isinstance(target, Maturity) else Maturity(target)
    if list(Maturity).index(t) <= list(Maturity).index(skill.maturity):
        raise ValueError(f"cannot advance {skill.maturity.value} -> {t.value}")
    transfer = max(skill.validated_transfer_level,
                   {"T0": 1, "T1": 1, "T2": 2, "T3": 3}.get(t.value, 0))
    return replace(skill, maturity=t, validated_transfer_level=transfer)


def demote(skill: CognitiveSkill, to: "Maturity | str") -> CognitiveSkill:
    """Demote (on regression). Same skill id, lower maturity, status DEMOTED."""
    t = to if isinstance(to, Maturity) else Maturity(to)
    if list(Maturity).index(t) >= list(Maturity).index(skill.maturity):
        raise ValueError(f"demote must move down: {skill.maturity.value} -> {t.value}")
    return replace(skill, maturity=t, status=SkillStatus.DEMOTED)


def retire(skill: CognitiveSkill) -> CognitiveSkill:
    return replace(skill, status=SkillStatus.RETIRED)


def on_regression(skill: CognitiveSkill, failing_config: str | None = None) -> str:
    """§10 + §11 decision on regression: FORK (guarded child) when the failure
    is config-specific, REPAIR when it is not. Never silently rewrites."""
    return "FORK" if failing_config else "REPAIR"


# --- fork instead of corruption (section 11) ---------------------------------
def fork_skill(skill: CognitiveSkill, guard: Mapping[str, Any]) -> CognitiveSkill:
    """Create a guarded child (v3-B): same competence, new id, version+1,
    maturity restarts at CANDIDATE, activation gains the guard condition."""
    from lola_knowledge_compiler import CandidateSkill as _C
    # rebuild from the same §9 content (the child inherits the parent's
    # competence; only the guard and lifecycle state change)
    child = compile_cognitive_skill(
        _C(domain=skill.domain, status="COMPILED",
           episode_ids=skill.provenance[:10], success_episode_ids=skill.provenance[:10],
           exception_records=(), causal_topology=(),
           conditions=skill.activation_conditions,
           diagnosis=skill.diagnosis, recovery_action=skill.recovery[0] if skill.recovery else "",
           steps=(), independent_origins=0),
        guard=guard, version=skill.version + 1,
        maturity=Maturity.CANDIDATE,
        parent=skill.skill_id,
        skill_id=f"{skill.skill_id}_fork_{_guard_label(guard)}")
    # keep the fork lineage explicit in provenance too
    return replace(child, provenance=child.provenance + (f"fork_of:{skill.skill_id}",),
                   validated_transfer_level=0)


# --- skill networks (section 12) ---------------------------------------------
@dataclass(frozen=True)
class CognitiveSkillNetwork:
    """A root skill composed of independently reusable subskills — the
    anti-'diagnose_everything' structure (section 12)."""
    root: CognitiveSkill
    subskills: tuple[CognitiveSkill, ...] = ()

    def names(self) -> list[str]:
        return [self.root.name] + [s.name for s in self.subskills if s.skill_id != self.root.skill_id]

    def to_dict(self) -> dict:
        return {"root": self.root.to_dict(),
                "subskills": [s.to_dict() for s in self.subskills]}


# --- §35 -> P12 cognitive bytecode -------------------------------------------
def to_bytecode(skill: CognitiveSkill) -> BytecodeProgram:
    """Compile the skill's operator plan to the P12 `LBCO` bytecode program.

    Activation conditions -> CHECK ops; diagnosis -> DIAGNOSE; recovery ->
    RECOVER; terminal HALT. This is section 35's 'can later compile to
    cognitive bytecode', using the P12 VM format (no re-invention).
    """
    steps = []
    for k, v in skill.activation_conditions:
        steps.append({"kind": "check", "key": k, "expected": v})
    if skill.diagnosis:
        steps.append({"kind": "diagnose", "value": skill.diagnosis})
    for action in skill.recovery:
        steps.append({"kind": "recover", "value": action})
    if not steps:
        steps.append({"kind": "diagnose", "value": skill.diagnosis or "none"})
    return compile_skill_bytecode(steps)


# --- smoke battery -----------------------------------------------------------
def run_cognitive_skill_smoke() -> dict:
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

    sk = compile_cognitive_skill(_power_candidate())

    # §9 field set + invariants
    s1 = (sk.version == 1 and sk.maturity is Maturity.CANDIDATE
          and sk.status is SkillStatus.ACTIVE
          and ("breaker_state", "tripped") in sk.activation_conditions
          and "breaker_state" in sk.required_inputs
          and "reset_breaker" in sk.recovery
          and any("e" in p for p in sk.provenance))

    # §35 program shape
    ops = [op for op, _ in sk.program]
    s2 = all(x in ops for x in ("PRECONDITION", "STEP", "STOP", "FAIL"))

    # execution: solved
    r = run_cognitive_skill(sk, {"power_loss": True, "breaker_state": "tripped",
                                 "load_present": True})
    s3 = bool(r.outcome == "STOP" and r.solved and r.cause and "reset_breaker" in str(r.action) \
        and r.operators_executed and r.evidence)

    # execution: insufficient evidence -> FAIL (honest)
    r2 = run_cognitive_skill(sk, {"power_loss": True, "load_present": True})
    s4 = r2.outcome == "FAIL" and not r2.solved and r2.cause is None

    # execution: activation not met -> declined
    r3 = run_cognitive_skill(sk, {"power_loss": True, "breaker_state": "ok",
                                  "load_present": True})
    s5 = r3.outcome == "ACTIVATION_NOT_MET" and not r3.solved

    # §10 ladder + advance + immutability
    ladder = [m.value for m in Maturity]
    s6 = (all(x in ladder for x in ("CANDIDATE", "OBSERVED", "REPEATED",
                                    "GENERALIZED", "T0", "T1", "T2", "T3", "MATURE"))
          and advance_maturity(sk, "OBSERVED").maturity is Maturity.OBSERVED
          and sk.maturity is Maturity.CANDIDATE)

    # §11 fork instead of corruption
    child = fork_skill(sk, {"config": "B"})
    s7 = (child.version == 2 and child.maturity is Maturity.CANDIDATE
          and ("config", "B") in child.activation_conditions
          and on_regression(sk, "B") == "FORK"
          and on_regression(sk) == "REPAIR"
          and any("fork_of" in p for p in child.provenance))
    # the fork does NOT fire without its guard, the parent still fires
    child_run = run_cognitive_skill(child, {"power_loss": True, "breaker_state": "tripped",
                                            "load_present": True})
    s7b = child_run.outcome == "ACTIVATION_NOT_MET" and r.solved

    # §10 demote
    mature = sk
    for rung in ("OBSERVED", "REPEATED", "GENERALIZED", "T0", "T1", "T2", "T3", "MATURE"):
        mature = advance_maturity(mature, rung)
    d = demote(mature, "T2")
    s8 = (mature.maturity is Maturity.MATURE and d.maturity is Maturity.T2
          and d.status is SkillStatus.DEMOTED and d.skill_id == mature.skill_id)

    # §35 -> P12 bytecode
    prog = to_bytecode(sk)
    s9 = (prog.to_bytes()[:4] == b"LBCO"
          and any("reset_breaker" in instr for instr in prog.program)
          and to_bytecode(sk) == prog)

    # §12 network (names() dedupes the root from its subskills)
    net = CognitiveSkillNetwork(sk, subskills=(sk,))
    s10 = net.root.skill_id == sk.skill_id and net.names() == [sk.name]

    # determinism
    s11 = compile_cognitive_skill(_power_candidate()) == sk

    passed = all([s1, s2, s3, s4, s5, s6, s7, s7b, s8, s9, s10, s11])
    return {
        "passed": passed,
        "mode": "P14-COGNITIVE-SKILL-COMPILER",
        "scenarios": {
            "s9_skill_object_field_set": s1,
            "s35_step_program": s2,
            "execution_stop_when_solved": s3,
            "execution_fail_when_insufficient_evidence": s4,
            "activation_not_met_declined": s5,
            "lifecycle_ladder_and_advance": s6,
            "fork_instead_of_corruption": s7,
            "fork_guard_blocks_activation": s7b,
            "demote_on_regression": s8,
            "bytecode_compiles_to_p12": s9,
            "skill_network_composition": s10,
            "deterministic": s11,
        },
        "maturity": sk.maturity.value,
        "status": sk.status.value,
        "neural_calls": 0,
        "network_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_cognitive_skill_smoke(), indent=2, sort_keys=True))

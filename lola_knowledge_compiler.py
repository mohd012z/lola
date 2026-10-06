"""P10 — Knowledge Compiler: compile COMPETENCE, not text (section 34).

Pipeline (section 20):
    episodes -> common structure -> exceptions -> candidate skill
             -> transfer -> regression

The compiler inspects episodic experience (success + failure) and extracts a
deterministic, inspectable **CandidateSkill**:
  * **causal topology** — the ordered observation chain (discriminators first,
    context after); NOT a text summary;
  * **exceptions** — the failure episodes and exactly what deviated;
  * **decision points / discriminating tests** — the key=value conditions that
    separate success from failure;
  * **failure recovery** — the action that worked;
  * **steps** — an executable, inspectable procedure (check -> diagnose ->
    recover).

A CandidateSkill can be RUN on a scenario (conditions must hold) and TRANSFER
to an unseen domain via an explicit observation-name mapping. A regression
gate re-runs the skill on its origin episodes: success episodes must be
handled, failure episodes must NOT falsely trigger the recovery.

Deterministic, stdlib-only, zero model calls. Reuses
`lola_experience_compiler.compile_experience` for dedup + independent-origin
provenance (the preprocessing layer P0 already ships).
"""
from __future__ import annotations
from dataclasses import dataclass, field
from typing import Any, Mapping
from lola_experience_compiler import compile_experience

_SUCCESS = frozenset({"SUCCESS"})
_FAILURE = frozenset({"FAILED", "FALSIFIED"})


# --- compiled artifacts ----------------------------------------------------
@dataclass(frozen=True)
class TopologyLink:
    key: str
    expected: Any
    role: str  # 'discriminator' | 'context'

    def to_dict(self) -> dict:
        return {"key": self.key, "expected": self.expected, "role": self.role}


@dataclass(frozen=True)
class ExceptionRecord:
    episode_id: str
    deviations: Mapping  # key -> value that differed from the success constant

    def to_dict(self) -> dict:
        return {"episode_id": self.episode_id, "deviations": dict(self.deviations)}


@dataclass(frozen=True)
class SkillStep:
    kind: str      # 'check' | 'diagnose' | 'recover'
    key: str = ""
    expected: Any = None
    value: Any = None

    def to_dict(self) -> dict:
        d = {"kind": self.kind}
        if self.kind == "check":
            d["key"] = self.key
            d["expected"] = self.expected
        else:
            d["value"] = self.value
        return d


@dataclass(frozen=True)
class CandidateSkill:
    domain: str
    status: str                      # COMPILED | INCOMPLETE
    episode_ids: tuple[str, ...]
    success_episode_ids: tuple[str, ...]
    exception_records: tuple[ExceptionRecord, ...]
    causal_topology: tuple[TopologyLink, ...]
    conditions: tuple[tuple[str, Any], ...]   # discriminating key=value
    diagnosis: str
    recovery_action: str
    steps: tuple[SkillStep, ...]
    independent_origins: int = 0

    def to_dict(self) -> dict:
        return {
            "domain": self.domain,
            "status": self.status,
            "episode_ids": self.episode_ids,
            "success_episode_ids": self.success_episode_ids,
            "exceptions": [e.to_dict() for e in self.exception_records],
            "causal_topology": [t.to_dict() for t in self.causal_topology],
            "conditions": [list(c) for c in self.conditions],
            "diagnosis": self.diagnosis,
            "recovery_action": self.recovery_action,
            "steps": [s.to_dict() for s in self.steps],
            "independent_origins": self.independent_origins,
        }


# --- run results -----------------------------------------------------------
@dataclass(frozen=True)
class SkillRunResult:
    success: bool
    diagnosis: str | None
    action: str | None
    reason: str                      # 'applied' | 'condition_not_met' | 'unobserved' | 'incomplete'
    mapped_from: str | None = None   # source domain when transferred
    checks: tuple[tuple[str, Any, Any, bool], ...] = ()  # (key, expected, seen, ok)

    def __bool__(self) -> bool:
        return self.success


@dataclass(frozen=True)
class RegressionReport:
    status: str                  # NO_REGRESSION | REGRESSION
    regressions: tuple[tuple[str, str], ...]  # (episode_id, reason)
    success_checked: int
    failure_checked: int

    def __bool__(self) -> bool:
        return self.status == "NO_REGRESSION"


# --- compile ---------------------------------------------------------------
def _obs(e: Mapping) -> dict:
    return dict(e.get("observations") or {})


def compile_knowledge(episodes, *, domain: str) -> CandidateSkill:
    """episodes -> common structure -> exceptions -> candidate skill."""
    incoming = [dict(e) for e in episodes]
    dedup = compile_experience(incoming)   # deterministic dedup + provenance
    ordered = list(incoming)
    seen = set()
    for e in ordered:
        eid = str(e.get("episode_id", ""))
        if eid in seen:
            continue
        seen.add(eid)

    def _outcome(e):
        return str(e.get("outcome", ""))

    successes = [e for e in ordered if _outcome(e) in _SUCCESS]
    failures = [e for e in ordered if _outcome(e) in _FAILURE]
    if len({str(e.get("episode_id", "")) for e in successes + failures}) != len(ordered):
        # episodes with unclassified outcome are simply ignored (honest)
        pass

    success_ids = tuple(sorted(str(e.get("episode_id", "")) for e in successes))
    fail_ids = tuple(sorted(str(e.get("episode_id", "")) for e in failures))

    if len(successes) < 2:
        # not enough independent success to compile a skill — fail closed
        return CandidateSkill(
            domain=domain, status="INCOMPLETE",
            episode_ids=tuple(sorted(str(e.get("episode_id", "")) for e in ordered)),
            success_episode_ids=success_ids,
            exception_records=(), causal_topology=(), conditions=(),
            diagnosis="", recovery_action="", steps=(),
            independent_origins=dedup.effective_independent_origins)

    # common structure: the observation keys constant across ALL successes
    common: dict[str, Any] = {}
    ok = True
    for key in sorted({k for e in successes for k in _obs(e)}):
        vals = {_obs(e).get(key) for e in successes if key in _obs(e)}
        present_in_all = all(key in _obs(e) for e in successes)
        if present_in_all and len(vals) == 1:
            common[key] = next(iter(vals))
        else:
            ok = False  # non-constant -> not part of the common structure
    if not ok and not common:
        common = {}

    # discriminating tests: success-constant keys that DEVIATE in a failure
    conditions: list[tuple[str, Any]] = []
    for key, val in common.items():
        for f in failures:
            fo = _obs(f)
            if key in fo and fo[key] != val:
                conditions.append((key, val))
                break
    conditions.sort(key=lambda kv: str(kv[0]))

    # causal topology: discriminators first (the causes to check), then context
    context_keys = [k for k in sorted(common) if k not in {c[0] for c in conditions}]
    topology = (
        tuple(TopologyLink(k, v, "discriminator") for k, v in conditions)
        + tuple(TopologyLink(k, common[k], "context") for k in context_keys)
    )

    # exceptions: exactly what deviated in each failure
    exceptions: list[ExceptionRecord] = []
    for f in failures:
        fo = _obs(f)
        devs = {k: fo[k] for k in sorted(common) if k in fo and fo[k] != common[k]}
        if devs:
            exceptions.append(ExceptionRecord(str(f.get("episode_id", "")), devs))
    exceptions.sort(key=lambda e: e.episode_id)

    # failure recovery: the action that worked in successes (must be unanimous)
    actions = {str(e.get("action", "")) for e in successes}
    if len(actions) != 1:
        return CandidateSkill(
            domain=domain, status="INCOMPLETE",
            episode_ids=tuple(sorted(str(e.get("episode_id", "")) for e in ordered)),
            success_episode_ids=success_ids,
            exception_records=tuple(exceptions), causal_topology=topology,
            conditions=tuple(conditions), diagnosis="", recovery_action="",
            steps=(), independent_origins=dedup.effective_independent_origins)
    recovery = next(iter(actions))
    if not recovery:
        return CandidateSkill(
            domain=domain, status="INCOMPLETE",
            episode_ids=tuple(sorted(str(e.get("episode_id", "")) for e in ordered)),
            success_episode_ids=success_ids,
            exception_records=tuple(exceptions), causal_topology=topology,
            conditions=tuple(conditions), diagnosis="", recovery_action="",
            steps=(), independent_origins=dedup.effective_independent_origins)

    diagnosis = f"{domain}: " + "; ".join(f"{k}={v}" for k, v in conditions) \
        if conditions else f"{domain}: pattern confirmed"

    steps: list[SkillStep] = [SkillStep("check", key=k, expected=v) for k, v in conditions]
    steps.append(SkillStep("diagnose", value=diagnosis))
    steps.append(SkillStep("recover", value=recovery))

    return CandidateSkill(
        domain=domain, status="COMPILED",
        episode_ids=tuple(sorted(str(e.get("episode_id", "")) for e in ordered)),
        success_episode_ids=success_ids,
        exception_records=tuple(exceptions), causal_topology=topology,
        conditions=tuple(conditions), diagnosis=diagnosis,
        recovery_action=recovery, steps=tuple(steps),
        independent_origins=dedup.effective_independent_origins)


# --- run / transfer / regression -------------------------------------------
def _evaluate(skill: CandidateSkill, observations: Mapping) -> SkillRunResult:
    if skill.status != "COMPILED":
        return SkillRunResult(False, None, None, "incomplete")
    checks = []
    for key, expected in skill.conditions:
        if key not in observations:
            checks.append((key, expected, None, False))
            return SkillRunResult(False, None, None, "unobserved",
                                  checks=tuple(checks))
        checks.append((key, expected, observations[key], observations[key] == expected))
    if not all(ok for *_, ok in checks):
        return SkillRunResult(False, None, None, "condition_not_met",
                              checks=tuple(checks))
    return SkillRunResult(True, skill.diagnosis, skill.recovery_action,
                          "applied", checks=tuple(checks))


def run_skill(skill: CandidateSkill, scenario: Mapping) -> SkillRunResult:
    """Run the skill on a scenario: {'domain': ..., 'observations': {...}}."""
    domain = str(scenario.get("domain", skill.domain))
    if domain != skill.domain:
        return SkillRunResult(False, None, None, "domain_mismatch")
    return _evaluate(skill, dict(scenario.get("observations") or {}))


def _rename(skill: CandidateSkill, name_map: Mapping[str, str]) -> CandidateSkill:
    if not name_map:
        return skill
    cond = tuple((name_map.get(k, k), v) for k, v in skill.conditions)
    topo = tuple(TopologyLink(name_map.get(t.key, t.key), t.expected, t.role)
                 for t in skill.causal_topology)
    steps = tuple(SkillStep(s.kind, key=name_map.get(s.key, s.key),
                            expected=s.expected, value=s.value) for s in skill.steps)
    diag = skill.diagnosis
    for old, new in sorted(name_map.items()):
        diag = diag.replace(f"{old}=", f"{new}=")
    return CandidateSkill(skill.domain, skill.status, skill.episode_ids,
                          skill.success_episode_ids, skill.exception_records,
                          topo, cond, diag, skill.recovery_action, steps,
                          skill.independent_origins)


def transfer_skill(skill: CandidateSkill, name_map: Mapping[str, str],
                   scenario: Mapping) -> SkillRunResult:
    """Transfer to an UNSEEN domain via an explicit observation-name mapping.

    The mapping is data, not magic: every renamed observation must exist in
    the target scenario to be evaluated (missing -> 'unobserved').
    """
    mapped = _rename(skill, dict(name_map))
    res = _evaluate(mapped, dict(scenario.get("observations") or {}))
    if res.success:
        return SkillRunResult(True, res.diagnosis, res.action, "transferred",
                              mapped_from=skill.domain, checks=res.checks)
    return SkillRunResult(False, res.diagnosis, res.action, res.reason,
                          mapped_from=skill.domain, checks=res.checks)


def run_regression(skill: CandidateSkill, episodes) -> RegressionReport:
    """Re-run the skill on its origin episodes.

    * SUCCESS episodes must be handled (skill succeeds).
    * FAILURE episodes must NOT falsely trigger the recovery — either the
      skill correctly declines (condition not met / unobserved) or, if the
      failure episode does satisfy the conditions, it is recorded as a
      regression candidate for human review (the skill cannot tell).
    """
    regressions: list[tuple[str, str]] = []
    s_count = f_count = 0
    for e in episodes:
        obs = _obs(e)
        eid = str(e.get("episode_id", ""))
        res = _evaluate(skill, obs)
        if str(e.get("outcome", "")) in _SUCCESS:
            s_count += 1
            if not res.success:
                regressions.append((eid, f"success episode not handled: {res.reason}"))
        elif str(e.get("outcome", "")) in _FAILURE:
            f_count += 1
            if res.success:
                regressions.append((eid, "failure episode falsely triggers recovery"))
    status = "NO_REGRESSION" if not regressions else "REGRESSION"
    return RegressionReport(status, tuple(sorted(regressions)), s_count, f_count)


# --- smoke battery -----------------------------------------------------------
def _power_episodes():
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


def run_knowledge_compiler_smoke() -> dict:
    eps = _power_episodes()
    skill = compile_knowledge(eps, domain="power")

    s1 = (skill.status == "COMPILED"
          and any(t.role == "discriminator" for t in skill.causal_topology)
          and len(skill.steps) >= 3
          and skill.recovery_action == "reseat_breaker")

    # incomplete: <2 successes fail closed
    s2 = compile_knowledge(eps[:1] + eps[3:], domain="power").status == "INCOMPLETE"

    # run on an original-domain scenario (motor unobserved, breaker confirmed)
    scenario = {"domain": "power",
                "observations": {"power_loss": True, "breaker_state": "tripped",
                                 "motor_powered": "UNKNOWN"}}
    r = run_skill(skill, scenario)
    s3 = r.success is True and r.diagnosis and r.action == "reseat_breaker"

    # condition not met -> declines (no false recovery)
    r2 = run_skill(skill, {"domain": "power",
                           "observations": {"power_loss": True, "breaker_state": "ok"}})
    s4 = r2.success is False and r2.reason == "condition_not_met"

    # transfer to an unseen domain via explicit mapping
    mapped = {"breaker_state": "valve_state", "power_loss": "water_low"}
    t = transfer_skill(skill, mapped, {"observations": {"water_low": True,
                                                        "valve_state": "tripped"}})
    s5 = t.success is True and t.mapped_from == "power"

    # regression: clean on origin episodes
    reg = run_regression(skill, eps)
    s6 = reg.status == "NO_REGRESSION" and reg.regressions == ()

    # regression: a success episode the skill can't handle -> REGRESSION
    broken = [dict(e) for e in eps]
    broken[0]["observations"] = {"power_loss": True, "breaker_state": "weird"}
    reg2 = run_regression(skill, broken)
    s7 = reg2.status == "REGRESSION" and len(reg2.regressions) == 1

    # determinism: identical compile across calls
    s8 = compile_knowledge(eps, domain="power") == skill

    passed = all([s1, s2, s3, s4, s5, s6, s7, s8])
    return {
        "passed": passed,
        "mode": "P10-KNOWLEDGE-COMPILER",
        "scenarios": {
            "compiles_competence_not_text": s1,
            "incomplete_fails_closed": s2,
            "runs_on_scenario": s3,
            "declines_when_condition_not_met": s4,
            "transfers_to_unseen_domain": s5,
            "regression_clean": s6,
            "regression_detected": s7,
            "deterministic": s8,
        },
        "conditions": [list(c) for c in skill.conditions],
        "topology_roles": [t.role for t in skill.causal_topology],
        "independent_origins": skill.independent_origins,
        "neural_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_knowledge_compiler_smoke(), indent=2, sort_keys=True))

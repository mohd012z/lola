"""P3 adjacent recommendation engine.

Recommendations are intentionally different from follow-ups:
- follow-up = continue the current reasoning/task branch;
- recommendation = surface a distinct adjacent dependency/risk/opportunity.

This module is deterministic, bounded, thresholded, and task/evidence grounded.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable, Sequence

from lola_conversation_state import ConversationState, TaskStage
from lola_followup_engine import FollowUpAction
from lola_runtime_loop import LoopReport


@dataclass(frozen=True)
class RecommendationCandidate:
    candidate_id: str
    label: str
    subject: str
    intent: str
    kind: str  # RISK | DEPENDENCY | OPPORTUNITY
    task_relevance: int = 0
    information_gain: int = 0
    risk_reduction: int = 0
    dependency_importance: int = 0
    unresolved_priority: int = 0
    intent_alignment: int = 0
    redundancy: int = 0
    distraction_cost: int = 0
    context_switch_cost: int = 0
    evidence_ids: tuple[str, ...] = ()

    @property
    def score(self) -> int:
        return (
            self.task_relevance
            + self.information_gain
            + self.risk_reduction
            + self.dependency_importance
            + self.unresolved_priority
            + self.intent_alignment
            - self.redundancy
            - self.distraction_cost
            - self.context_switch_cost
        )


@dataclass(frozen=True)
class Recommendation:
    recommendation_id: str
    label: str
    subject: str
    intent: str
    kind: str
    score: int
    reason: str
    evidence_ids: tuple[str, ...]

    def as_dict(self) -> dict:
        return {
            "id": self.recommendation_id,
            "label": self.label,
            "subject": self.subject,
            "intent": self.intent,
            "kind": self.kind,
            "score": self.score,
            "reason": self.reason,
            "evidence_ids": list(self.evidence_ids),
        }


def _norm(value: str) -> str:
    return " ".join(str(value).casefold().split())


def _duplicates_followup(candidate: RecommendationCandidate, followups: Sequence[FollowUpAction]) -> bool:
    cs = _norm(candidate.subject)
    ci = _norm(candidate.intent)
    for action in followups:
        if _norm(action.subject) == cs and _norm(action.intent) == ci:
            return True
        if _norm(action.label) == _norm(candidate.label):
            return True
    return False


def recommend(
    state: ConversationState,
    report: LoopReport,
    candidates: Iterable[RecommendationCandidate],
    *,
    followups: Sequence[FollowUpAction] = (),
    threshold: int = 6,
    max_recommendations: int = 3,
) -> tuple[Recommendation, ...]:
    """Rank distinct adjacent candidates and return only useful recommendations."""
    if max_recommendations < 1:
        raise ValueError("max_recommendations must be positive")

    active = _norm(state.active_task or state.focus or state.current_goal or report.question)
    out: list[Recommendation] = []
    seen: set[tuple[str, str]] = set()

    for c in candidates:
        if not c.subject.strip() or not c.label.strip():
            continue
        # A recommendation must be adjacent, not simply the active task repeated.
        if active and _norm(c.subject) == active:
            continue
        if _duplicates_followup(c, followups):
            continue
        key = (_norm(c.intent), _norm(c.subject))
        if key in seen:
            continue
        score = c.score
        if score < threshold:
            continue
        seen.add(key)

        reason_bits = [f"{c.kind.lower()} score {score}"]
        if c.risk_reduction:
            reason_bits.append(f"risk reduction {c.risk_reduction}")
        if c.dependency_importance:
            reason_bits.append(f"dependency {c.dependency_importance}")
        if c.information_gain:
            reason_bits.append(f"information gain {c.information_gain}")

        out.append(
            Recommendation(
                recommendation_id=c.candidate_id,
                label=c.label,
                subject=c.subject,
                intent=c.intent,
                kind=c.kind,
                score=score,
                reason="; ".join(reason_bits),
                evidence_ids=tuple(str(x) for x in c.evidence_ids),
            )
        )

    # Stable deterministic ordering. Higher score first, then id.
    out.sort(key=lambda x: (-x.score, x.recommendation_id))
    return tuple(out[:max_recommendations])


def derive_runtime_candidates(
    state: ConversationState,
    report: LoopReport,
) -> tuple[RecommendationCandidate, ...]:
    """Derive only defensible adjacent checks from runtime state."""
    candidates: list[RecommendationCandidate] = []

    # External sources imply a provenance/cross-check dependency.
    if report.external_sources_used:
        candidates.append(
            RecommendationCandidate(
                candidate_id="crosscheck-external",
                label="Cross-check external evidence",
                subject="external evidence provenance",
                intent="VALIDATE",
                kind="RISK",
                task_relevance=2,
                information_gain=2,
                risk_reduction=3,
                dependency_importance=2,
                evidence_ids=tuple(report.evidence_ids),
            )
        )

    # A completed/validated task can expose regression as an adjacent risk.
    if state.stage in {TaskStage.VALIDATE, TaskStage.COMPLETE}:
        candidates.append(
            RecommendationCandidate(
                candidate_id="regression-check",
                label="Check adjacent regressions",
                subject="regression impact",
                intent="TEST",
                kind="RISK",
                task_relevance=2,
                information_gain=1,
                risk_reduction=3,
                dependency_importance=1,
                intent_alignment=1,
                evidence_ids=tuple(report.evidence_ids),
            )
        )

    # Quarantine means provenance is an adjacent governance risk, not another
    # recommendation to repeat the same falsification follow-up.
    if report.quarantined:
        candidates.append(
            RecommendationCandidate(
                candidate_id="provenance-audit",
                label="Audit source provenance",
                subject="source provenance",
                intent="AUDIT",
                kind="DEPENDENCY",
                task_relevance=2,
                information_gain=2,
                risk_reduction=3,
                dependency_importance=3,
                evidence_ids=tuple(report.evidence_ids),
            )
        )

    return tuple(candidates)


def run_recommendation_smoke() -> dict:
    from lola_followup_engine import generate_followups
    from lola_runtime_loop import run_loop

    state = ConversationState(
        project="lola",
        active_task="answer refinery",
        stage=TaskStage.VALIDATE,
    )
    report = run_loop("implement answer refinery")
    followups = generate_followups(state, report)
    candidates = derive_runtime_candidates(state, report) + (
        RecommendationCandidate(
            candidate_id="ui-contract",
            label="Verify UI action contract",
            subject="chat UI action contract",
            intent="VALIDATE",
            kind="DEPENDENCY",
            task_relevance=2,
            information_gain=2,
            risk_reduction=2,
            dependency_importance=3,
        ),
        RecommendationCandidate(
            candidate_id="noise",
            label="Unrelated idea",
            subject="weather widget",
            intent="EXPLORE",
            kind="OPPORTUNITY",
            task_relevance=0,
            information_gain=1,
            distraction_cost=3,
            context_switch_cost=3,
        ),
    )
    recs = recommend(state, report, candidates, followups=followups)
    checks = {
        "bounded": len(recs) <= 3,
        "thresholded": all(r.score >= 6 for r in recs),
        "adjacent_not_active": all(_norm(r.subject) != _norm(state.active_task) for r in recs),
        "noise_rejected": all(r.recommendation_id != "noise" for r in recs),
        "useful_dependency_kept": any(r.recommendation_id == "ui-contract" for r in recs),
        "regression_derived": any(r.recommendation_id == "regression-check" for r in recs),
    }
    return {"passed": all(checks.values()), "checks": checks, "check_count": len(checks)}


if __name__ == "__main__":
    import json
    print(json.dumps(run_recommendation_smoke(), indent=2, sort_keys=True))

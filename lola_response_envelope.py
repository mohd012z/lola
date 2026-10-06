"""P4 progressive response envelope / chat UI contract.

One canonical, serializable payload for the chat surface. Normal view stays compact;
evidence and safe operational diagnostics are progressively disclosed. No hidden
chain-of-thought is exposed.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Mapping, Sequence

from lola_answer_refinery import RefinedAnswer, refine_answer
from lola_conversation_runtime import ConversationRuntimeResult
from lola_conversation_state import ConversationState
from lola_followup_engine import FollowUpAction, generate_followups
from lola_presentation import render_flow
from lola_recommendation_engine import (
    Recommendation,
    RecommendationCandidate,
    derive_runtime_candidates,
    recommend,
)


@dataclass(frozen=True)
class TaskBreadcrumb:
    project: str
    focus: str
    task: str
    stage: str

    def as_dict(self) -> dict:
        return {
            "project": self.project,
            "focus": self.focus,
            "task": self.task,
            "stage": self.stage,
        }


@dataclass(frozen=True)
class EvidencePanel:
    state: str
    evidence_ids: tuple[str, ...]
    needs_recheck: bool
    quarantined: bool
    violations: tuple[str, ...]

    def as_dict(self) -> dict:
        return {
            "state": self.state,
            "evidence_ids": list(self.evidence_ids),
            "needs_recheck": self.needs_recheck,
            "quarantined": self.quarantined,
            "violations": list(self.violations),
        }


@dataclass(frozen=True)
class ProgressiveResponse:
    schema_version: str
    breadcrumb: TaskBreadcrumb
    answer: RefinedAnswer
    evidence: EvidencePanel
    followups: tuple[FollowUpAction, ...]
    recommendations: tuple[Recommendation, ...]
    safe_flow: str
    diagnostics_collapsed: bool = True

    def as_dict(self) -> dict:
        return {
            "schema_version": self.schema_version,
            "surface": {
                "breadcrumb": self.breadcrumb.as_dict(),
                "answer": self.answer.as_dict(),
                "followups": [x.as_dict() for x in self.followups],
                "recommendations": [x.as_dict() for x in self.recommendations],
            },
            "disclosure": {
                "evidence": self.evidence.as_dict(),
                "safe_flow": self.safe_flow,
                "diagnostics_collapsed": self.diagnostics_collapsed,
            },
        }


def build_response(
    runtime: ConversationRuntimeResult,
    state: ConversationState,
    *,
    answer_content: Mapping[str, str] | None = None,
    unknowns: Sequence[str] = (),
    style: str = "AUTO",
    recommendation_candidates: Sequence[RecommendationCandidate] = (),
    max_followups: int = 4,
    max_recommendations: int = 3,
) -> ProgressiveResponse:
    report = runtime.report
    answer = refine_answer(
        report,
        content=answer_content,
        unknowns=unknowns,
        style=style,
    )
    followups = generate_followups(state, report, max_actions=max_followups)

    derived = derive_runtime_candidates(state, report)
    recommendations = recommend(
        state,
        report,
        tuple(derived) + tuple(recommendation_candidates),
        followups=followups,
        max_recommendations=max_recommendations,
    )

    context = runtime.context
    breadcrumb = TaskBreadcrumb(
        project=context.project or state.project,
        focus=context.focus or state.focus,
        task=state.active_task or context.request.subject or report.question,
        stage=state.stage.value,
    )
    evidence = EvidencePanel(
        state=report.confidence,
        evidence_ids=tuple(str(x) for x in report.evidence_ids),
        needs_recheck=report.needs_recheck,
        quarantined=report.quarantined,
        violations=tuple(str(x) for x in report.violations),
    )
    safe_flow = render_flow(
        report.trace,
        task_id=(state.active_task or "conversation"),
        external_ai_used=report.external_sources_used > 0,
        evidence_count=len(report.evidence_ids),
        current_uncertainty=report.confidence,
    )
    return ProgressiveResponse(
        schema_version="lola.response.v1",
        breadcrumb=breadcrumb,
        answer=answer,
        evidence=evidence,
        followups=followups,
        recommendations=recommendations,
        safe_flow=safe_flow,
        diagnostics_collapsed=True,
    )


def run_response_envelope_smoke() -> dict:
    from lola_conversation_runtime import run_conversation
    from lola_conversation_state import TaskStage

    state = ConversationState(
        project="lola",
        focus="chat engine",
        current_goal="build coherent conversation output",
        active_task="progressive response envelope",
        stage=TaskStage.IMPLEMENT,
        unresolved=("chat UI rendering",),
    )
    runtime = run_conversation("implement response envelope", state)
    response = build_response(
        runtime,
        state,
        answer_content={"Target": "One canonical progressive chat payload."},
        recommendation_candidates=(
            RecommendationCandidate(
                "ui-contract",
                "Validate renderer contract",
                "chat renderer contract",
                "VALIDATE",
                "DEPENDENCY",
                task_relevance=2,
                information_gain=2,
                risk_reduction=2,
                dependency_importance=3,
            ),
        ),
    )
    packet = response.as_dict()
    checks = {
        "versioned": packet["schema_version"] == "lola.response.v1",
        "breadcrumb": packet["surface"]["breadcrumb"]["task"] == state.active_task,
        "answer_present": bool(packet["surface"]["answer"]["sections"]),
        "followups_present": bool(packet["surface"]["followups"]),
        "recommendation_present": any(
            x["id"] == "ui-contract" for x in packet["surface"]["recommendations"]
        ),
        "evidence_progressive": "evidence" in packet["disclosure"],
        "diagnostics_collapsed": packet["disclosure"]["diagnostics_collapsed"] is True,
        "safe_flow_only": "TASK #" in packet["disclosure"]["safe_flow"],
        "no_chain_of_thought_field": "chain_of_thought" not in str(packet).casefold(),
    }
    return {"passed": all(checks.values()), "checks": checks, "check_count": len(checks)}


if __name__ == "__main__":
    import json
    print(json.dumps(run_response_envelope_smoke(), indent=2, sort_keys=True))

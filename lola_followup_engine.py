"""P2 task-aware follow-up engine.

Follow-ups continue the current task graph. They are deterministic actions derived
from ConversationState + LoopReport + unresolved state, never generic chat filler.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Sequence

from lola_conversation_state import ConversationState, TaskStage
from lola_runtime_loop import LoopReport


@dataclass(frozen=True)
class FollowUpAction:
    action_id: str
    label: str
    intent: str
    subject: str
    target_stage: TaskStage
    priority: int
    reason: str
    evidence_dependency: tuple[str, ...] = ()

    def as_dict(self) -> dict:
        return {
            "id": self.action_id,
            "label": self.label,
            "intent": self.intent,
            "subject": self.subject,
            "target_stage": self.target_stage.value,
            "priority": self.priority,
            "reason": self.reason,
            "evidence_dependency": list(self.evidence_dependency),
        }


def _subject(state: ConversationState, report: LoopReport) -> str:
    return (
        state.active_task.strip()
        or state.focus.strip()
        or state.current_goal.strip()
        or report.question.strip()
    )


def _add(
    out: list[FollowUpAction],
    seen: set[tuple[str, str]],
    *,
    action_id: str,
    label: str,
    intent: str,
    subject: str,
    stage: TaskStage,
    priority: int,
    reason: str,
    evidence: Sequence[str] = (),
) -> None:
    key = (intent, subject.casefold())
    if key in seen:
        return
    seen.add(key)
    out.append(
        FollowUpAction(
            action_id=action_id,
            label=label,
            intent=intent,
            subject=subject,
            target_stage=stage,
            priority=priority,
            reason=reason,
            evidence_dependency=tuple(str(x) for x in evidence),
        )
    )


def generate_followups(
    state: ConversationState,
    report: LoopReport,
    *,
    max_actions: int = 4,
) -> tuple[FollowUpAction, ...]:
    """Return the highest-value continuations for the same active task."""
    if max_actions < 1:
        raise ValueError("max_actions must be positive")
    subject = _subject(state, report)
    if not subject:
        return ()

    out: list[FollowUpAction] = []
    seen: set[tuple[str, str]] = set()

    # Evidence instability outranks normal lifecycle progression.
    if report.confidence in {"UNVERIFIED", "PARTIALLY_SUPPORTED", "CONTRADICTED"}:
        _add(
            out, seen,
            action_id="prove-current",
            label="Verify the finding",
            intent="VERIFY",
            subject=subject,
            stage=TaskStage.VALIDATE,
            priority=0,
            reason=f"evidence state is {report.confidence}",
            evidence=report.evidence_ids,
        )
    if report.needs_recheck:
        _add(
            out, seen,
            action_id="recheck-current",
            label="Recheck the result",
            intent="RECHECK",
            subject=subject,
            stage=TaskStage.VALIDATE,
            priority=0,
            reason="runtime observation requires recheck",
            evidence=report.evidence_ids,
        )
    if report.quarantined or report.violations:
        _add(
            out, seen,
            action_id="challenge-current",
            label="Challenge the evidence",
            intent="FALSIFY",
            subject=subject,
            stage=TaskStage.FALSIFY,
            priority=0,
            reason="quarantine or runtime violation is present",
            evidence=report.evidence_ids,
        )

    # Continue the explicit task lifecycle.
    stage_actions = {
        TaskStage.UNDERSTAND: ("Map the task", "MAP", TaskStage.DESIGN),
        TaskStage.DESIGN: ("Implement the design", "IMPLEMENT", TaskStage.IMPLEMENT),
        TaskStage.IMPLEMENT: ("Run the tests", "TEST", TaskStage.TEST),
        TaskStage.TEST: ("Challenge the result", "FALSIFY", TaskStage.FALSIFY),
        TaskStage.FALSIFY: ("Repair the weakness", "REPAIR", TaskStage.REPAIR),
        TaskStage.REPAIR: ("Validate the repair", "VALIDATE", TaskStage.VALIDATE),
        TaskStage.VALIDATE: ("Complete the task", "COMPLETE", TaskStage.COMPLETE),
    }
    nxt = stage_actions.get(state.stage)
    if nxt:
        _add(
            out, seen,
            action_id=f"stage-{nxt[1].lower()}",
            label=nxt[0],
            intent=nxt[1],
            subject=subject,
            stage=nxt[2],
            priority=1,
            reason=f"next task stage after {state.stage.value}",
            evidence=report.evidence_ids,
        )

    # Answer-type-specific continuation, still bound to the same subject.
    if report.answer_type == "TROUBLESHOOTING":
        _add(
            out, seen,
            action_id="repair-finding",
            label="Apply the fix",
            intent="REPAIR",
            subject=subject,
            stage=TaskStage.REPAIR,
            priority=2,
            reason="troubleshooting answer has a repair path",
            evidence=report.evidence_ids,
        )
    elif report.answer_type == "RESEARCH":
        _add(
            out, seen,
            action_id="compare-evidence",
            label="Compare the evidence",
            intent="COMPARE",
            subject=subject,
            stage=TaskStage.VALIDATE,
            priority=2,
            reason="research answer benefits from evidence comparison",
            evidence=report.evidence_ids,
        )
    elif report.answer_type == "IMPLEMENTATION":
        _add(
            out, seen,
            action_id="test-implementation",
            label="Test the implementation",
            intent="TEST",
            subject=subject,
            stage=TaskStage.TEST,
            priority=2,
            reason="implementation should be tested before completion",
            evidence=report.evidence_ids,
        )

    # Unresolved items are concrete branches, not generic suggestions.
    for idx, item in enumerate(state.unresolved):
        item = str(item).strip()
        if not item:
            continue
        _add(
            out, seen,
            action_id=f"resolve-{idx + 1}",
            label=f"Resolve: {item}",
            intent="RESOLVE",
            subject=item,
            stage=state.stage,
            priority=3,
            reason="explicit unresolved task item",
        )

    out.sort(key=lambda x: (x.priority, x.action_id))
    return tuple(out[:max_actions])


def run_followup_smoke() -> dict:
    from lola_runtime_loop import run_loop

    state = ConversationState(
        project="lola",
        active_task="answer refinery",
        stage=TaskStage.IMPLEMENT,
        unresolved=("progressive chat UI",),
    )
    report = run_loop("implement answer refinery")
    actions = generate_followups(state, report)
    checks = {
        "has_subject": all(a.subject for a in actions),
        "same_task_continuity": any(a.subject == "answer refinery" for a in actions),
        "lifecycle_test": any(a.intent == "TEST" for a in actions),
        "unverified_verify": any(a.intent == "VERIFY" for a in actions),
        "bounded": len(actions) <= 4,
        "machine_readable_stage": all(isinstance(a.target_stage, TaskStage) for a in actions),
        "no_generic_filler": all("anything else" not in a.label.casefold() for a in actions),
    }
    return {"passed": all(checks.values()), "checks": checks, "check_count": len(checks)}


if __name__ == "__main__":
    import json
    print(json.dumps(run_followup_smoke(), indent=2, sort_keys=True))

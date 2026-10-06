"""P0 conversation-state orchestration for LOLA.

Deterministic, model-free layer that resolves terse continuation commands against
explicit task state. It does not replace LOLA memory, evidence, or cognition.
It prepares a compact working context for those systems.

Design rules:
- current request is always preserved verbatim;
- references such as "proceed", "recheck", and "why?" resolve only from explicit
  conversation/task state, never invented model state;
- history is ranked and deduplicated, not blindly replayed;
- superseded records remain auditable but are not active context;
- memory writes are candidates only; verification/promotion stays with LOLA's
  existing governed memory/evidence layers.
"""
from __future__ import annotations

from dataclasses import dataclass, field, replace
from enum import Enum
from typing import Iterable, Mapping, Sequence


class TaskStage(str, Enum):
    UNDERSTAND = "UNDERSTAND"
    DESIGN = "DESIGN"
    IMPLEMENT = "IMPLEMENT"
    TEST = "TEST"
    FALSIFY = "FALSIFY"
    REPAIR = "REPAIR"
    VALIDATE = "VALIDATE"
    COMPLETE = "COMPLETE"


@dataclass(frozen=True)
class ContextItem:
    item_id: str
    text: str
    kind: str = "history"
    priority: int = 2
    verified: bool = False
    superseded: bool = False
    project: str = ""
    task: str = ""

    def __post_init__(self) -> None:
        if not self.item_id:
            raise ValueError("item_id is required")
        if not self.text.strip():
            raise ValueError("text is required")
        if self.priority not in (0, 1, 2, 3):
            raise ValueError("priority must be P0..P3 encoded as 0..3")


@dataclass(frozen=True)
class ConversationState:
    project: str = ""
    focus: str = ""
    current_goal: str = ""
    active_task: str = ""
    stage: TaskStage = TaskStage.UNDERSTAND
    last_answer_claim: str = ""
    last_recommended_action: str = ""
    confirmed_decisions: tuple[str, ...] = ()
    unresolved: tuple[str, ...] = ()
    history: tuple[ContextItem, ...] = ()

    def evolve(self, **changes) -> "ConversationState":
        return replace(self, **changes)


@dataclass(frozen=True)
class ResolvedRequest:
    raw: str
    intent: str
    subject: str
    action: str
    stage: TaskStage


@dataclass(frozen=True)
class WorkingContext:
    request: ResolvedRequest
    project: str
    focus: str
    goal: str
    active_task: str
    decisions: tuple[str, ...]
    unresolved: tuple[str, ...]
    selected: tuple[ContextItem, ...]
    filtered_count: int

    def as_dict(self) -> dict:
        return {
            "request": {
                "raw": self.request.raw,
                "intent": self.request.intent,
                "subject": self.request.subject,
                "action": self.request.action,
                "stage": self.request.stage.value,
            },
            "project": self.project,
            "focus": self.focus,
            "goal": self.goal,
            "active_task": self.active_task,
            "decisions": list(self.decisions),
            "unresolved": list(self.unresolved),
            "selected": [
                {
                    "item_id": x.item_id,
                    "text": x.text,
                    "kind": x.kind,
                    "priority": x.priority,
                    "verified": x.verified,
                }
                for x in self.selected
            ],
            "filtered_count": self.filtered_count,
        }


_SHORT_INTENTS = {
    "proceed": ("CONTINUE", TaskStage.IMPLEMENT),
    "continue": ("CONTINUE", TaskStage.IMPLEMENT),
    "check": ("CHECK", TaskStage.VALIDATE),
    "recheck": ("RECHECK", TaskStage.VALIDATE),
    "verify": ("VERIFY", TaskStage.VALIDATE),
    "validate": ("VALIDATE", TaskStage.VALIDATE),
    "repair": ("REPAIR", TaskStage.REPAIR),
    "test": ("TEST", TaskStage.TEST),
    "falsify": ("FALSIFY", TaskStage.FALSIFY),
    "deep-dive": ("DEEP_DIVE", TaskStage.UNDERSTAND),
    "deep dive": ("DEEP_DIVE", TaskStage.UNDERSTAND),
    "summary": ("SUMMARY", TaskStage.UNDERSTAND),
    "why": ("EXPLAIN", TaskStage.UNDERSTAND),
    "why?": ("EXPLAIN", TaskStage.UNDERSTAND),
}


def resolve_request(raw: str, state: ConversationState) -> ResolvedRequest:
    """Resolve terse conversation commands without guessing missing state."""
    text = " ".join(str(raw).strip().split())
    if not text:
        raise ValueError("request must not be empty")
    low = text.lower().lstrip("/").strip()
    intent, stage = _SHORT_INTENTS.get(low, ("ASK", state.stage))

    if intent == "CONTINUE":
        subject = state.active_task or state.current_goal
        action = state.last_recommended_action
    elif intent in {"CHECK", "RECHECK", "VERIFY", "VALIDATE", "TEST", "FALSIFY", "REPAIR"}:
        subject = state.active_task or state.focus or state.current_goal
        action = state.last_recommended_action or subject
    elif intent == "EXPLAIN":
        subject = state.last_answer_claim or state.active_task or state.focus
        action = "explain"
    elif intent in {"DEEP_DIVE", "SUMMARY"}:
        subject = state.active_task or state.focus or state.current_goal
        action = intent.lower()
    else:
        subject = text
        action = ""

    # No fabricated referent: unresolved terse commands remain explicit.
    if intent != "ASK" and not subject:
        intent = "NEEDS_CONTEXT"
        action = ""

    return ResolvedRequest(text, intent, subject, action, stage)


def _norm(text: str) -> str:
    return " ".join(text.lower().split())


def refine_context(
    items: Iterable[ContextItem],
    state: ConversationState,
    *,
    limit: int = 12,
) -> tuple[tuple[ContextItem, ...], int]:
    """Filter superseded/unrelated/duplicate history and rank deterministic context."""
    if limit < 1:
        raise ValueError("limit must be positive")
    seen: set[str] = set()
    kept: list[ContextItem] = []
    filtered = 0

    for item in items:
        if item.superseded:
            filtered += 1
            continue
        if state.project and item.project and item.project != state.project:
            filtered += 1
            continue
        if state.active_task and item.task and item.task != state.active_task:
            filtered += 1
            continue
        key = _norm(item.text)
        if key in seen:
            filtered += 1
            continue
        seen.add(key)
        kept.append(item)

    # P0 first, then verified, then stable input order via item_id tie-break.
    kept.sort(key=lambda x: (x.priority, not x.verified, x.item_id))
    if len(kept) > limit:
        filtered += len(kept) - limit
        kept = kept[:limit]
    return tuple(kept), filtered


def compile_context(
    raw: str,
    state: ConversationState,
    *,
    extra_items: Sequence[ContextItem] = (),
    limit: int = 12,
) -> WorkingContext:
    """Build the compact packet consumed by LOLA cognition/providers."""
    request = resolve_request(raw, state)
    selected, filtered = refine_context(
        (*state.history, *tuple(extra_items)), state, limit=limit
    )
    return WorkingContext(
        request=request,
        project=state.project,
        focus=state.focus,
        goal=state.current_goal,
        active_task=state.active_task,
        decisions=state.confirmed_decisions,
        unresolved=state.unresolved,
        selected=selected,
        filtered_count=filtered,
    )


@dataclass(frozen=True)
class MemoryCandidate:
    content: str
    scope: str
    kind: str
    source: str
    verified: bool = False
    temporary: bool = False
    sensitive: bool = False


@dataclass(frozen=True)
class MemoryGateDecision:
    save: bool
    reason: str
    scope: str = ""


def memory_write_gate(
    candidate: MemoryCandidate,
    *,
    existing: Sequence[str] = (),
) -> MemoryGateDecision:
    """Conservative pre-gate. It never promotes evidence or claims verification."""
    text = candidate.content.strip()
    if not text:
        return MemoryGateDecision(False, "empty")
    if candidate.sensitive:
        return MemoryGateDecision(False, "sensitive_requires_explicit_policy")
    if candidate.temporary:
        return MemoryGateDecision(False, "temporary")
    if _norm(text) in {_norm(x) for x in existing}:
        return MemoryGateDecision(False, "duplicate")
    if candidate.scope not in {"session", "task", "project", "reusable"}:
        return MemoryGateDecision(False, "invalid_scope")
    if candidate.kind in {"fact", "result", "decision"} and not candidate.verified:
        return MemoryGateDecision(False, "unverified_requires_governed_promotion")
    return MemoryGateDecision(True, "candidate_accepted", candidate.scope)


def run_conversation_state_smoke() -> dict:
    state = ConversationState(
        project="lola",
        focus="chat/memory",
        current_goal="improve conversation",
        active_task="implement conversation orchestrator",
        stage=TaskStage.DESIGN,
        last_answer_claim="ConversationState is the missing coordination layer",
        last_recommended_action="implement P0 state and resolver",
        confirmed_decisions=("local-first", "raw hidden reasoning stays private"),
        unresolved=("runtime integration",),
        history=(
            ContextItem("1", "keep evidence provenance", priority=0, verified=True, project="lola"),
            ContextItem("2", "keep evidence provenance", priority=1, project="lola"),
            ContextItem("3", "obsolete plan", superseded=True, project="lola"),
            ContextItem("4", "other project", project="ceet"),
        ),
    )
    checks = {}
    checks["proceed_resolves_action"] = (
        resolve_request("proceed", state).action == "implement P0 state and resolver"
    )
    checks["why_resolves_claim"] = (
        resolve_request("why?", state).subject
        == "ConversationState is the missing coordination layer"
    )
    packet = compile_context("recheck", state)
    checks["noise_filtered"] = len(packet.selected) == 1 and packet.filtered_count == 3
    checks["verified_preserved"] = packet.selected[0].verified
    checks["memory_rejects_unverified_fact"] = not memory_write_gate(
        MemoryCandidate("x", "project", "fact", "chat", verified=False)
    ).save
    checks["memory_accepts_verified_decision"] = memory_write_gate(
        MemoryCandidate("local-first", "project", "decision", "chat", verified=True)
    ).save
    empty = ConversationState()
    checks["no_invented_referent"] = resolve_request("proceed", empty).intent == "NEEDS_CONTEXT"
    return {
        "passed": all(checks.values()),
        "checks": checks,
        "check_count": len(checks),
        "external_model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_conversation_state_smoke(), indent=2, sort_keys=True))

"""Conversation -> cognitive runtime integration spine.

This adapter keeps conversation state authoritative for reference resolution and
passes the resolved subject (not a terse pronoun/command) into the existing
cognitive runtime. It does not duplicate cognition, evidence, or memory.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Mapping, Sequence

from lola_conversation_state import ConversationState, WorkingContext, compile_context
from lola_runtime_loop import LoopReport, run_loop


@dataclass(frozen=True)
class ConversationRuntimeResult:
    context: WorkingContext
    report: LoopReport

    def as_dict(self) -> dict:
        return {
            "context": self.context.as_dict(),
            "runtime": {
                "question": self.report.question,
                "route": self.report.route,
                "stopped_by": self.report.stopped_by,
                "confidence": self.report.confidence,
                "evidence_ids": list(self.report.evidence_ids),
                "answer_type": self.report.answer_type,
                "planned_sections": list(self.report.planned_sections),
                "needs_recheck": self.report.needs_recheck,
                "quarantined": self.report.quarantined,
                "violations": list(self.report.violations),
                "trace": list(self.report.trace),
            },
        }


def _runtime_question(context: WorkingContext) -> str:
    req = context.request
    if req.intent == "NEEDS_CONTEXT":
        # Keep the unresolved request visible; downstream must not invent a referent.
        return req.raw
    if req.intent == "ASK":
        return req.raw

    # Terse commands need semantic expansion before cognition. Preserve both the
    # user's intent and the explicitly resolved subject/action.
    parts = [req.intent.replace("_", " ").lower()]
    if req.subject:
        parts.append(req.subject)
    if req.action and req.action != req.subject:
        parts.append(req.action)
    return ": ".join((parts[0], " — ".join(parts[1:]))) if len(parts) > 1 else req.raw


def run_conversation(
    raw: str,
    state: ConversationState,
    *,
    verified_state: Mapping[str, str] | None = None,
    inspectable: Sequence[str] = (),
    inventory: Mapping[str, Sequence[str]] | None = None,
    external_hits: Sequence[str] = (),
    prediction: float | None = None,
    observed: float | None = None,
) -> ConversationRuntimeResult:
    """Compile conversation state and execute the existing LOLA cognitive loop."""
    context = compile_context(raw, state)

    # Fail closed for anaphoric/continuation commands with no explicit state.
    if context.request.intent == "NEEDS_CONTEXT":
        report = run_loop(
            context.request.raw,
            verified_state=verified_state,
            inspectable=inspectable,
            inventory={"known": (), "unknown": ("conversation referent",)},
            external_hits=(),
            prediction=prediction,
            observed=observed,
        )
        return ConversationRuntimeResult(context, report)

    question = _runtime_question(context)
    report = run_loop(
        question,
        verified_state=verified_state,
        inspectable=inspectable,
        inventory=inventory,
        external_hits=external_hits,
        prediction=prediction,
        observed=observed,
    )
    return ConversationRuntimeResult(context, report)


def run_conversation_runtime_smoke() -> dict:
    state = ConversationState(
        project="lola",
        focus="conversation runtime",
        current_goal="make chat state drive cognition",
        active_task="integrate conversation state with cognitive runtime",
        last_answer_claim="conversation and cognition are disconnected",
        last_recommended_action="wire the integration spine",
        confirmed_decisions=("do not duplicate cognitive modules",),
        unresolved=("answer refinery",),
    )
    checks = {}

    normal = run_conversation(
        "why does the build fail",
        state,
        verified_state={"why does the build fail": "missing dependency"},
    )
    checks["normal_question_preserved"] = normal.report.question == "why does the build fail"
    checks["normal_question_planned"] = normal.report.answer_type == "TROUBLESHOOTING"

    proceed = run_conversation("proceed", state)
    checks["proceed_resolved"] = proceed.context.request.subject == state.active_task
    checks["proceed_reaches_runtime"] = state.active_task in proceed.report.question
    checks["proceed_action_preserved"] = state.last_recommended_action in proceed.report.question

    recheck = run_conversation("recheck", state)
    checks["recheck_resolved"] = recheck.context.request.subject == state.active_task
    checks["recheck_reaches_runtime"] = recheck.report.question.startswith("recheck:")

    missing = run_conversation("proceed", ConversationState())
    checks["missing_context_fails_closed"] = missing.context.request.intent == "NEEDS_CONTEXT"
    checks["missing_context_no_external"] = missing.report.external_sources_used == 0

    checks["working_context_carried"] = (
        proceed.context.project == "lola"
        and proceed.context.goal == "make chat state drive cognition"
    )

    return {
        "passed": all(checks.values()),
        "checks": checks,
        "check_count": len(checks),
        "external_model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_conversation_runtime_smoke(), indent=2, sort_keys=True))

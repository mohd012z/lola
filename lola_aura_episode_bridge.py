"""Bridge AURA-SEED operational state into LOLA's durable episode evidence.

The bridge is intentionally narrow: meaningful AURA state changes become
trace events. High-frequency progress is not persisted here. Completion only
creates a positive cognitive verification event when evidence identifiers are
present; a completion claim without evidence becomes verification failure.
"""
from __future__ import annotations

from datetime import datetime, timezone
from typing import Iterable

from lola_aura_seed import AuraSeed, ExecutionCapsule, JobState, StateDelta


class AuraEpisodeBridge:
    def __init__(self, aura: AuraSeed) -> None:
        self.aura = aura
        self._events: list[dict[str, object]] = []
        self._job_trace: dict[str, tuple[str, str]] = {}
        self._sequence = 0

    def _event(self, trace_id: str, task_id: str, topic: str, payload: dict[str, object]) -> dict[str, object]:
        self._sequence += 1
        event = {
            "id": f"aura-event-{self._sequence:08d}",
            "timestamp": datetime.now(timezone.utc).isoformat(),
            "trace_id": trace_id,
            "task_id": task_id,
            "topic": topic,
            "payload": payload,
        }
        self._events.append(event)
        return event

    def submit(
        self,
        trace_id: str,
        task_id: str,
        capability: str,
        capsule: ExecutionCapsule,
        *,
        defer_provider_binding: bool = False,
    ):
        job = self.aura.create_job(
            trace_id,
            task_id,
            capability,
            capsule,
            defer_provider_binding=defer_provider_binding,
        )
        self._job_trace[job.job_id] = (trace_id, task_id)
        existing = [e for e in self._events if e["trace_id"] == trace_id and e["task_id"] == task_id and e["topic"] == "aura.job.queued"]
        if existing:
            return job, None
        event = self._event(trace_id, task_id, "aura.job.queued", {
            "job_id": job.job_id,
            "capability": capability,
            "provider_id": job.provider_id,
            "goal": capsule.goal,
        })
        return job, event

    def transition(
        self,
        job_id: str,
        new_state: JobState,
        *,
        evidence_ids: Iterable[str] = (),
        reason: str = "",
    ) -> StateDelta | None:
        trace_id, task_id = self._job_trace[job_id]
        delta = self.aura.transition(job_id, new_state)
        if delta is None:
            return None
        state = JobState(new_state)
        self._event(trace_id, task_id, f"aura.job.{state.value.lower()}", {
            "job_id": job_id,
            "before": delta.before.value,
            "after": delta.after.value,
            "reason": reason,
        })
        evidence = tuple(dict.fromkeys(str(x) for x in evidence_ids if x))
        if state == JobState.COMPLETED:
            if evidence:
                self._event(trace_id, task_id, "cognitive.verification", {
                    "verified": True,
                    "evidence_ids": list(evidence),
                })
            else:
                self._event(trace_id, task_id, "cognitive.verification", {
                    "verified": False,
                    "reason": "aura_completed_without_evidence",
                })
        elif state in {JobState.FAILED, JobState.BLOCKED, JobState.CANCELLED}:
            self._event(trace_id, task_id, "cognitive.verification", {
                "verified": False,
                "reason": reason or f"aura_{state.value.lower()}",
            })
        return delta

    def events(self, trace_id: str | None = None):
        if trace_id is None:
            return tuple(self._events)
        return tuple(e for e in self._events if e["trace_id"] == trace_id)

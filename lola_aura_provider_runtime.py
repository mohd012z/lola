"""Fail-closed execution boundary between AURA jobs and provider adapters."""
from __future__ import annotations

from typing import Callable, Mapping

from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_provider import ProviderAdapter, ProviderRequest
from lola_aura_routing import ProviderRoutingStrategy, RoutingContext
from lola_aura_seed import AuraSeed, JobState, JobTicket
from lola_aura_validation import ArtifactEvidence, ArtifactValidator


class ProviderRuntime:
    def __init__(
        self,
        aura: AuraSeed,
        bridge: AuraEpisodeBridge,
        adapters: Mapping[str, ProviderAdapter],
        validator: ArtifactValidator,
        *,
        routing_strategy: ProviderRoutingStrategy | None = None,
        routing_context_provider: Callable[[JobTicket], RoutingContext] | None = None,
    ) -> None:
        self.aura = aura
        self.bridge = bridge
        self.adapters = dict(adapters)
        self.validator = validator
        self.routing_strategy = routing_strategy
        self.routing_context_provider = routing_context_provider

    def _bind_provider_if_needed(self, job: JobTicket) -> None:
        if job.provider_id is not None:
            return
        if self.routing_strategy is None or self.routing_context_provider is None:
            self.bridge.transition(job.job_id, JobState.BLOCKED, reason="routing_strategy_missing")
            raise LookupError("routing strategy/context provider required for deferred job")
        try:
            context = self.routing_context_provider(job)
            decision = self.routing_strategy.select(job, self.aura.providers(), context)
            if decision.capsule_fingerprint != job.capsule.fingerprint():
                raise RuntimeError("routing_capsule_fingerprint_mismatch")
            if decision.provider_id not in self.aura.providers():
                raise RuntimeError("routing_provider_not_registered")
            job.provider_id = decision.provider_id
            job.routing_decision_id = decision.fingerprint()
        except Exception:
            if job.state == JobState.QUEUED:
                self.bridge.transition(job.job_id, JobState.BLOCKED, reason="routing_failed")
            raise

    def execute(self, job_id: str) -> ArtifactEvidence:
        job = self.aura.get_job(job_id)
        if job.state != JobState.QUEUED:
            raise ValueError(f"job is not executable from state {job.state.value}")

        self._bind_provider_if_needed(job)
        adapter = self.adapters.get(str(job.provider_id))
        if adapter is None:
            self.bridge.transition(job_id, JobState.BLOCKED, reason="provider_adapter_missing")
            raise LookupError(f"provider adapter missing: {job.provider_id}")

        self.bridge.transition(job_id, JobState.RUNNING)
        try:
            request = ProviderRequest(
                job_id=job.job_id,
                capability=job.capability,
                goal=job.capsule.goal,
                must=job.capsule.must,
                must_not=job.capsule.must_not,
                references=job.capsule.references,
                capsule_fingerprint=job.capsule.fingerprint(),
            )
            result = adapter.execute(request)
            if str(result.provider_id) != str(job.provider_id):
                raise RuntimeError("provider_identity_mismatch")
            if str(result.capability) != str(job.capability):
                raise RuntimeError("provider_capability_mismatch")

            self.bridge.transition(job_id, JobState.VALIDATING)
            evidence = self.validator.validate(result)
            if not evidence.valid:
                self.bridge.transition(job_id, JobState.FAILED, reason=evidence.reason)
                raise RuntimeError(f"artifact_validation_failed:{evidence.reason}")
            self.bridge.transition(
                job_id,
                JobState.COMPLETED,
                evidence_ids=(evidence.evidence_id,),
            )
            return evidence
        except Exception as exc:
            current = self.aura.get_job(job_id).state
            if current in {JobState.RUNNING, JobState.VALIDATING}:
                self.bridge.transition(job_id, JobState.FAILED, reason=str(exc))
            raise

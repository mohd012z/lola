"""Fail-closed execution boundary between AURA jobs and provider adapters."""
from __future__ import annotations

from typing import Mapping

from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_provider import ProviderAdapter, ProviderRequest
from lola_aura_seed import AuraSeed, JobState
from lola_aura_validation import ArtifactEvidence, ArtifactValidator


class ProviderRuntime:
    def __init__(
        self,
        aura: AuraSeed,
        bridge: AuraEpisodeBridge,
        adapters: Mapping[str, ProviderAdapter],
        validator: ArtifactValidator,
    ) -> None:
        self.aura = aura
        self.bridge = bridge
        self.adapters = dict(adapters)
        self.validator = validator

    def execute(self, job_id: str) -> ArtifactEvidence:
        job = self.aura.get_job(job_id)
        if job.state != JobState.QUEUED:
            raise ValueError(f"job is not executable from state {job.state.value}")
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

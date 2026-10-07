import unittest

from lola_aura_adaptive_router import AdaptiveProviderRouter
from lola_aura_adaptive_selector import EngineCandidate, SelectionMode
from lola_aura_engine_profile import DeviceBudget, EngineProfile
from lola_aura_engine_qualification import QualificationResult
from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_provider import DeterministicMockProvider, ProviderResult
from lola_aura_provider_runtime import ProviderRuntime
from lola_aura_routing import RoutingContext
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule, JobState
from lola_aura_validation import ArtifactValidator
from lola_cognitive_episode import build_episode

CAP = "media.image.generate"


class BadIdentityProvider(DeterministicMockProvider):
    def execute(self, request):
        result = super().execute(request)
        return ProviderResult("other-provider", result.capability, result.media_type, result.payload, result.metadata)


class EmptyProvider(DeterministicMockProvider):
    def execute(self, request):
        return ProviderResult(self.provider_id, request.capability, "image/mock", b"", {})


class ExplodingProvider(DeterministicMockProvider):
    def execute(self, request):
        raise RuntimeError("boom")


def qualified_candidate(engine, *, available=True, priority=10):
    q = QualificationResult(engine, CAP, True, "QUALIFIED", (), 3, 3, 0, 1.0, 100, 100)
    p = EngineProfile(engine, (CAP,), 512, 256, 10, 100, 0.95, priority)
    return EngineCandidate(engine, q, p, available)


class AuraProviderRuntimeTests(unittest.TestCase):
    def make_runtime(self, adapter=None):
        aura = AuraSeed()
        aura.register(CapabilityProvider("mock-image", (CAP,), "LOCAL", 0.95))
        bridge = AuraEpisodeBridge(aura)
        adapter = adapter or DeterministicMockProvider("mock-image", (CAP,))
        runtime = ProviderRuntime(aura, bridge, {"mock-image": adapter}, ArtifactValidator())
        return aura, bridge, runtime

    def submit(self, bridge, trace="trace-1", task="task-1"):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        return bridge.submit(trace, task, CAP, capsule)[0]

    def test_valid_execution_is_verified_only_after_validation(self):
        aura, bridge, runtime = self.make_runtime()
        job = self.submit(bridge)
        evidence = runtime.execute(job.job_id)
        self.assertTrue(evidence.valid)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.COMPLETED)
        episode = build_episode(bridge.events("trace-1"), "trace-1")
        self.assertEqual(episode.outcome, "VERIFIED")
        self.assertEqual(episode.supporting_evidence_ids, (evidence.evidence_id,))

    def test_provider_identity_mismatch_fails_closed(self):
        aura, bridge, runtime = self.make_runtime(BadIdentityProvider("mock-image", (CAP,)))
        job = self.submit(bridge, "trace-2", "task-2")
        with self.assertRaises(RuntimeError):
            runtime.execute(job.job_id)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.FAILED)
        episode = build_episode(bridge.events("trace-2"), "trace-2")
        self.assertEqual(episode.outcome, "FAILED")
        self.assertEqual(episode.supporting_evidence_ids, ())

    def test_invalid_artifact_fails_without_positive_evidence(self):
        aura, bridge, runtime = self.make_runtime(EmptyProvider("mock-image", (CAP,)))
        job = self.submit(bridge, "trace-3", "task-3")
        with self.assertRaises(RuntimeError):
            runtime.execute(job.job_id)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.FAILED)
        episode = build_episode(bridge.events("trace-3"), "trace-3")
        self.assertEqual(episode.outcome, "FAILED")
        self.assertEqual(episode.supporting_evidence_ids, ())

    def test_provider_exception_becomes_failed_job(self):
        aura, bridge, runtime = self.make_runtime(ExplodingProvider("mock-image", (CAP,)))
        job = self.submit(bridge, "trace-4", "task-4")
        with self.assertRaises(RuntimeError):
            runtime.execute(job.job_id)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.FAILED)

    def test_terminal_job_cannot_execute_twice(self):
        aura, bridge, runtime = self.make_runtime()
        job = self.submit(bridge, "trace-5", "task-5")
        runtime.execute(job.job_id)
        with self.assertRaises(ValueError):
            runtime.execute(job.job_id)

    def test_deferred_job_binds_using_fresh_context_at_execution_time(self):
        aura = AuraSeed()
        for provider_id in ("engine-a", "engine-b"):
            aura.register(CapabilityProvider(provider_id, (CAP,), "LOCAL", 0.95))
        bridge = AuraEpisodeBridge(aura)
        contexts = [
            RoutingContext(DeviceBudget(4096, 4096), (qualified_candidate("engine-a"),), SelectionMode.PRODUCTION),
            RoutingContext(DeviceBudget(4096, 4096), (qualified_candidate("engine-a", available=False), qualified_candidate("engine-b")), SelectionMode.PRODUCTION),
        ]
        calls = []

        def fresh_context(job):
            calls.append(job.job_id)
            return contexts[-1]

        runtime = ProviderRuntime(
            aura,
            bridge,
            {
                "engine-a": DeterministicMockProvider("engine-a", (CAP,)),
                "engine-b": DeterministicMockProvider("engine-b", (CAP,)),
            },
            ArtifactValidator(),
            routing_strategy=AdaptiveProviderRouter(),
            routing_context_provider=fresh_context,
        )
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = bridge.submit("trace-route", "task-route", CAP, capsule, defer_provider_binding=True)
        self.assertIsNone(job.provider_id)
        evidence = runtime.execute(job.job_id)
        self.assertTrue(evidence.valid)
        self.assertEqual(job.provider_id, "engine-b")
        self.assertTrue(job.routing_decision_id)
        self.assertEqual(calls, [job.job_id])

    def test_routing_failure_blocks_without_running_adapter(self):
        aura = AuraSeed()
        aura.register(CapabilityProvider("engine-a", (CAP,), "LOCAL", 0.95))
        bridge = AuraEpisodeBridge(aura)
        adapter = DeterministicMockProvider("engine-a", (CAP,))
        runtime = ProviderRuntime(
            aura, bridge, {"engine-a": adapter}, ArtifactValidator(),
            routing_strategy=AdaptiveProviderRouter(),
            routing_context_provider=lambda job: RoutingContext(DeviceBudget(4096, 4096), (), SelectionMode.PRODUCTION),
        )
        job, _ = bridge.submit(
            "trace-block", "task-block", CAP,
            ExecutionCapsule(goal="generate diagram", quality_floor=0.90),
            defer_provider_binding=True,
        )
        with self.assertRaises(LookupError):
            runtime.execute(job.job_id)
        self.assertEqual(job.state, JobState.BLOCKED)


if __name__ == "__main__":
    unittest.main()

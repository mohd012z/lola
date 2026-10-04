import unittest

from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule, JobState
from lola_cognitive_episode import build_episode


class AuraEpisodeBridgeTests(unittest.TestCase):
    def setUp(self):
        aura = AuraSeed()
        aura.register(CapabilityProvider("local-image", ("media.image.generate",), "LOCAL", 0.95))
        self.bridge = AuraEpisodeBridge(aura)

    def _to_validating(self, trace, task):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, queued = self.bridge.submit(trace, task, "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.RUNNING)
        self.bridge.transition(job.job_id, JobState.VALIDATING)
        return job, queued

    def test_job_transitions_become_episode_events(self):
        job, queued = self._to_validating("trace-1", "task-1")
        completed = self.bridge.transition(job.job_id, JobState.COMPLETED,
                                           evidence_ids=("artifact:sha256:abc",))
        self.assertEqual([e["topic"] for e in self.bridge.events("trace-1")], [
            "aura.job.queued", "aura.job.running", "aura.job.validating",
            "aura.job.completed", "cognitive.verification",
        ])
        self.assertIsNotNone(queued)
        self.assertIsNotNone(completed)

    def test_deferred_submission_records_unbound_provider(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, event = self.bridge.submit(
            "trace-deferred", "task-deferred", "media.image.generate", capsule,
            defer_provider_binding=True,
        )
        self.assertIsNone(job.provider_id)
        self.assertIsNone(event["payload"]["provider_id"])

    def test_duplicate_state_transition_emits_no_chatter(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = self.bridge.submit("trace-2", "task-2", "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.RUNNING)
        before = len(self.bridge.events("trace-2"))
        self.assertIsNone(self.bridge.transition(job.job_id, JobState.RUNNING))
        self.assertEqual(len(self.bridge.events("trace-2")), before)

    def test_completed_job_can_build_verified_episode(self):
        job, _ = self._to_validating("trace-3", "task-3")
        self.bridge.transition(job.job_id, JobState.COMPLETED,
                               evidence_ids=("artifact:sha256:abc",))
        episode = build_episode(self.bridge.events("trace-3"), "trace-3")
        self.assertEqual(episode.task_id, "task-3")
        self.assertEqual(episode.outcome, "VERIFIED")
        self.assertEqual(episode.supporting_evidence_ids, ("artifact:sha256:abc",))

    def test_completed_without_evidence_is_not_verified(self):
        job, _ = self._to_validating("trace-4", "task-4")
        self.bridge.transition(job.job_id, JobState.COMPLETED)
        self.assertEqual(build_episode(self.bridge.events("trace-4"), "trace-4").outcome, "FAILED")

    def test_cannot_skip_validation_gate(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = self.bridge.submit("trace-5", "task-5", "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.RUNNING)
        with self.assertRaises(ValueError):
            self.bridge.transition(job.job_id, JobState.COMPLETED,
                                   evidence_ids=("artifact:sha256:abc",))


if __name__ == "__main__":
    unittest.main()

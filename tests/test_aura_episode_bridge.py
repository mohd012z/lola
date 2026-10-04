import unittest

from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_seed import AuraSeed, CapabilityProvider, ExecutionCapsule, JobState
from lola_cognitive_episode import build_episode


class AuraEpisodeBridgeTests(unittest.TestCase):
    def setUp(self):
        aura = AuraSeed()
        aura.register(CapabilityProvider(
            provider_id="local-image",
            capabilities=("media.image.generate",),
            location="LOCAL",
            quality=0.95,
        ))
        self.bridge = AuraEpisodeBridge(aura)

    def test_job_transitions_become_episode_events(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, queued = self.bridge.submit(
            trace_id="trace-1", task_id="task-1",
            capability="media.image.generate", capsule=capsule,
        )
        running = self.bridge.transition(job.job_id, JobState.RUNNING)
        completed = self.bridge.transition(job.job_id, JobState.COMPLETED,
                                           evidence_ids=("artifact:sha256:abc",))
        events = self.bridge.events("trace-1")
        self.assertEqual([e["topic"] for e in events], [
            "aura.job.queued", "aura.job.running", "aura.job.completed",
            "cognitive.verification",
        ])
        self.assertIsNotNone(queued)
        self.assertIsNotNone(running)
        self.assertIsNotNone(completed)

    def test_duplicate_state_transition_emits_no_chatter(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = self.bridge.submit("trace-2", "task-2", "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.RUNNING)
        before = len(self.bridge.events("trace-2"))
        delta = self.bridge.transition(job.job_id, JobState.RUNNING)
        self.assertIsNone(delta)
        self.assertEqual(len(self.bridge.events("trace-2")), before)

    def test_completed_job_can_build_verified_episode(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = self.bridge.submit("trace-3", "task-3", "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.RUNNING)
        self.bridge.transition(job.job_id, JobState.COMPLETED,
                               evidence_ids=("artifact:sha256:abc",))
        episode = build_episode(self.bridge.events("trace-3"), "trace-3")
        self.assertEqual(episode.task_id, "task-3")
        self.assertEqual(episode.outcome, "VERIFIED")
        self.assertEqual(episode.supporting_evidence_ids, ("artifact:sha256:abc",))

    def test_completed_without_evidence_is_not_verified(self):
        capsule = ExecutionCapsule(goal="generate diagram", quality_floor=0.90)
        job, _ = self.bridge.submit("trace-4", "task-4", "media.image.generate", capsule)
        self.bridge.transition(job.job_id, JobState.COMPLETED)
        episode = build_episode(self.bridge.events("trace-4"), "trace-4")
        self.assertEqual(episode.outcome, "FAILED")


if __name__ == "__main__":
    unittest.main()

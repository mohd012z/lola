import unittest

from lola_aura_seed import (
    ArtifactRepresentation,
    CapabilityProvider,
    ExecutionCapsule,
    JobState,
    AuraSeed,
)


class AuraSeedTests(unittest.TestCase):
    def setUp(self):
        self.aura = AuraSeed()
        self.aura.register(
            CapabilityProvider(
                provider_id="local-image",
                capabilities=("media.image.generate",),
                location="LOCAL",
                quality=0.91,
                cost=1.0,
                available=True,
            )
        )
        self.aura.register(
            CapabilityProvider(
                provider_id="lan-image",
                capabilities=("media.image.generate", "media.image.edit"),
                location="LAN",
                quality=0.97,
                cost=2.0,
                available=True,
            )
        )

    def test_execution_capsule_is_immutable_and_keeps_constraints(self):
        capsule = ExecutionCapsule(
            goal="generate technical image",
            must=("preserve reference geometry",),
            must_not=("change required labels",),
            quality_floor=0.95,
            allowed_locations=("LOCAL", "LAN"),
        )
        with self.assertRaises(Exception):
            capsule.goal = "changed"
        self.assertIn("preserve reference geometry", capsule.must)

    def test_quality_floor_beats_cheaper_local_provider(self):
        capsule = ExecutionCapsule(
            goal="generate image",
            quality_floor=0.95,
            allowed_locations=("LOCAL", "LAN"),
        )
        selected = self.aura.select_provider("media.image.generate", capsule)
        self.assertEqual(selected.provider_id, "lan-image")

    def test_location_policy_is_hard_gate(self):
        capsule = ExecutionCapsule(
            goal="generate image privately",
            quality_floor=0.90,
            allowed_locations=("LOCAL",),
        )
        selected = self.aura.select_provider("media.image.generate", capsule)
        self.assertEqual(selected.provider_id, "local-image")

    def test_representation_ladder_returns_minimum_sufficient_view(self):
        artifact = ArtifactRepresentation(
            artifact_id="a1",
            content_hash="sha256:abc",
            metadata={"width": 1024, "height": 1024},
            summary="technical diagram",
            keyframes=("frame-0",),
            storage_ref="cas://sha256:abc",
        )
        self.assertEqual(artifact.view(0), "sha256:abc")
        self.assertEqual(artifact.view(1)["width"], 1024)
        self.assertEqual(artifact.view(2), "technical diagram")
        self.assertEqual(artifact.view(4), ("frame-0",))
        self.assertEqual(artifact.view(5), "cas://sha256:abc")

    def test_job_ticket_is_idempotent_for_same_episode_task(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        first = self.aura.create_job("episode-1", "task-1", "media.image.generate", capsule)
        second = self.aura.create_job("episode-1", "task-1", "media.image.generate", capsule)
        self.assertEqual(first.job_id, second.job_id)
        self.assertEqual(first.state, JobState.QUEUED)

    def test_state_delta_only_emitted_for_meaningful_change(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        job = self.aura.create_job("episode-2", "task-1", "media.image.generate", capsule)
        first = self.aura.transition(job.job_id, JobState.RUNNING)
        duplicate = self.aura.transition(job.job_id, JobState.RUNNING)
        self.assertIsNotNone(first)
        self.assertIsNone(duplicate)
        self.assertEqual(first.before, JobState.QUEUED)
        self.assertEqual(first.after, JobState.RUNNING)


if __name__ == "__main__":
    unittest.main()

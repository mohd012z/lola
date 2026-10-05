import unittest

from lola_aura_seed import ArtifactRepresentation, CapabilityProvider, ExecutionCapsule, JobState, AuraSeed


class AuraSeedTests(unittest.TestCase):
    def setUp(self):
        self.aura = AuraSeed()
        self.aura.register(CapabilityProvider("local-image", ("media.image.generate",), "LOCAL", 0.91, 1.0, True))
        self.aura.register(CapabilityProvider("lan-image", ("media.image.generate", "media.image.edit"), "LAN", 0.97, 2.0, True))

    def test_execution_capsule_is_deeply_immutable(self):
        capsule = ExecutionCapsule(goal="generate technical image", must=("preserve reference geometry",), resource_limit={"ram_mb": 1024})
        with self.assertRaises(Exception):
            capsule.goal = "changed"
        with self.assertRaises(TypeError):
            capsule.resource_limit["ram_mb"] = 2048
        self.assertEqual(capsule.resource_limit["ram_mb"], 1024)

    def test_quality_floor_beats_cheaper_local_provider(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.95, allowed_locations=("LOCAL", "LAN"))
        self.assertEqual(self.aura.select_provider("media.image.generate", capsule).provider_id, "lan-image")

    def test_location_policy_is_hard_gate(self):
        capsule = ExecutionCapsule(goal="generate image privately", quality_floor=0.90, allowed_locations=("LOCAL",))
        self.assertEqual(self.aura.select_provider("media.image.generate", capsule).provider_id, "local-image")

    def test_provider_contract_rejects_invalid_quality_and_cost(self):
        with self.assertRaises(ValueError):
            CapabilityProvider("bad", ("media.image.generate",), "LOCAL", 1.1)
        with self.assertRaises(ValueError):
            CapabilityProvider("bad", ("media.image.generate",), "LOCAL", 0.9, cost=-1)

    def test_representation_ladder_returns_minimum_sufficient_view(self):
        artifact = ArtifactRepresentation("a1", "sha256:abc", {"width": 1024}, "technical diagram", {}, ("frame-0",), "cas://sha256:abc")
        self.assertEqual(artifact.view(0), "sha256:abc")
        self.assertEqual(artifact.view(1)["width"], 1024)
        self.assertEqual(artifact.view(2), "technical diagram")
        self.assertEqual(artifact.view(4), ("frame-0",))
        self.assertEqual(artifact.view(5), "cas://sha256:abc")

    def test_same_request_is_idempotent(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        first = self.aura.create_job("episode-1", "task-1", "media.image.generate", capsule)
        second = self.aura.create_job("episode-1", "task-1", "media.image.generate", capsule)
        self.assertEqual(first.job_id, second.job_id)

    def test_deferred_binding_leaves_provider_unbound_until_execution(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        job = self.aura.create_job(
            "episode-deferred", "task-deferred", "media.image.generate", capsule,
            defer_provider_binding=True,
        )
        self.assertIsNone(job.provider_id)
        self.assertIsNone(job.routing_decision_id)

    def test_idempotent_request_cannot_change_binding_mode(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        self.aura.create_job("episode-mode", "task-mode", "media.image.generate", capsule)
        with self.assertRaisesRegex(ValueError, "idempotent_job_binding_mode_mismatch"):
            self.aura.create_job(
                "episode-mode", "task-mode", "media.image.generate", capsule,
                defer_provider_binding=True,
            )

    def test_same_task_with_different_capability_is_not_aliased(self):
        capsule = ExecutionCapsule(goal="work on image", quality_floor=0.90, allowed_locations=("LAN",))
        generated = self.aura.create_job("episode-x", "task-x", "media.image.generate", capsule)
        edited = self.aura.create_job("episode-x", "task-x", "media.image.edit", capsule)
        self.assertNotEqual(generated.job_id, edited.job_id)
        self.assertEqual(edited.capability, "media.image.edit")

    def test_same_task_with_changed_constraints_is_not_aliased(self):
        a = ExecutionCapsule(goal="generate image", must=("label=A",), quality_floor=0.90)
        b = ExecutionCapsule(goal="generate image", must=("label=B",), quality_floor=0.90)
        first = self.aura.create_job("episode-y", "task-y", "media.image.generate", a)
        second = self.aura.create_job("episode-y", "task-y", "media.image.generate", b)
        self.assertNotEqual(first.job_id, second.job_id)

    def test_state_machine_rejects_illegal_transition(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        job = self.aura.create_job("episode-2", "task-1", "media.image.generate", capsule)
        with self.assertRaises(ValueError):
            self.aura.transition(job.job_id, JobState.COMPLETED)
        self.aura.transition(job.job_id, JobState.RUNNING)
        self.aura.transition(job.job_id, JobState.VALIDATING)
        self.aura.transition(job.job_id, JobState.COMPLETED)
        with self.assertRaises(ValueError):
            self.aura.transition(job.job_id, JobState.RUNNING)

    def test_state_delta_only_emitted_for_meaningful_change(self):
        capsule = ExecutionCapsule(goal="generate image", quality_floor=0.90)
        job = self.aura.create_job("episode-3", "task-1", "media.image.generate", capsule)
        first = self.aura.transition(job.job_id, JobState.RUNNING)
        duplicate = self.aura.transition(job.job_id, JobState.RUNNING)
        self.assertIsNotNone(first)
        self.assertIsNone(duplicate)


if __name__ == "__main__":
    unittest.main()

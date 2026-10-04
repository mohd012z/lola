import base64
import hashlib
import sys
import unittest

from lola_aura_episode_bridge import AuraEpisodeBridge
from lola_aura_local_image import LocalImageConfig, LocalImageProvider
from lola_aura_local_registry import register_local_image_provider
from lola_aura_provider_runtime import ProviderRuntime
from lola_aura_seed import AuraSeed, ExecutionCapsule, JobState
from lola_aura_validation import ImageArtifactValidator
from lola_cognitive_episode import build_episode

PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")


class AuraLocalImageRuntimeTests(unittest.TestCase):
    def setup_runtime(self, payload=PNG):
        encoded = base64.b64encode(payload).decode()
        script = "import base64,sys,pathlib; pathlib.Path(sys.argv[1]).write_bytes(base64.b64decode(sys.argv[2]))"
        provider = LocalImageProvider(LocalImageConfig(
            "local-image",
            (sys.executable, "-c", script, "{output}", encoded),
            "image.png", 5, 1024,
        ))
        aura = AuraSeed()
        self.assertTrue(register_local_image_provider(aura, provider, quality=0.95))
        bridge = AuraEpisodeBridge(aura)
        runtime = ProviderRuntime(aura, bridge, {provider.provider_id: provider}, ImageArtifactValidator(max_payload_bytes=1024))
        return aura, bridge, runtime

    def test_real_png_fixture_reaches_verified_episode(self):
        aura, bridge, runtime = self.setup_runtime()
        job, _ = bridge.submit("trace-local", "task-local", "media.image.generate", ExecutionCapsule(goal="tiny image", quality_floor=0.9))
        evidence = runtime.execute(job.job_id)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.COMPLETED)
        self.assertEqual(evidence.content_hash, hashlib.sha256(PNG).hexdigest())
        episode = build_episode(bridge.events("trace-local"), "trace-local")
        self.assertEqual(episode.outcome, "VERIFIED")
        self.assertEqual(episode.supporting_evidence_ids, (evidence.evidence_id,))
        topics = [e["topic"] for e in bridge.events("trace-local")]
        self.assertEqual(topics[:4], ["aura.job.queued", "aura.job.running", "aura.job.validating", "aura.job.completed"])

    def test_forged_png_fails_without_positive_evidence(self):
        aura, bridge, runtime = self.setup_runtime(b"not-a-real-png")
        job, _ = bridge.submit("trace-bad", "task-bad", "media.image.generate", ExecutionCapsule(goal="bad", quality_floor=0.9))
        with self.assertRaises(RuntimeError):
            runtime.execute(job.job_id)
        self.assertEqual(aura.get_job(job.job_id).state, JobState.FAILED)
        episode = build_episode(bridge.events("trace-bad"), "trace-bad")
        self.assertEqual(episode.outcome, "FAILED")
        self.assertEqual(episode.supporting_evidence_ids, ())


if __name__ == "__main__":
    unittest.main()

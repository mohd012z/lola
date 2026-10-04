import unittest

from lola_aura_provider import DeterministicMockProvider, ProviderRequest


class AuraProviderTests(unittest.TestCase):
    def test_mock_is_deterministic_for_same_request(self):
        provider = DeterministicMockProvider("mock-image", ("media.image.generate",))
        request = ProviderRequest(
            job_id="job-1", capability="media.image.generate", goal="diagram",
            must=("keep labels",), must_not=(), references=(), capsule_fingerprint="fp",
        )
        first = provider.execute(request)
        second = provider.execute(request)
        self.assertEqual(first.payload, second.payload)
        self.assertEqual(first.provider_id, "mock-image")
        self.assertEqual(first.capability, "media.image.generate")

    def test_request_is_immutable(self):
        request = ProviderRequest("j", "media.image.generate", "g", (), (), (), "fp")
        with self.assertRaises(Exception):
            request.goal = "changed"

    def test_provider_rejects_undeclared_capability(self):
        provider = DeterministicMockProvider("mock-image", ("media.image.generate",))
        request = ProviderRequest("j", "media.video.generate", "g", (), (), (), "fp")
        with self.assertRaises(ValueError):
            provider.execute(request)


if __name__ == "__main__":
    unittest.main()

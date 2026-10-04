import unittest

from lola_aura_provider import ProviderResult
from lola_aura_validation import ArtifactValidator


class AuraValidationTests(unittest.TestCase):
    def test_valid_payload_produces_sha256_evidence(self):
        result = ProviderResult("p", "media.image.generate", "image/mock", b"abc", {})
        evidence = ArtifactValidator(max_payload_bytes=10).validate(result)
        self.assertTrue(evidence.valid)
        self.assertTrue(evidence.evidence_id.startswith("artifact:sha256:"))
        self.assertEqual(evidence.byte_length, 3)

    def test_empty_payload_is_rejected(self):
        result = ProviderResult("p", "media.image.generate", "image/mock", b"", {})
        evidence = ArtifactValidator().validate(result)
        self.assertFalse(evidence.valid)
        self.assertEqual(evidence.reason, "empty_payload")

    def test_oversized_payload_is_rejected(self):
        result = ProviderResult("p", "media.image.generate", "image/mock", b"1234", {})
        evidence = ArtifactValidator(max_payload_bytes=3).validate(result)
        self.assertFalse(evidence.valid)
        self.assertEqual(evidence.reason, "payload_too_large")

    def test_missing_media_type_is_rejected(self):
        result = ProviderResult("p", "media.image.generate", "", b"abc", {})
        evidence = ArtifactValidator().validate(result)
        self.assertFalse(evidence.valid)
        self.assertEqual(evidence.reason, "missing_media_type")


if __name__ == "__main__":
    unittest.main()

import unittest

from lola_aura_provider import ProviderResult
from lola_aura_validation import ImageArtifactValidator


class AuraImageValidationTests(unittest.TestCase):
    def result(self, media_type, payload):
        return ProviderResult("local-image", "media.image.generate", media_type, payload, {})

    def test_png_signature_is_accepted(self):
        evidence = ImageArtifactValidator().validate(self.result("image/png", b"\x89PNG\r\n\x1a\nrest"))
        self.assertTrue(evidence.valid)

    def test_jpeg_signature_is_accepted(self):
        evidence = ImageArtifactValidator().validate(self.result("image/jpeg", b"\xff\xd8\xff\xe0rest"))
        self.assertTrue(evidence.valid)

    def test_webp_signature_is_accepted(self):
        evidence = ImageArtifactValidator().validate(self.result("image/webp", b"RIFF\x04\x00\x00\x00WEBPrest"))
        self.assertTrue(evidence.valid)

    def test_forged_png_media_type_is_rejected(self):
        evidence = ImageArtifactValidator().validate(self.result("image/png", b"not-a-png"))
        self.assertFalse(evidence.valid)
        self.assertEqual(evidence.reason, "image_signature_mismatch")

    def test_signature_media_type_mismatch_is_rejected(self):
        evidence = ImageArtifactValidator().validate(self.result("image/jpeg", b"\x89PNG\r\n\x1a\nrest"))
        self.assertFalse(evidence.valid)
        self.assertEqual(evidence.reason, "image_signature_mismatch")


if __name__ == "__main__":
    unittest.main()

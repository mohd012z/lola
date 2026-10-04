import unittest

from lola_aura_device_attestation import attest_qualification_report, verify_attestation


class AuraDeviceAttestationTests(unittest.TestCase):
    def setUp(self):
        self.report = {"manifest_sha256": "a" * 64, "resource_set_sha256": "b" * 64}
        self.nonce = "0123456789abcdef"

    def test_physical_device_report_can_be_attested_and_verified(self):
        att = attest_qualification_report(
            self.report, build_revision="rev-1",
            capture_source="physical_android_device", nonce=self.nonce,
        )
        ok, reasons = verify_attestation(
            self.report, att, expected_build_revision="rev-1", expected_nonce=self.nonce,
        )
        self.assertTrue(ok)
        self.assertEqual(reasons, ())
        self.assertEqual(len(att.sha256()), 64)

    def test_non_physical_capture_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "unsupported_capture_source"):
            attest_qualification_report(
                self.report, build_revision="rev-1", capture_source="ci_mock", nonce=self.nonce,
            )

    def test_cross_build_replay_is_rejected(self):
        att = attest_qualification_report(
            self.report, build_revision="rev-1",
            capture_source="physical_android_device", nonce=self.nonce,
        )
        ok, reasons = verify_attestation(
            self.report, att, expected_build_revision="rev-2", expected_nonce=self.nonce,
        )
        self.assertFalse(ok)
        self.assertIn("build_revision_mismatch", reasons)

    def test_nonce_replay_mismatch_is_rejected(self):
        att = attest_qualification_report(
            self.report, build_revision="rev-1",
            capture_source="physical_android_device", nonce=self.nonce,
        )
        ok, reasons = verify_attestation(
            self.report, att, expected_build_revision="rev-1", expected_nonce="fedcba9876543210",
        )
        self.assertFalse(ok)
        self.assertIn("attestation_nonce_mismatch", reasons)

    def test_report_hash_tamper_is_rejected(self):
        att = attest_qualification_report(
            self.report, build_revision="rev-1",
            capture_source="physical_android_device", nonce=self.nonce,
        )
        tampered = dict(self.report)
        tampered["manifest_sha256"] = "0" * 64
        ok, reasons = verify_attestation(
            tampered, att, expected_build_revision="rev-1", expected_nonce=self.nonce,
        )
        self.assertFalse(ok)
        self.assertIn("attested_manifest_mismatch", reasons)


if __name__ == "__main__":
    unittest.main()

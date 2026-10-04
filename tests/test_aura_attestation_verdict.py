import unittest

from lola_aura_attestation_verdict import decide_attested_qualification
from lola_aura_device_attestation import attest_qualification_report


class AuraAttestationVerdictTests(unittest.TestCase):
    def setUp(self):
        self.report = {
            "qualified": True,
            "status": "QUALIFIED",
            "manifest_sha256": "a" * 64,
            "resource_set_sha256": "b" * 64,
        }
        self.nonce = "0123456789abcdef"
        self.attestation = attest_qualification_report(
            self.report,
            build_revision="rev-1",
            capture_source="physical_android_device",
            nonce=self.nonce,
        )

    def test_matching_qualified_attestation_is_accepted(self):
        verdict = decide_attested_qualification(
            self.report, self.attestation,
            expected_build_revision="rev-1", expected_nonce=self.nonce,
        )
        self.assertTrue(verdict.accepted)
        self.assertEqual(verdict.reasons, ())
        self.assertEqual(len(verdict.attestation_sha256), 64)

    def test_rejected_qualification_cannot_be_promoted_by_valid_attestation(self):
        report = dict(self.report)
        report["qualified"] = False
        report["status"] = "REJECTED"
        verdict = decide_attested_qualification(
            report, self.attestation,
            expected_build_revision="rev-1", expected_nonce=self.nonce,
        )
        self.assertFalse(verdict.accepted)
        self.assertIn("qualification_not_accepted", verdict.reasons)

    def test_wrong_build_is_rejected(self):
        verdict = decide_attested_qualification(
            self.report, self.attestation,
            expected_build_revision="rev-2", expected_nonce=self.nonce,
        )
        self.assertIn("build_revision_mismatch", verdict.reasons)

    def test_wrong_nonce_is_rejected(self):
        verdict = decide_attested_qualification(
            self.report, self.attestation,
            expected_build_revision="rev-1", expected_nonce="fedcba9876543210",
        )
        self.assertIn("attestation_nonce_mismatch", verdict.reasons)

    def test_tampered_report_is_rejected(self):
        report = dict(self.report)
        report["manifest_sha256"] = "0" * 64
        verdict = decide_attested_qualification(
            report, self.attestation,
            expected_build_revision="rev-1", expected_nonce=self.nonce,
        )
        self.assertIn("attested_manifest_mismatch", verdict.reasons)


if __name__ == "__main__":
    unittest.main()

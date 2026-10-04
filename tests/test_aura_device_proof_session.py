import unittest

from lola_aura_device_challenge import issue_device_challenge
from lola_aura_device_proof_session import finalize_device_proof_session


class AuraDeviceProofSessionTests(unittest.TestCase):
    def setUp(self):
        self.report = {
            "qualified": True,
            "status": "QUALIFIED",
            "manifest_sha256": "a" * 64,
            "resource_set_sha256": "b" * 64,
        }

    def test_fresh_challenge_and_qualified_report_are_accepted(self):
        challenge = issue_device_challenge("rev-1", ttl_seconds=900, now=1000)
        result = finalize_device_proof_session(
            self.report, challenge, expected_build_revision="rev-1", now=1100,
        )
        self.assertTrue(result.accepted)
        self.assertEqual(result.reasons, ())
        self.assertIsNotNone(result.verdict)
        self.assertEqual(len(result.challenge_sha256), 64)

    def test_expired_challenge_stops_before_attestation(self):
        challenge = issue_device_challenge("rev-1", ttl_seconds=60, now=1000)
        result = finalize_device_proof_session(
            self.report, challenge, expected_build_revision="rev-1", now=1061,
        )
        self.assertFalse(result.accepted)
        self.assertIn("challenge_expired", result.reasons)
        self.assertIsNone(result.verdict)

    def test_cross_build_challenge_is_rejected(self):
        challenge = issue_device_challenge("rev-1", now=1000)
        result = finalize_device_proof_session(
            self.report, challenge, expected_build_revision="rev-2", now=1001,
        )
        self.assertIn("challenge_build_revision_mismatch", result.reasons)

    def test_rejected_qualification_remains_rejected(self):
        report = dict(self.report)
        report["qualified"] = False
        report["status"] = "REJECTED"
        challenge = issue_device_challenge("rev-1", now=1000)
        result = finalize_device_proof_session(
            report, challenge, expected_build_revision="rev-1", now=1001,
        )
        self.assertFalse(result.accepted)
        self.assertIn("qualification_not_accepted", result.reasons)

    def test_missing_hash_evidence_fails_closed(self):
        report = dict(self.report)
        report["manifest_sha256"] = ""
        challenge = issue_device_challenge("rev-1", now=1000)
        result = finalize_device_proof_session(
            report, challenge, expected_build_revision="rev-1", now=1001,
        )
        self.assertFalse(result.accepted)
        self.assertIn("qualification_hash_evidence_missing", result.reasons)


if __name__ == "__main__":
    unittest.main()

import unittest

from lola_aura_device_challenge import issue_device_challenge, verify_device_challenge


class AuraDeviceChallengeTests(unittest.TestCase):
    def test_fresh_challenge_is_valid_for_expected_build(self):
        challenge = issue_device_challenge("rev-1", ttl_seconds=900, now=1000)
        ok, reasons = verify_device_challenge(challenge, expected_build_revision="rev-1", now=1100)
        self.assertTrue(ok)
        self.assertEqual(reasons, ())
        self.assertGreaterEqual(len(challenge.nonce), 32)
        self.assertEqual(len(challenge.sha256()), 64)

    def test_expired_challenge_is_rejected(self):
        challenge = issue_device_challenge("rev-1", ttl_seconds=60, now=1000)
        ok, reasons = verify_device_challenge(challenge, expected_build_revision="rev-1", now=1061)
        self.assertFalse(ok)
        self.assertIn("challenge_expired", reasons)

    def test_wrong_build_is_rejected(self):
        challenge = issue_device_challenge("rev-1", now=1000)
        ok, reasons = verify_device_challenge(challenge, expected_build_revision="rev-2", now=1001)
        self.assertIn("challenge_build_revision_mismatch", reasons)

    def test_future_challenge_is_rejected(self):
        challenge = issue_device_challenge("rev-1", now=1000)
        ok, reasons = verify_device_challenge(challenge, expected_build_revision="rev-1", now=999)
        self.assertIn("challenge_not_yet_valid", reasons)

    def test_ttl_policy_rejects_too_short_or_too_long(self):
        with self.assertRaisesRegex(ValueError, "challenge_ttl_out_of_range"):
            issue_device_challenge("rev-1", ttl_seconds=59, now=1000)
        with self.assertRaisesRegex(ValueError, "challenge_ttl_out_of_range"):
            issue_device_challenge("rev-1", ttl_seconds=3601, now=1000)


if __name__ == "__main__":
    unittest.main()

import tempfile
import unittest
from pathlib import Path
from lola_ai_policy_gateway import Grant, decide

class PolicyGatewayTests(unittest.TestCase):
    def test_default_deny_and_confirmation(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            grant = Grant(root, frozenset({"apk.inventory", "workspace.patch", "cloud.infer"}), True)
            self.assertTrue(decide("apk.inventory", root / "a.apk", grant)["allowed"])
            self.assertEqual(decide("workspace.patch", root / "a.apk", grant)["reason"], "confirmation-required")
            self.assertEqual(decide("cloud.infer", root / "a.apk", grant)["reason"], "network-disabled")
            self.assertEqual(decide("unknown", root, grant)["reason"], "unknown-action")
            self.assertEqual(decide("apk.inventory", root / "../outside.apk", grant)["reason"], "out-of-scope-path")

    def test_network_and_upload_separate(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            grant = Grant(root, frozenset({"cloud.infer"}), True, allow_network=True)
            self.assertEqual(decide("cloud.infer", root / "sample.apk", grant)["reason"], "cloud-upload-disabled")

if __name__ == "__main__":
    unittest.main()

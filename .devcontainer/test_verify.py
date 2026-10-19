"""Regression tests for the offline Codespaces contract verifier."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from verify import IMAGE, POST_CREATE, validate, verify_repository


class CodespacesContractTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "requirements-test.txt").write_text("pytest==8.4.2\n", encoding="utf-8")
        (self.root / ".devcontainer").mkdir()
        self.config = {
            "image": IMAGE,
            "remoteUser": "vscode",
            "postCreateCommand": POST_CREATE,
            "customizations": {"vscode": {"extensions": ["ms-python.python"]}},
        }

    def test_valid_minimal_config(self) -> None:
        self.assertEqual([], validate(self.config, self.root))

    def test_real_file_roundtrip(self) -> None:
        (self.root / ".devcontainer" / "devcontainer.json").write_text(
            json.dumps(self.config), encoding="utf-8"
        )
        self.assertEqual([], verify_repository(self.root))

    def test_invalid_json_fails_closed(self) -> None:
        (self.root / ".devcontainer" / "devcontainer.json").write_text("{", encoding="utf-8")
        self.assertIn("cannot read valid", verify_repository(self.root)[0])

    def test_missing_dependencies_is_rejected(self) -> None:
        (self.root / "requirements-test.txt").unlink()
        self.assertTrue(any("missing" in x for x in validate(self.config, self.root)))

    def test_root_and_privileged_are_rejected(self) -> None:
        self.config["remoteUser"] = "root"
        self.config["privileged"] = True
        errors = validate(self.config, self.root)
        self.assertTrue(any("not root" in x for x in errors))
        self.assertTrue(any("privileged containers" in x for x in errors))

    def test_unsafe_run_arguments_are_rejected(self) -> None:
        for run_args in (["--privileged"], ["--privileged=true"], ["--device=/dev/kvm"], ["--cap-add=SYS_ADMIN"], ["--mount=/var/run/docker.sock"]):
            with self.subTest(run_args=run_args):
                self.config["runArgs"] = run_args
                self.assertTrue(any("runArgs" in x for x in validate(self.config, self.root)))

    def test_missing_extension_and_unexpected_image_are_rejected(self) -> None:
        self.config["customizations"] = {"vscode": {"extensions": []}}
        self.config["image"] = "unknown/image:latest"
        errors = validate(self.config, self.root)
        self.assertTrue(any("image must" in x for x in errors))
        self.assertTrue(any("ms-python.python" in x for x in errors))


if __name__ == "__main__":
    unittest.main()

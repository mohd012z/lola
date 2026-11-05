"""Regression coverage for Code Doctor's shell syntax invocation."""
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import unittest

from lola_code_doctor import inspect


class CodeDoctorShellPathTests(unittest.TestCase):
    def test_nested_relative_script_is_checked_from_its_own_directory(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            script = root / "app" / "build-local-apk.sh"
            script.parent.mkdir()
            script.write_text("#!/usr/bin/env bash\\necho ready\\n", encoding="utf-8")
            previous = Path.cwd()
            try:
                os.chdir(root)
                result = inspect(Path("app/build-local-apk.sh"))
            finally:
                os.chdir(previous)
            self.assertEqual(result["issues"], [])
            self.assertEqual(result["failed_checks"], 0, result["checks"])
            self.assertEqual(result["checks"][0]["returncode"], 0)

    def test_invalid_nested_script_still_fails_closed(self):
        with TemporaryDirectory() as directory:
            root = Path(directory)
            script = root / "app" / "broken.sh"
            script.parent.mkdir()
            script.write_text("#!/usr/bin/env bash\\nif then\\n", encoding="utf-8")
            previous = Path.cwd()
            try:
                os.chdir(root)
                result = inspect(Path("app/broken.sh"))
            finally:
                os.chdir(previous)
            self.assertEqual(result["failed_checks"], 1)
            self.assertFalse(result["checks"][0]["ok"])


if __name__ == "__main__":
    unittest.main()

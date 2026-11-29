"""Deterministic checks for LOLA's read-only CI failure classifier."""
import unittest
from tools.lola_build_doctor import diagnose

class BuildDoctorTests(unittest.TestCase):
    def test_gradle_distribution_504(self):
        log = "Provision Gradle 8.7\nGradle distribution 8.7 not found in cache. Will download.\nUnexpected HTTP response: 504"
        self.assertEqual(diagnose(log)["classification"], "gradle_distribution_http_504")

    def test_wrapper_redirect_504(self):
        log = "Downloading gradle-8.7-bin.zip\nServer returned HTTP response code: 504 for URL: https://github.com/gradle/gradle-distributions"
        self.assertEqual(diagnose(log)["classification"], "gradle_distribution_http_504")

    def test_kotlin_error(self):
        self.assertEqual(diagnose("e: src/main/Foo.kt:12: unresolved reference")["classification"], "kotlin_compile")

    def test_no_false_positive(self):
        self.assertEqual(diagnose("BUILD SUCCESSFUL in 3m")["classification"], "unknown")

    def test_no_autofix(self):
        self.assertFalse(diagnose("Unexpected HTTP response: 504")["autofix"])

if __name__ == "__main__":
    unittest.main()

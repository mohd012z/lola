"""Regression guard for optional Code Doctor artifact upload."""
from pathlib import Path
import unittest

WORKFLOW = Path(__file__).resolve().parents[1] / ".github/workflows/code-doctor.yml"

class CodeDoctorArtifactPolicyTests(unittest.TestCase):
    def test_diagnostic_upload_is_best_effort(self):
        content = WORKFLOW.read_text(encoding="utf-8")
        parts = content.split("      - name: Upload diagnostic report\n", 1)
        self.assertEqual(len(parts), 2)
        stanza = parts[1].split("\n      - name: ", 1)[0]
        self.assertIn("if: always()", stanza)
        self.assertIn("continue-on-error: true", stanza)
        self.assertIn("uses: actions/upload-artifact@v6", stanza)

    def test_authoritative_gates_remain(self):
        content = WORKFLOW.read_text(encoding="utf-8")
        for name in ("Compile every Python file", "Run full test suite (unit + LLM guardrail) via pytest", "Run automatic bot health gate"):
            self.assertIn("      - name: " + name, content)
        self.assertEqual(content.count("continue-on-error: true"), 1)

if __name__ == "__main__":
    unittest.main()

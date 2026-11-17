"""No-network regression checks for the temporary LOLA runner-cost containment.

These checks validate configuration contracts, not Android builds or hosted runner health.
GitHub issue #231 tracks the unresolved startup failure.
"""
from __future__ import annotations

import re
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"


def trigger_block(filename: str) -> str:
    source = (WORKFLOWS / filename).read_text(encoding="utf-8")
    match = re.search(r"(?ms)^on:\n(.*?)^permissions:", source)
    if not match:
        raise AssertionError(f"Missing workflow trigger or permissions block: {filename}")
    return match.group(1)


class ActionsRunnerQuarantineTests(unittest.TestCase):
    def test_code_doctor_requires_explicit_manual_dispatch(self) -> None:
        self.assertEqual(
            trigger_block("code-doctor.yml").strip(),
            "workflow_dispatch:",
        )

    def test_code_doctor_has_no_automatic_runner_events(self) -> None:
        source = trigger_block("code-doctor.yml")
        self.assertNotRegex(source, r"(?m)^\s*(?:push|pull_request|schedule|workflow_run):")
        self.assertIn("workflow_dispatch:", source)

    def test_observer_still_watches_abnormal_workflow_completions(self) -> None:
        source = trigger_block("prospective-holdout-observer.yml")
        self.assertIn("workflow_run:", source)
        self.assertIn("types: [completed]", source)
        self.assertIn('"Lola Code Doctor"', source)

    def test_observer_requires_unset_by_default_opt_in(self) -> None:
        source = (WORKFLOWS / "prospective-holdout-observer.yml").read_text(encoding="utf-8")
        job_match = re.search(r"(?m)^  observe-abnormal-outcome:\n    if: (.+)$", source)
        self.assertIsNotNone(job_match)
        condition = job_match.group(1)
        self.assertIn("vars.LOLA_ENABLE_HOLDOUT_OBSERVER == 'true' && (", condition)
        self.assertEqual(condition.count("vars.LOLA_ENABLE_HOLDOUT_OBSERVER"), 1)
        for outcome in ("failure", "timed_out", "startup_failure", "action_required", "cancelled"):
            self.assertIn(f"conclusion == '{outcome}'", condition)

    def test_observer_history_export_retries_and_fails_closed(self) -> None:
        source = (WORKFLOWS / "prospective-holdout-observer.yml").read_text(encoding="utf-8")
        self.assertIn("for attempt in 1 2 3; do", source)
        self.assertIn('sleep "$((attempt * 5))"', source)
        self.assertIn("prospective-workflow-runs-pages.tmp.json", source)
        self.assertIn("json.loads(Path(\"prospective-workflow-runs-pages.tmp.json\").read_text())", source)
        self.assertIn('page.get("workflow_runs")', source)
        self.assertIn('page.get("total_count")', source)
        self.assertIn('actual != pages[0]["total_count"]', source)
        self.assertIn("Invalid or incomplete GitHub API history; refusing census", source)
        self.assertIn("mv prospective-workflow-runs-pages.tmp.json prospective-workflow-runs-pages.json", source)
        self.assertIn("GitHub API rate limited; census remains incomplete", source)
        self.assertIn("Non-transient GitHub API error; refusing incomplete census", source)
        self.assertIn("history_complete=True", source)
        self.assertNotIn("continue-on-error: true", source)

    def test_bot_health_artifact_quota_does_not_mask_strict_gate(self) -> None:
        source = (WORKFLOWS / "bot-health.yml").read_text(encoding="utf-8")
        upload = source.split("      - name: Upload reports\\n", 1)
        self.assertEqual(len(upload), 2)
        self.assertIn("continue-on-error: true", upload[1].split("      - name:", 1)[0])
        strict = source.split("      - name: Final bot gate\\n", 1)
        self.assertEqual(len(strict), 2)
        self.assertIn('if not summary["green"]: raise SystemExit(1)', strict[1].split("      - name:", 1)[0])
        self.assertNotIn("continue-on-error: true", strict[1].split("      - name:", 1)[0])

    def test_observer_remains_read_only_and_trusted(self) -> None:
        source = (WORKFLOWS / "prospective-holdout-observer.yml").read_text(encoding="utf-8")
        self.assertIn("  contents: read", source)
        self.assertIn("  actions: read", source)
        self.assertNotIn("  contents: write", source)
        self.assertNotIn("  actions: write", source)
        self.assertIn("ref: ${{ github.event.repository.default_branch }}", source)
        self.assertIn("--prospective-holdout-observe \"$GITHUB_EVENT_PATH\"", source)


if __name__ == "__main__":
    unittest.main()

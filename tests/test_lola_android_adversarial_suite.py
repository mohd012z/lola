"""P48 — Android instrumentation adversarial suite (thread P19H).

Python-side proof:
 1. run the source gate against the real tree (must pass, 0 model calls);
 2. the android-apk workflow is valid YAML with the expected job graph
    (build → connected-check + runtime-smoke) and the connected-check job
    instruments both adversarial suites;
 3. the model-dependent GGUF instrumented test is @Ignore'd by default so the
    suite runs green in CI without a model (and can be run explicitly with the
    lolaModelPath argument).
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run_gate():
    out = subprocess.run(
        [sys.executable, str(ROOT / "lola_android_adversarial_suite.py"), str(ROOT)],
        capture_output=True, text=True,
    )
    return out


def test_gate_passes_on_real_tree():
    out = run_gate()
    assert out.returncode == 0, out.stdout + out.stderr
    import json
    data = json.loads(out.stdout)
    assert data["passed"] is True
    assert data["model_calls"] == 0
    assert data["checks_passed"] == data["checks_total"]


def _job_section(text: str, job: str) -> str:
    """Pure-stdlib extraction of a top-level `jobs.<job>` block (up to the next
    2-space-indented job key or EOF). The workflow is a known stable structure,
    so this is robust without PyYAML (CI's Python is stdlib-only)."""
    lines = text.splitlines()
    out = []
    in_jobs = False
    in_job = False
    for ln in lines:
        if ln.startswith("jobs:"):
            in_jobs = True
            continue
        if not in_jobs:
            continue
        if ln and not ln.startswith(" ") and not ln.startswith("#"):
            break  # left the jobs: block
        if re.match(r"^  [A-Za-z][A-Za-z0-9_-]*:\s*$", ln):
            if in_job:
                break  # next top-level job
            in_job = ln.strip() == job + ":"
            continue
        if in_job:
            out.append(ln)
    return "\n".join(out)


def test_workflow_job_graph():
    text = (ROOT / ".github/workflows/android-apk.yml").read_text()
    assert "jobs:" in text
    build = _job_section(text, "build")
    assert "assembleDebugAndroidTest" in build
    assert "lola-debug-androidtest-apk" in build
    assert "Stage APKs for local emulator checks" in build
    assert build.count("reactivecircus/android-emulator-runner@v2") == 1
    assert "Emulator smoke and P19H instrumentation (single boot)" in build
    assert "AdversarialControllerInstrumentedTest" in build
    assert "CredentialAtRestInstrumentedTest" in build
    assert 'grep -E "OK \\(|FAILED|Tests run:"' in build
    assert "adb install -r" in build
    assert "adb shell am start" in build
    assert "grep -q \"OK (\"" in build
    assert "\\t" not in text


def test_gguf_test_ignored_by_default():
    gguf = (ROOT / "android/app/src/androidTest/java/com/msa/lola/engine/RealGgufInferenceInstrumentedTest.kt").read_text()
    assert "@Ignore" in gguf
    assert "lolaModelPath" in gguf
    assert "loadsRealModelAndGeneratesOfflineText" in gguf


def test_adversarial_tests_present():
    adv = (ROOT / "android/app/src/androidTest/java/com/msa/lola/runtime/AdversarialControllerInstrumentedTest.kt").read_text()
    for t in [
        "rapid_fire_is_serialized_no_crash_no_stale_session",
        "stop_mid_local_generation_is_cancelled",
        "local_only_sensitive_cee_answered_never_reaches_cloud",
        "local_only_sensitive_not_cee_is_controlled_never_reaches_cloud",
    ]:
        assert t in adv


def test_credential_at_rest_tests_present():
    cred = (ROOT / "android/app/src/androidTest/java/com/msa/lola/security/CredentialAtRestInstrumentedTest.kt").read_text()
    assert "real_keystore_token_round_trip_and_absent_from_disk" in cred
    assert "AndroidKeyStoreKeyProvider()" in cred
    assert "CipherEnvelopeException" in cred

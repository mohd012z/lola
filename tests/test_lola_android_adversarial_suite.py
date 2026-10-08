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


def test_workflow_job_graph():
    import yaml
    d = yaml.safe_load((ROOT / ".github/workflows/android-apk.yml").read_text())
    jobs = list(d["jobs"].keys())
    assert "build" in jobs
    assert "connected-check" in jobs
    assert "runtime-smoke" in jobs
    assert d["jobs"]["connected-check"]["needs"] == "build"
    assert d["jobs"]["runtime-smoke"]["needs"] == "build"
    cc_script = "".join(str(s) for s in d["jobs"]["connected-check"]["steps"])
    assert "AdversarialControllerInstrumentedTest" in cc_script
    assert "CredentialAtRestInstrumentedTest" in cc_script
    # build compiles + uploads the androidTest APK
    build_script = "".join(str(s) for s in d["jobs"]["build"]["steps"])
    assert "assembleDebugAndroidTest" in build_script
    assert "lola-debug-androidtest-apk" in build_script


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

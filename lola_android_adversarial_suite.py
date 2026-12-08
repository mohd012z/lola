#!/usr/bin/env python3
"""P48 — Android instrumentation adversarial suite gate (thread P19H).

Source-level, stdlib-only, zero model calls. The P19H slice is the real-device
(adversarial) half of the proof: a `connected-check` CI job runs an
instrumentation suite on the emulator with NO model and NO network, proving the
concurrency + privacy invariants of the runtime controller and the
credential-at-rest invariant of the security stack against the REAL Android
Keystore (not the JVM unit-test key provider):
  - androidTest: AdversarialControllerInstrumentedTest (rapid-fire serialization
    under the heavyweight admission, stop→CANCELLED on device, LOCAL_ONLY
    sensitive prompt never reaches the cloud — CEE-answered or controlled)
  - androidTest: CredentialAtRestInstrumentedTest (real Keystore round-trip,
    plaintext token absent from the secrets file / DataStore / files dir, fresh
    IV per envelope, GCM tamper detection)
  - the model-dependent RealGgufInferenceInstrumentedTest skips only without
    the lolaModelPath argument; explicit CI model runs must execute one test
  - .github/workflows/android-apk.yml: the build job compiles + uploads the
    androidTest APK (assembleDebugAndroidTest) and the connected-check job
    installs both APKs and `am instrument`s the two suites
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(base: Path, *parts) -> str:
    p = base.joinpath(*parts)
    return p.read_text(encoding="utf-8") if p.exists() else ""


def run_android_adversarial_suite_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    src = base / "android/app/src"
    checks = []
    adv = _read(src, "androidTest/java/com/msa/lola/runtime/AdversarialControllerInstrumentedTest.kt")
    cred = _read(src, "androidTest/java/com/msa/lola/security/CredentialAtRestInstrumentedTest.kt")
    gguf = _read(src, "androidTest/java/com/msa/lola/engine/RealGgufInferenceInstrumentedTest.kt")
    yml = _read(base, ".github/workflows/android-apk.yml")
    kts = _read(base, "android/app/build.gradle.kts")

    # 1. the adversarial controller tests (no model, no network)
    checks.append(("adversarial_suite_present", "AdversarialControllerInstrumentedTest" in adv))
    checks.append(("adversarial_rapid_fire_serialized", "rapid_fire_is_serialized_no_crash_no_stale_session" in adv))
    checks.append(("adversarial_peak_in_flight_assertion", "peakInFlight() <= 1" in adv))
    checks.append(("adversarial_stop_cancelled", "stop_mid_local_generation_is_cancelled" in adv
                   and "it.outcome == \"CANCELLED\"" in adv))
    checks.append(("adversarial_sensitive_never_cloud",
                   "local_only_sensitive_cee_answered_never_reaches_cloud" in adv
                   and "local_only_sensitive_not_cee_is_controlled_never_reaches_cloud" in adv
                   and "a CEE-answered sensitive prompt never reaches the cloud" in adv
                   and "the controlled outcome never reached the cloud" in adv))
    # 2. the credential-at-rest test (REAL Android Keystore)
    checks.append(("credential_at_rest_present", "CredentialAtRestInstrumentedTest" in cred))
    checks.append(("credential_real_keystore", "AndroidKeyStoreKeyProvider()" in cred))
    checks.append(("credential_token_absent_from_disk", "plaintext token must not appear in the secrets file" in cred))
    checks.append(("credential_walks_datastore", "walkForPlaintext(datastoreDir)" in cred))
    checks.append(("credential_fresh_iv", "fresh IV per envelope" in cred))
    checks.append(("credential_gcm_tamper", "CipherEnvelopeException" in cred and "corrupted" in cred))
    # 3. no unconditional skip; explicitly provisioned runs must execute.
    checks.append(("gguf_test_conditional_skip",
                   "@Ignore(" not in gguf and "assumeTrue(" in gguf
                   and "!modelPath.isNullOrBlank()" in gguf and "lolaModelPath" in gguf
                   and "RealGgufInferenceInstrumentedTest" in yml
                   and "OK \\(1 test\\)" in yml))
    # 4. the workflow: build compiles + uploads the androidTest APK, connected-check runs it
    checks.append(("workflow_builds_androidtest_apk", "assembleDebugAndroidTest" in yml))
    checks.append(("workflow_uploads_androidtest_apk", "lola-debug-androidtest-apk" in yml))
    checks.append(("workflow_connected_check_job", "Stage APKs for local emulator checks" in yml and yml.count("reactivecircus/android-emulator-runner@v2") == 2 and "adb install -r" in yml))
    checks.append(("workflow_instruments_adversarial", "am instrument" in yml
                   and "AdversarialControllerInstrumentedTest" in yml
                   and "CredentialAtRestInstrumentedTest" in yml
                   and "androidx.test.runner.AndroidJUnitRunner" in yml
                   and "-e class" in yml))
    checks.append(("workflow_asserts_tests_ran", "grep -E \"OK \\(|FAILED|Tests run:\"" in yml))
    # 5. the androidTest dep needed by ApplicationProvider
    checks.append(("androidtest_core_dep", 'androidTestImplementation("androidx.test:core:1.6.1")' in kts))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_adversarial_suite",
        "phase": "P48 (thread P19H)",
        "architecture": "docs/superpowers/specs/android-cloud-provider-injection-v1.md",
        "model_calls": 0,
        "checks_total": len(checks),
        "checks_passed": sum(1 for _, ok in checks if ok),
        "passed": passed,
        "checks": [{"check": n, "ok": bool(ok)} for n, ok in checks],
    }


if __name__ == "__main__":
    result = run_android_adversarial_suite_smoke(Path(sys.argv[1]) if len(sys.argv) > 1 else None)
    print(json.dumps(result, indent=2, ensure_ascii=False, sort_keys=True))
    sys.exit(0 if result["passed"] else 1)

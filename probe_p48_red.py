#!/usr/bin/env python3
"""P48 RED probe — Android instrumentation adversarial suite (thread P19H).

Before P48 the emulator CI job only did a launch/relaunch smoke and the one
model-dependent GGUF instrumented test would hard-fail in CI (no model). After
P48: a `connected-check` job runs an adversarial instrumentation suite on the
emulator with no model and no network — rapid-fire serialization under the
heavyweight admission, stop→CANCELLED on device, the LOCAL_ONLY sensitive
prompt never reaching the cloud, and the credential-at-rest invariant against
the REAL Android Keystore — while the model-dependent test is @Ignore'd by
default (run explicitly with the lolaModelPath argument).
"""
import sys
from pathlib import Path

root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
A = root / "android/app/src/androidTest/java/com/msa/lola"
gaps = []


def rd(p):
    return p.read_text(encoding="utf-8") if p.exists() else ""


adv = rd(A / "runtime/AdversarialControllerInstrumentedTest.kt")
if not adv:
    gaps.append("androidTest AdversarialControllerInstrumentedTest.kt absent (the P19H adversarial suite)")
else:
    for n in ["AdversarialControllerInstrumentedTest", "rapid_fire_is_serialized_no_crash_no_stale_session",
              "stop_mid_local_generation_is_cancelled",
              "local_only_sensitive_cee_answered_never_reaches_cloud",
              "local_only_sensitive_not_cee_is_controlled_never_reaches_cloud"]:
        if n not in adv:
            gaps.append(f"adversarial test: missing {n!r}")

cred = rd(A / "security/CredentialAtRestInstrumentedTest.kt")
if not cred:
    gaps.append("androidTest CredentialAtRestInstrumentedTest.kt absent (credential-at-rest on the real Keystore)")
else:
    for n in ["CredentialAtRestInstrumentedTest", "AndroidKeyStoreKeyProvider()", "walkForPlaintext(datastoreDir)"]:
        if n not in cred:
            gaps.append(f"credential test: missing {n!r}")

gguf = rd(A / "engine/RealGgufInferenceInstrumentedTest.kt")
if "@Ignore" not in gguf:
    gaps.append("RealGgufInferenceInstrumentedTest must be @Ignore'd by default (no model in CI)")

yml = rd(root / ".github/workflows/android-apk.yml")
for n in ["connected-check:", "assembleDebugAndroidTest", "lola-debug-androidtest-apk",
          "AdversarialControllerInstrumentedTest", "CredentialAtRestInstrumentedTest",
          "androidx.test.runner.AndroidJUnitRunner", "grep -E \"OK \\(|FAILED|Tests run:\""]:
    if n not in yml:
        gaps.append(f"android-apk.yml: missing {n!r}")

kts = rd(root / "android/app/build.gradle.kts")
if 'androidTestImplementation("androidx.test:core:1.6.1")' not in kts:
    gaps.append("build.gradle.kts: missing the androidTest androidx.test:core dep (ApplicationProvider)")

if gaps:
    print("RED — gaps for P48 (instrumentation adversarial suite):")
    for g in gaps:
        print(" - " + g)
    sys.exit(1)
print("GREEN — P48 instrumentation adversarial suite wired (architecture P19H)")
sys.exit(0)

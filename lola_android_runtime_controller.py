#!/usr/bin/env python3
"""P40 — Android governing runtime controller gate (source-level).

Thread P19A (architecture: docs/superpowers/specs/android-cloud-provider-injection-v1.md):
the stable orchestration boundary between the UI and every provider.

This gate is SOURCE-LEVEL by design: the Kotlin behavior is proven by the JVM unit
tests in the Android APK CI job (no local Android SDK here), exactly how the
Android tree is gated today. What this module proves, deterministically and with
zero model calls:

  1. com.msa.lola.runtime.LolaRuntimeController exists and owns the IntelligenceRouter
     (nothing else may construct the router).
  2. The P19C injection seam exists: registerProviders() + a derived (volatile)
     provider set + blank-id rejection.
  3. Request lifecycle: InferenceSession with requestId/mode/outcome, one
     heavyweight local generation at a time (LOCAL_HEAVY_ALREADY_ACTIVE).
  4. MainActivity is a dumb host: composes via the controller and never
     constructs IntelligenceRouter.
  5. LolaChatBridge talks to the controller, not a raw router.
  6. JVM unit tests exist for the controller (executed by the Android job).

stdlib only. Usage: python3 lola_android_runtime_controller.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_runtime_controller_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    c = _read(base / "android/app/src/main/java/com/msa/lola/runtime/LolaRuntimeController.kt")
    ma = _read(base / "android/app/src/main/java/com/msa/lola/MainActivity.kt")
    bridge = _read(base / "android/app/src/main/java/com/msa/lola/chat/LolaChatBridge.kt")
    test = _read(base / "android/app/src/test/java/com/msa/lola/runtime/LolaRuntimeControllerTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. governing controller exists and OWNS the router
    checks.append(("controller_file_present", bool(c)))
    checks.append(("class_com.msa.lola.runtime.LolaRuntimeController",
                   "class LolaRuntimeController" in c and "package com.msa.lola.runtime" in c))
    checks.append(("controller_owns_router",
                   bool(re.search(r"IntelligenceRouter\\s*\\(\\s*local\\s*,\\s*external\\s*,\\s*recovery\\s*=\\s*recovery\\s*\\)", c))
                   and "private val router: IntelligenceRouter" in c
                   and "private val recovery" in c))

    # 2. P19C injection seam
    checks.append(("injection_seam_registerProviders", "fun registerProviders(providers: List<AIProvider>)" in c))
    checks.append(("provider_set_volatile", "@Volatile" in c and "private var external: List<AIProvider>" in c))
    checks.append(("blank_ids_rejected", 'it.id.isNotBlank()' in c))

    # 3. request lifecycle
    checks.append(("session_has_request_id_mode_outcome",
                   "requestId: String" in c and "mode: RoutingMode" in c and "outcome: String" in c))
    checks.append(("one_heavy_local_at_a_time",
                   "LOCAL_HEAVY_ALREADY_ACTIVE" in c and "activeHeavy" in c))

    # 4. MainActivity is a dumb host
    checks.append(("mainactivity_uses_controller", "LolaRuntimeController(localEngine)" in ma))
    checks.append(("mainactivity_no_direct_router",
                   not re.search(r"IntelligenceRouter\s*\(", ma)))

    # 5. bridge talks to the controller
    checks.append(("bridge_takes_controller", "class LolaChatBridge(private val controller: LolaRuntimeController)" in bridge))
    checks.append(("bridge_submits_via_controller", "controller.submit(" in bridge))

    # 6. JVM unit tests exist (executed in the Android APK job)
    checks.append(("controller_jvm_tests_present",
                   "class LolaRuntimeControllerTest" in test
                   and "injected_provider_is_used_when_local_unavailable" in test
                   and "heavy_local_slot_releases_after_completion" in test
                   and "no_provider_injection_by_default_stays_fail_closed" in test))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_runtime_controller",
        "phase": "P40",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    print(json.dumps(run_android_runtime_controller_smoke(), indent=2))
    raise SystemExit(0 if run_android_runtime_controller_smoke()["passed"] else 1)

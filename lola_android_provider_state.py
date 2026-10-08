#!/usr/bin/env python3
"""P43 — Android provider state machine + typed results gate (thread P19D; source-level).

Architecture: docs/superpowers/specs/android-cloud-provider-injection-v1.md §4/§9.
Replaces the boolean `ProviderHealth.ready` LIE (a merely-configured provider
reported ready) with a real state machine, and replaces the `check()`/`error()`
crashes with typed `ProviderFailure` results the router policy acts on.

What this gate proves deterministically (stdlib, 0 model calls):
  1. engine/ProviderState — the enum (UNCONFIGURED…SERVER_ERROR) + FailureKind +
     ProviderFailure sealed + nextStateFor (transient keeps reachability, auth
     clears it) + classifyProviderFailure.
  2. engine/OpenAiCompatibleProvider — tracks state (starts CONFIGURED, honest
     health = state, becomes READY only on success, transitions on failure).
  3. engine/IntelligenceRouter — pickExternal (attempt-based, not health-only),
     LOCAL_ONLY never touches external, catches typed ProviderFailure.
  4. runtime/LolaRuntimeController — maps ProviderFailure to a typed outcome
     (no raw crash), rethrows.
  5. Falsification suite present: local_only_never_calls_external, configured
     not ready, timeout/auth/rate states, no-provider controlled error.

Usage: python3 lola_android_provider_state.py
"""
from __future__ import annotations

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8") if path.exists() else ""


def run_android_provider_state_smoke(root: Path | None = None) -> dict:
    base = Path(root).resolve() if root is not None else ROOT
    main = base / "android/app/src/main/java/com/msa/lola"
    test = base / "android/app/src/test/java/com/msa/lola"

    state = _read(main / "engine/ProviderState.kt")
    provider = _read(main / "engine/OpenAiCompatibleProvider.kt")
    router = _read(main / "engine/IntelligenceRouter.kt")
    controller = _read(main / "runtime/LolaRuntimeController.kt")
    fals = _read(test / "engine/ProviderStateFalsificationTest.kt")

    checks: list[tuple[str, bool]] = []

    # 1. state machine
    checks.append(("state_enum_present",
                   "enum class ProviderState" in state
                   and all(s in state for s in ["UNCONFIGURED", "CONFIGURED", "REACHABLE",
                                                "AUTHENTICATED", "READY", "DISABLED",
                                                "MISCONFIGURED", "NETWORK_UNAVAILABLE",
                                                "AUTH_FAILED", "RATE_LIMITED", "TIMEOUT", "SERVER_ERROR"])))
    checks.append(("state_readiness_invariant",
                   "val isReady" in state and "this == READY" in state))
    checks.append(("state_reachability_invariant",
                   "val isReachable" in state and "REACHABLE ||" in state))
    checks.append(("failure_kind_sealed",
                   "sealed class FailureKind" in state
                   and all(k in state for k in ["AuthenticationFailure", "RateLimited", "Timeout",
                                                "NetworkUnavailable", "ServerFailure", "InvalidResponse",
                                                "Cancelled", "NoProvider"])))
    checks.append(("provider_failure_sealed",
                   "sealed class ProviderFailure" in state and "kind: FailureKind" in state))
    checks.append(("nextStateFor_mapping",
                   "fun nextStateFor" in state
                   and "FailureKind.AuthenticationFailure -> ProviderState.AUTH_FAILED" in state
                   and "FailureKind.RateLimited -> ProviderState.RATE_LIMITED" in state
                   and "FailureKind.InvalidResponse -> ProviderState.MISCONFIGURED" in state))
    checks.append(("classifyProviderFailure", "fun classifyProviderFailure" in state))

    # 2. provider tracks state + honest health
    checks.append(("provider_tracks_state",
                   "var state: ProviderState" in provider and "@Volatile" in provider))
    checks.append(("provider_starts_configured",
                   "ProviderState = ProviderState.CONFIGURED" in provider))
    checks.append(("provider_honest_health",
                   'ProviderHealth(state.isReady' in provider))
    checks.append(("provider_becomes_ready_on_success",
                   "state = ProviderState.READY" in provider and "state = ProviderState.AUTHENTICATED" in provider))
    checks.append(("provider_maps_http_to_failure",
                   "AuthenticationFailure(" in provider and "RateLimited(" in provider
                   and "ServerFailure(" in provider))
    checks.append(("provider_transitions_on_failure",
                   "transition(failure.kind)" in provider and "fun transition(kind: FailureKind)" in provider))
    checks.append(("provider_no_raw_check_crash",
                   not re.search(r"check\(response\.code", provider)))

    # 3. router: attempt-based + privacy + no-crash
    checks.append(("router_pickExternal", "fun pickExternal()" in router))
    checks.append(("router_attempt_policy", "isWorthAttempting" in router))
    checks.append(("router_local_only_privacy",
                   'NoProviderAvailable("Local engine unavailable' in router
                   and 'mode == RoutingMode.LOCAL_ONLY' in router))
    checks.append(("router_catches_provider_failure",
                   "catch (e: ProviderFailure)" in router and "classifyProviderFailure(e)" in router))
    checks.append(("router_no_raw_error_crash", "error(\"No AI provider available\")" not in router))

    # 4. controller maps ProviderFailure to a typed outcome
    checks.append(("controller_maps_provider_failure",
                   "catch (e: ProviderFailure)" in controller and "throw e" in controller
                   and "FAILED_${e.kind}" in controller))

    # 5. falsification suite present
    checks.append(("fals_suite_present", "class ProviderStateFalsificationTest" in fals))
    checks.append(("fals_local_only_never_external",
                   "local_only_never_calls_external_when_local_ready" in fals
                   and "0, t.posts" in fals))
    checks.append(("fals_configured_not_ready",
                   "configured_provider_is_not_ready_until_verified" in fals
                   and "assertFalse" in fals))
    checks.append(("fals_timeout_typed", "timeout_surfaces_typed_failure_not_crash" in fals))
    checks.append(("fals_auth_rate_states",
                   "auth_failed_sets_provider_state" in fals and "rate_limited_sets_provider_state" in fals))
    checks.append(("fals_no_retry_on_auth_failed",
                   "auth_failed_provider_is_not_reattempted" in fals))
    checks.append(("fals_no_provider_controlled", "no_provider_is_a_controlled_error_not_a_crash" in fals))

    passed = all(ok for _, ok in checks)
    return {
        "module": "lola_android_provider_state",
        "phase": "P43",
        "passed": passed,
        "checks": [{"check": name, "ok": ok} for name, ok in checks],
        "model_calls": 0,
    }


if __name__ == "__main__":
    import json
    r = run_android_provider_state_smoke()
    print(json.dumps(r, indent=2))
    raise SystemExit(0 if r["passed"] else 1)

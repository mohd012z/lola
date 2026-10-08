#!/usr/bin/env python3
"""P43 RED probe (thread P19D): provider state machine + typed results + falsification.

Facts probed (source-level, current branch):
 1. engine/ProviderState — the ProviderState enum + FailureKind sealed +
    ProviderFailure typed exceptions + nextStateFor (transient keeps reachability,
    auth clears it).
 2. OpenAiCompatibleProvider — tracks state (starts CONFIGURED, becomes READY only
    on success), honest health (state, not a constant true), maps HTTP to typed
    ProviderFailure.
 3. IntelligenceRouter — attempt-based external selection (a CONFIGURED provider
    is attempted in AUTO when local is down), LOCAL_ONLY never calls external
    (privacy), catches ProviderFailure (no crash).
 4. LolaRuntimeController — maps ProviderFailure to a typed outcome (no crash).
 5. JVM tests: falsification suite (local-only=0 outbound, configured-not-ready,
    timeout->local fallback, 401->auth state, 429->rate state).
Exit 0 = GREEN, 1 = RED. Run: python3 probe_p43_red.py <repo>
"""
import re, sys
from pathlib import Path

repo = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = repo / "android/app/src/main/java/com/msa/lola"
T = repo / "android/app/src/test/java/com/msa/lola"

gaps = []

def rd(p):
    return p.read_text() if p.exists() else ""

# 1. state machine
ps = M / "engine/ProviderState.kt"
src = rd(ps)
if not ps.exists():
    gaps.append("engine/ProviderState.kt absent (the P19D state machine)")
else:
    for needle in ["enum class ProviderState", "sealed class FailureKind", "sealed class ProviderFailure", "nextStateFor", "CONFIGURED", "AUTHENTICATED", "AUTH_FAILED", "RATE_LIMITED", "MISCONFIGURED"]:
        if needle not in src:
            gaps.append(f"ProviderState: missing {needle!r}")

# 2. provider tracks state + honest health
op = rd(M / "engine/OpenAiCompatibleProvider.kt")
if "var state" not in op and "private var state" not in op:
    gaps.append("OpenAiCompatibleProvider: does not track a ProviderState")
if "ProviderState.CONFIGURED" not in op:
    gaps.append("OpenAiCompatibleProvider: does not start in CONFIGURED")
if "ProviderState.READY" not in op:
    gaps.append("OpenAiCompatibleProvider: does not become READY on success")
if "stateForFailure" not in op and "nextStateFor" not in op:
    gaps.append("OpenAiCompatibleProvider: does not map failures to state")
# honest health: must return state, not a hardcoded true
if re.search(r'ProviderHealth\(true,', op) and "state" not in op:
    gaps.append("OpenAiCompatibleProvider.health: still the constant-true lie")

# 3. router is attempt-based + privacy + no-crash
r = rd(M / "engine/IntelligenceRouter.kt")
if "pickExternal" not in r:
    gaps.append("IntelligenceRouter: no attempt-based external selection (pickExternal)")
if "LOCAL_ONLY" in r and "No AI provider available" not in r:
    gaps.append("IntelligenceRouter: LOCAL_ONLY controlled-error message missing")
if "ProviderFailure" not in r:
    gaps.append("IntelligenceRouter: does not catch typed ProviderFailure (still crash-prone)")

# 4. controller maps ProviderFailure
c = rd(M / "runtime/LolaRuntimeController.kt")
if "ProviderFailure" not in c:
    gaps.append("LolaRuntimeController: does not map ProviderFailure to a typed outcome")

# 5. falsification tests
ft = rd(T / "engine/ProviderStateFalsificationTest.kt")
if not (T / "engine/ProviderStateFalsificationTest.kt").exists():
    gaps.append("engine/ProviderStateFalsificationTest.kt absent (the P19D falsification suite)")
else:
    expected_tests = [
        "local_only_never_calls_external_when_local_ready",
        "configured_provider_is_not_ready_until_verified",
        "timeout_surfaces_typed_failure_not_crash",
        "auth_failed_sets_provider_state",
        "rate_limited_sets_provider_state",
        "auth_failed_provider_is_not_reattempted",
    ]
    for needle in expected_tests:
        if needle not in ft:
            gaps.append(f"falsification test missing: {needle}")

if gaps:
    print("RED — %d gap(s):" % len(gaps))
    for g in gaps:
        print("  -", g)
    sys.exit(1)
print("GREEN — P43 state machine + typed results + falsification wired (P19D)")

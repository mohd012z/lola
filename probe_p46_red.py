#!/usr/bin/env python3
"""P46 RED probe — Android CEE / LCF Runtime integration (thread P19F).

The architecture's third local pillar: "CEE → GGUF → cloud only if all local
unavailable." Before P46 the app had only the GGUF local engine + cloud; the
deterministic CEE core (P17, Python) was not integrated into the Android
runtime. After P46: the CEE core (CognitiveStore + Blackboard + 5 deterministic
operators) is ported to pure-JVM Kotlin, exposed as a CeeEngine that answers a
prompt ONLY when it maps to store content (fail-closed, never fabricates), and
is wired into the controller as the FIRST local tier (a pre-router fast path —
present-but-empty by default, so with no store the behavior is unchanged).
"""
import sys
from pathlib import Path

root = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = root / "android/app/src/main/java/com/msa/lola"
T = root / "android/app/src/test/java/com/msa/lola"
gaps = []


def rd(p):
    return p.read_text(encoding="utf-8") if p.exists() else ""


# 1. the CEE core — pure JVM, no Android, no AI, no network
pkg = M / "cee"
for name in ["CognitiveStore.kt", "Blackboard.kt", "CeeOperators.kt", "CeeEngine.kt"]:
    p = pkg / name
    s = rd(p)
    if not p.exists():
        gaps.append(f"cee/{name} absent (the P19F CEE port)")
        continue
    if "android." in s:
        gaps.append(f"cee/{name} must be pure JVM (no android. imports)")
# store
store = rd(pkg / "CognitiveStore.kt")
for n in ["data class Relation", "class CognitiveStore", "outgoing(", "incoming(", "addRelation"]:
    if n not in store:
        gaps.append(f"CognitiveStore: missing {n!r}")
# operators
ops = rd(pkg / "CeeOperators.kt")
for n in ["fun lookup(", "fun graphExpand(", "fun ruleExecute(", "fun constraintFilter(",
          "fun causalTraceUpstream(", "ROOT_CAUSE", "CYCLE", "AMBIGUOUS", "DEPTH_LIMIT"]:
    if n not in ops:
        gaps.append(f"CeeOperators: missing {n!r}")
# engine
eng = rd(pkg / "CeeEngine.kt")
if not eng:
    gaps.append("CeeEngine.kt empty")
else:
    for n in ["class CeeEngine", "fun isApplicable(", "fun generate(", "local-cee",
              "local-cee"]:
        if n not in eng and (n.replace("\\|", "|") not in eng if "\\" in n else n not in eng):
            gaps.append(f"CeeEngine: missing {n!r}")
    # fail-closed: an empty store is not ready
    if "isNotEmpty" not in eng and "isEmpty()" not in eng and "size" not in eng:
        gaps.append("CeeEngine must be fail-closed when the store is empty")

# 2. controller: CEE is the FIRST local tier (pre-router fast path)
ctl = rd(M / "runtime/LolaRuntimeController.kt")
if not ctl:
    gaps.append("LolaRuntimeController.kt absent")
else:
    if "cee: CeeEngine? = null" not in ctl:
        gaps.append("controller: no optional CeeEngine param (present-but-empty default)")
    if "isApplicable" not in ctl:
        gaps.append("controller: must probe CEE applicability before the router")
    # the CEE answer must come BEFORE the router.generate call
    try:
        i_c = ctl.index("local-cee") if "local-cee" in ctl else ctl.index("isApplicable")
        i_r = ctl.index("router.generate(")
        if not (i_c < i_r):
            gaps.append("controller: the CEE tier must run BEFORE the router (CEE → GGUF → cloud)")
    except ValueError:
        pass

# 3. the falsification tests exist
ft = T / "cee/CeeEngineTest.kt"
s = rd(ft)
if not ft.exists():
    gaps.append("cee/CeeEngineTest.kt absent (the CEE integration tests)")
else:
    for t in [
        "applicable_prompt_returns_deterministic_evidenced_answer",
        "not_applicable_prompt_falls_through_to_router",
        "empty_store_is_not_ready_and_changes_nothing",
        "sensitive_prompt_answered_by_cee_never_reaches_cloud",
    ]:
        if t not in s:
            gaps.append(f"CeeEngineTest: missing {t!r}")

if gaps:
    print("RED — gaps for P46 (CEE Android integration):")
    for g in gaps:
        print(" - " + g)
    sys.exit(1)
print("GREEN — P46 CEE Android integration wired (architecture P19F)")
sys.exit(0)

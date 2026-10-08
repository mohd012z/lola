#!/usr/bin/env python3
"""P40 (thread P19A) RED probe: the Android runtime has NO governing controller.

Facts probed (source-level, current branch):
 1. com.msa.lola.runtime package exists with LolaRuntimeController
 2. controller exposes registerProviders / submit / activeSession
 3. MainActivity composes via the controller (not by hand-building IntelligenceRouter)

Exit 0 = GREEN (all present), 1 = RED. Run: python3 probe_p40_red.py <repo>
"""
import re, sys
from pathlib import Path

repo = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
K = repo / "android/app/src/main/java/com/msa/lola"
RT = K / "runtime"
MA = K / "MainActivity.kt"

gaps = []
controller = RT / "LolaRuntimeController.kt"
if not controller.exists():
    gaps.append("com.msa.lola.runtime.LolaRuntimeController absent (no governing layer between UI and providers)")
else:
    src = controller.read_text()
    for member in ["fun registerProviders", "fun submit", "activeSession", "val controllerId", "InferenceSession("]:
        if member not in src:
            gaps.append(f"LolaRuntimeController missing {member!r}")
    if "IntelligenceRouter" not in src:
        gaps.append("LolaRuntimeController does not own the IntelligenceRouter (cannot inject providers)")

if MA.exists():
    ma = MA.read_text()
    if "LolaRuntimeController" not in ma:
        gaps.append("MainActivity hand-builds the engine/router — no composition through the controller")
    if re.search(r"IntelligenceRouter\s*\(", ma):
        gaps.append("MainActivity still constructs IntelligenceRouter directly")

if gaps:
    print("RED — %d gap(s):" % len(gaps))
    for g in gaps:
        print("  -", g)
    sys.exit(1)
print("GREEN — P40 governing controller present; MainActivity composes through it")

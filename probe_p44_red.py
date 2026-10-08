#!/usr/bin/env python3
"""P44 RED probe (thread P19E / architecture §3.4): the AUTO privacy classifier.

The highest-value, most testable piece of the local-first story: a DETERMINISTIC
sensitivity classifier (no AI) that decides whether a prompt is local-preferred.
Local file contents, device paths, credential-shaped strings, private documents,
and local DB contents → local-preferred (CEE → GGUF → cloud only if all local
unavailable). Everything else → normal AUTO. Rule categories are data-driven
(a list of rules), reviewable in source.

Facts probed (source-level, current branch):
 1. cloud/PrivacyClassifier — PrivacySensitivity + PrivacyRule (data-driven list)
     + classify() with credential / device-path / private-doc / local-db /
     attachment rules.
 2. IntelligenceRouter — integrates the classifier: AUTO with local down + SENSITIVE
     prompt goes LOCAL_PREFERRED (not straight to cloud); NORMAL prompt keeps AUTO.
 3. The falsification-style test exists (sensitive local-preferred, normal auto,
     credential-shaped, device-path, local-db rules).
Exit 0 = GREEN, 1 = RED. Run: python3 probe_p44_red.py <repo>
"""
import sys
from pathlib import Path

repo = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
M = repo / "android/app/src/main/java/com/msa/lola"
T = repo / "android/app/src/test/java/com/msa/lola"

gaps = []

def rd(p):
    return p.read_text() if p.exists() else ""

pc = M / "privacy/PrivacyClassifier.kt"
src = rd(pc)
if not pc.exists():
    gaps.append("privacy/PrivacyClassifier.kt absent (the §3.4 AUTO privacy classifier)")
else:
    for needle in ["sealed class PrivacySensitivity", "Normal", "Sensitive",
                   "data class PrivacyRule", "fun classify(", "class PrivacyClassifier"]:
        if needle not in src:
            gaps.append(f"PrivacyClassifier: missing {needle!r}")
    for rule in ["credential", "device-path", "private-medical", "private-financial",
                 "private-identity", "local-db", "local-file"]:
        if rule not in src.lower():
            gaps.append(f"PrivacyClassifier: missing {rule} rule")
    if "data object Sensitive" not in src and "Sensitive(" not in src:
        gaps.append("PrivacyClassifier: no Sensitive classification result")

r = rd(M / "engine/IntelligenceRouter.kt")
if "PrivacyClassifier" not in r:
    gaps.append("IntelligenceRouter: does not integrate the PrivacyClassifier")
if "LOCAL_PREFERRED" not in r and "sensitive" not in r.lower():
    gaps.append("IntelligenceRouter: no local-preferred routing for sensitive AUTO prompts")

ft = T / "privacy/PrivacyClassifierTest.kt"
if not ft.exists():
    gaps.append("privacy/PrivacyClassifierTest.kt absent (the classifier tests)")
else:
    fts = rd(ft)
    for needle in ["credential_shaped_string_is_sensitive", "device_path_is_sensitive",
                   "private_document_is_sensitive", "normal_prompt_is_not_sensitive",
                   "local_db_content_is_sensitive"]:
        if needle not in fts:
            gaps.append(f"PrivacyClassifierTest: missing {needle}")

if gaps:
    print("RED — %d gap(s):" % len(gaps))
    for g in gaps:
        print("  -", g)
    sys.exit(1)
print("GREEN — P44 privacy classifier wired (architecture §3.4)")

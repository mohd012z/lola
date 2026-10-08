#!/usr/bin/env python3
"""P19B RED probe: secure cloud credentials — two-store split + AES-GCM envelope.

Facts probed (source-level, current branch):
 1. security/KeystoreCipher — AES/GCM envelope, random IV per encryption
 2. security/SecretStore — per-provider token persistence, app-private file
 3. data/ProviderConfigRepository — DataStore holds NON-secret config only
 4. token key is never written to the DataStore file (two-store split invariant)
 5. gradle has the DataStore dependency

Exit 0 = GREEN, 1 = RED. Run: python3 probe_p19b_red.py <repo>
"""
import sys
from pathlib import Path

repo = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
BASE = repo / "android/app/src/main/java/com/msa/lola"

gaps = []
cipher = BASE / "security/KeystoreCipher.kt"
secret = BASE / "security/SecretStore.kt"
config = BASE / "data/ProviderConfigRepository.kt"
gradle = repo / "android/app/build.gradle.kts"

if not cipher.exists():
    gaps.append("security/KeystoreCipher.kt absent (no AES-GCM envelope)")
else:
    src = cipher.read_text()
    if "AES/GCM/NoPadding" not in src:
        gaps.append("KeystoreCipher: no AES/GCM transformation")
    if "SecureRandom" not in src:
        gaps.append("KeystoreCipher: no SecureRandom IV (IV must be fresh per encryption)")

if not secret.exists():
    gaps.append("security/SecretStore.kt absent (no credential persistence)")
else:
    src = secret.read_text()
    if "filesDir" not in src and "getFilesDir" not in src:
        gaps.append("SecretStore: not persisted app-private (filesDir)")

if not config.exists():
    gaps.append("data/ProviderConfigRepository.kt absent (no non-secret config repository)")
else:
    src = config.read_text()
    if "datastore" not in src.lower():
        gaps.append("ProviderConfigRepository: no DataStore backing")
    # two-store split invariant: the repository must NOT carry the token
    if "apiKey" in src and "token" in src.lower():
        # allowed only if explicitly documented as absent — fail if a token field is written
        if "put(token" in src or "Token =" in src:
            gaps.append("ProviderConfigRepository: token written into DataStore (two-store split violated)")

if gradle.exists() and "datastore-preferences" not in gradle.read_text():
    gaps.append("build.gradle.kts: DataStore dependency missing")

if gaps:
    print("RED — %d gap(s):" % len(gaps))
    for g in gaps:
        print("  -", g)
    sys.exit(1)
print("GREEN — P19B two-store credential layer present (AES-GCM + DataStore split)")

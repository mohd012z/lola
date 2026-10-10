# NP Manager capability study and LOLA integration

Reference: https://github.com/githubXiaowangzi/NP-Manager

The public repository mainly contains a README, download-address text, and images. It describes NP Manager features but does not expose the full implementation source. Do not import its proprietary APK or assume reuse rights.

## Feature prioritization
P0: APK/manifest/DEX structural comparison, Smali CFG, Smali IR, syntax reference, signing certificate inspection.
P1: AXML/ARSC read-only inventory, APKS/XAPK package inventory, archive integrity, JSON/XML/SVG validation.
P2: SQLite read-only explorer, optional network storage, media/PDF utilities.

## Implemented in this branch
`lola_apk_archive_diff.py` compares ZIP entry hashes for two user-authorized APKs, with traversal/duplicate checks, entry-count and total-uncompressed-size limits. It does not rebuild, sign, modify, install or execute APKs. Tests use synthetic APK ZIPs only.

Run:
```bash
python -m unittest discover -s tests -p 'test_apk_archive_diff.py'
python lola_apk_archive_diff.py old.apk new.apk
```

## Follow-up engineering
1. Connect the read-only comparison to LOLA's existing analyzer UI.
2. Compare decoded manifests and permission changes semantically using an established parser.
3. Add DEX class/method signatures to identify API changes.
4. Implement CFG/IR using validated opcode decoding; avoid regex-only instruction semantics.
5. Validate on Android and CI, record exact engine versions and failure evidence.

Security: preserve signing checks, application protections, and licensing. Do not implement signature bypasses, protection evasion or stealth changes.
